package com.RoyalArcade.BombMan;

import android.content.Context;

import com.android.apksig.ApkSigner;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Repackages single APKs, ZIP-wrapped APKs, and split bundles (.apks / .apkm / .xapk / .zip).
 * Streams unmodified entries to keep memory low on large APKs, and signs with v1 + v2 + v3 via apksig.
 */
final class ApkRenamer {

    enum InputType {
        SINGLE_APK,
        SPLIT_BUNDLE
    }

    static final class InputPackage {
        InputType type;
        File baseApk;
        List<File> splitApks = new ArrayList<>();
        ManifestEditor.ManifestInfo info;
        String sourceNote;
        long totalSize;
    }

    static final class OutputResult {
        InputType type;
        File savedFile; // .apk for single, .apks for split bundle
        List<File> signedApks = new ArrayList<>(); // 1 for single, N for split bundle
    }

    static InputPackage loadInputFile(Context ctx, File rawFile, String displayName) throws IOException {
        File workDir = new File(ctx.getCacheDir(), "work_in");
        deleteRecursive(workDir);
        workDir.mkdirs();

        // First try as direct APK
        ManifestEditor.ManifestInfo directInfo = tryInspectApk(rawFile);
        if (directInfo != null) {
            InputPackage pkg = new InputPackage();
            pkg.type = InputType.SINGLE_APK;
            pkg.baseApk = rawFile;
            pkg.info = directInfo;
            pkg.totalSize = rawFile.length();
            pkg.sourceNote = "Direct APK";
            return pkg;
        }

        // Otherwise inspect as ZIP archive containing .apk file(s)
        List<String> apkEntries = new ArrayList<>();
        List<String> previewEntries = new ArrayList<>();
        try (ZipFile zf = new ZipFile(rawFile)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (previewEntries.size() < 12) {
                    previewEntries.add(name);
                }
                if (e.isDirectory()) continue;
                String norm = name.replace('\\', '/');
                if (norm.startsWith("__MACOSX/")) continue;
                if (norm.toLowerCase(Locale.US).endsWith(".apk")) {
                    apkEntries.add(name);
                }
            }

            if (apkEntries.isEmpty()) {
                StringBuilder msg = new StringBuilder("No AndroidManifest.xml or nested .apk found.");
                if (!previewEntries.isEmpty()) {
                    msg.append("\nFound inside: ");
                    for (int i = 0; i < Math.min(previewEntries.size(), 8); i++) {
                        if (i > 0) msg.append(", ");
                        msg.append(previewEntries.get(i));
                    }
                    if (previewEntries.size() > 8) msg.append(", ...");
                }
                throw new IOException(msg.toString());
            }

            // Extract nested APKs
            List<File> extracted = new ArrayList<>();
            long total = 0;
            for (int i = 0; i < apkEntries.size(); i++) {
                String entryName = apkEntries.get(i);
                ZipEntry ze = zf.getEntry(entryName);
                String safeName = new File(entryName.replace('\\', '/')).getName();
                if (safeName.isEmpty()) safeName = "part_" + i + ".apk";
                File out = new File(workDir, i + "_" + safeName);
                copyStream(zf.getInputStream(ze), out);
                extracted.add(out);
                total += out.length();
            }

            if (extracted.size() == 1) {
                File single = extracted.get(0);
                ManifestEditor.ManifestInfo info = inspectApk(single);
                InputPackage pkg = new InputPackage();
                pkg.type = InputType.SINGLE_APK;
                pkg.baseApk = single;
                pkg.info = info;
                pkg.totalSize = single.length();
                pkg.sourceNote = "Extracted from archive: " + new File(apkEntries.get(0)).getName();
                return pkg;
            }

            // Multiple APKs: identify base APK (prefer no split attr, or named base.apk)
            File baseApk = null;
            ManifestEditor.ManifestInfo baseInfo = null;
            List<File> splits = new ArrayList<>();
            for (File f : extracted) {
                ManifestEditor.ManifestInfo fi = tryInspectApk(f);
                if (fi == null) continue;
                boolean looksLikeBase = (fi.splitName == null || fi.splitName.isEmpty());
                if (looksLikeBase && baseApk == null) {
                    baseApk = f;
                    baseInfo = fi;
                } else {
                    splits.add(f);
                }
            }

            if (baseApk == null) {
                // Fallback: use first valid APK
                for (File f : extracted) {
                    ManifestEditor.ManifestInfo fi = tryInspectApk(f);
                    if (fi != null) {
                        baseApk = f;
                        baseInfo = fi;
                        splits.remove(f);
                        break;
                    }
                }
            }

            if (baseApk == null || baseInfo == null) {
                throw new IOException("Nested APKs found, but none contained a valid AndroidManifest.xml");
            }

            // Keep only splits that match the base package name
            List<File> matchingSplits = new ArrayList<>();
            for (File sf : splits) {
                ManifestEditor.ManifestInfo sfi = tryInspectApk(sf);
                if (sfi != null && baseInfo.packageName != null && baseInfo.packageName.equals(sfi.packageName)) {
                    matchingSplits.add(sf);
                }
            }

            InputPackage pkg = new InputPackage();
            pkg.type = matchingSplits.isEmpty() ? InputType.SINGLE_APK : InputType.SPLIT_BUNDLE;
            pkg.baseApk = baseApk;
            pkg.splitApks = matchingSplits;
            pkg.info = baseInfo;
            pkg.totalSize = total;
            if (pkg.type == InputType.SPLIT_BUNDLE) {
                pkg.sourceNote = "Split bundle (" + (1 + matchingSplits.size()) + " APKs)";
            } else {
                pkg.sourceNote = "Selected base APK from archive";
            }
            return pkg;
        }
    }

    static InputPackage loadInstalledApp(String sourceDir, String[] splitSourceDirs, String appName) throws IOException {
        File base = new File(sourceDir);
        ManifestEditor.ManifestInfo info = inspectApk(base);
        InputPackage pkg = new InputPackage();
        pkg.baseApk = base;
        pkg.info = info;
        long total = base.length();
        if (splitSourceDirs != null && splitSourceDirs.length > 0) {
            for (String s : splitSourceDirs) {
                File sf = new File(s);
                if (sf.exists() && sf.canRead()) {
                    pkg.splitApks.add(sf);
                    total += sf.length();
                }
            }
        }
        pkg.type = pkg.splitApks.isEmpty() ? InputType.SINGLE_APK : InputType.SPLIT_BUNDLE;
        pkg.totalSize = total;
        pkg.sourceNote = pkg.type == InputType.SPLIT_BUNDLE
                ? ("Installed split app (" + (1 + pkg.splitApks.size()) + " APKs)")
                : "Installed app";
        return pkg;
    }

    static ManifestEditor.ManifestInfo tryInspectApk(File apkFile) {
        try {
            return inspectApk(apkFile);
        } catch (Exception e) {
            return null;
        }
    }

    static ManifestEditor.ManifestInfo inspectApk(File apkFile) throws IOException {
        try (ZipFile zf = new ZipFile(apkFile)) {
            ZipEntry entry = findManifestEntry(zf);
            if (entry == null) {
                throw new IOException("No AndroidManifest.xml found in file");
            }
            byte[] axml = readEntryBytes(zf, entry);
            return ManifestEditor.inspect(axml);
        }
    }

    private static ZipEntry findManifestEntry(ZipFile zf) {
        ZipEntry exact = zf.getEntry("AndroidManifest.xml");
        if (exact != null) return exact;
        Enumeration<? extends ZipEntry> en = zf.entries();
        while (en.hasMoreElements()) {
            ZipEntry e = en.nextElement();
            if (e.isDirectory()) continue;
            String n = e.getName().replace('\\', '/');
            while (n.startsWith("./") || n.startsWith("/")) {
                n = n.startsWith("./") ? n.substring(2) : n.substring(1);
            }
            if (n.equalsIgnoreCase("AndroidManifest.xml")) {
                return e;
            }
        }
        return null;
    }

    static OutputResult processAndSign(Context ctx, InputPackage inputPkg,
                                       String newPkg, String newLabel,
                                       boolean updateRefs, boolean updateArsc,
                                       StringBuilder log) throws Exception {
        File outDir = new File(ctx.getCacheDir(), "out");
        deleteRecursive(outDir);
        outDir.mkdirs();

        // Load raw DER PKCS#8 key and X.509 certificate (works on all Android versions including Android 9)
        byte[] pk8Bytes;
        try (InputStream is = ctx.getAssets().open("signer.pk8")) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] kbuf = new byte[4096];
            int kn;
            while ((kn = is.read(kbuf)) != -1) bos.write(kbuf, 0, kn);
            pk8Bytes = bos.toByteArray();
        }
        PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pk8Bytes));
        X509Certificate x509;
        try (InputStream is = ctx.getAssets().open("signer.x509.der")) {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            x509 = (X509Certificate) cf.generateCertificate(is);
        }

        ApkSigner.SignerConfig signerConfig = new ApkSigner.SignerConfig.Builder(
                "APK_RENAMER", privateKey, Collections.singletonList(x509)
        ).build();

        OutputResult result = new OutputResult();
        result.type = inputPkg.type;

        if (inputPkg.type == InputType.SINGLE_APK) {
            File outApk = new File(outDir, newPkg + ".apk");
            renameAndSignOne(ctx, inputPkg.baseApk, outApk, inputPkg.info.packageName,
                    newPkg, newLabel, updateRefs, updateArsc, signerConfig, log);
            result.savedFile = outApk;
            result.signedApks.add(outApk);
        } else {
            // Base APK
            File outBase = new File(outDir, "base.apk");
            log.append("--- Base APK ---\n");
            renameAndSignOne(ctx, inputPkg.baseApk, outBase, inputPkg.info.packageName,
                    newPkg, newLabel, updateRefs, updateArsc, signerConfig, log);
            result.signedApks.add(outBase);

            // Split APKs
            for (int i = 0; i < inputPkg.splitApks.size(); i++) {
                File splitIn = inputPkg.splitApks.get(i);
                ManifestEditor.ManifestInfo sInfo = inspectApk(splitIn);
                String splitFileName = (sInfo.splitName != null && !sInfo.splitName.isEmpty())
                        ? ("split_" + sInfo.splitName + ".apk")
                        : ("split_" + (i + 1) + ".apk");
                File splitOut = new File(outDir, splitFileName);
                log.append("--- ").append(splitFileName).append(" ---\n");
                renameAndSignOne(ctx, splitIn, splitOut, sInfo.packageName,
                        newPkg, null, updateRefs, updateArsc, signerConfig, log);
                result.signedApks.add(splitOut);
            }

            // Bundle all renamed & signed APKs into a .apks archive
            File bundleOut = new File(outDir, newPkg + ".apks");
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(bundleOut))) {
                for (File f : result.signedApks) {
                    ZipEntry ze = new ZipEntry(f.getName());
                    ze.setMethod(ZipEntry.STORED);
                    ze.setSize(f.length());
                    ze.setCompressedSize(f.length());
                    ze.setCrc(computeCrc(f));
                    zos.putNextEntry(ze);
                    try (FileInputStream fis = new FileInputStream(f)) {
                        byte[] buf = new byte[32768];
                        int n;
                        while ((n = fis.read(buf)) != -1) zos.write(buf, 0, n);
                    }
                    zos.closeEntry();
                }
            }
            result.savedFile = bundleOut;
            log.append("Bundled ").append(result.signedApks.size()).append(" APKs -> ")
                    .append(formatSize(bundleOut.length())).append("\n");
        }

        return result;
    }

    private static void renameAndSignOne(Context ctx, File inputApk, File outputApk,
                                         String oldPkg, String newPkg, String newLabel,
                                         boolean updateRefs, boolean updateArsc,
                                         ApkSigner.SignerConfig signerConfig,
                                         StringBuilder log) throws Exception {
        File unsignedApk = new File(ctx.getCacheDir(), "unsigned_tmp.apk");
        if (unsignedApk.exists()) unsignedApk.delete();

        byte[] buf = new byte[32768];
        try (ZipFile zf = new ZipFile(inputApk);
             ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(unsignedApk))) {

            ZipEntry manifestEntry = findManifestEntry(zf);
            Enumeration<? extends ZipEntry> entries = zf.entries();
            int copied = 0;
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();

                if (isSignatureFile(name)) {
                    continue;
                }
                if (e.isDirectory()) {
                    continue;
                }

                if (manifestEntry != null && name.equals(manifestEntry.getName())) {
                    byte[] data = readEntryBytes(zf, e);
                    data = ManifestEditor.rewrite(data, newPkg, newLabel, updateRefs, log);
                    writeDeflatedBytes(zos, "AndroidManifest.xml", data);
                } else if (updateArsc && "resources.arsc".equals(name)) {
                    byte[] data = readEntryBytes(zf, e);
                    data = ManifestEditor.rewriteArscStrings(data, oldPkg, newPkg, log);
                    writeStoredBytes(zos, name, data);
                } else if (e.getMethod() == ZipEntry.STORED) {
                    ZipEntry out = new ZipEntry(name);
                    out.setMethod(ZipEntry.STORED);
                    long sz = e.getSize();
                    long crc = e.getCrc();
                    if (sz >= 0 && crc >= 0) {
                        out.setSize(sz);
                        out.setCompressedSize(sz);
                        out.setCrc(crc);
                        zos.putNextEntry(out);
                        try (InputStream is = zf.getInputStream(e)) {
                            int n;
                            while ((n = is.read(buf)) != -1) zos.write(buf, 0, n);
                        }
                        zos.closeEntry();
                    } else {
                        byte[] data = readEntryBytes(zf, e);
                        writeStoredBytes(zos, name, data);
                    }
                } else {
                    ZipEntry out = new ZipEntry(name);
                    out.setMethod(ZipEntry.DEFLATED);
                    zos.putNextEntry(out);
                    try (InputStream is = zf.getInputStream(e)) {
                        int n;
                        while ((n = is.read(buf)) != -1) zos.write(buf, 0, n);
                    }
                    zos.closeEntry();
                }
                copied++;
            }
            log.append("Repacked ").append(copied).append(" entries\n");
        }

        if (outputApk.exists()) outputApk.delete();
        log.append("Signing (v1 + v2 + v3)...\n");
        ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(signerConfig))
                .setInputApk(unsignedApk)
                .setOutputApk(outputApk)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setAlignFileSize(true)
                .build();
        signer.sign();
        unsignedApk.delete();
        log.append("Signed OK (").append(formatSize(outputApk.length())).append(")\n");
    }

    private static boolean isSignatureFile(String name) {
        String upper = name.toUpperCase(Locale.US);
        if (!upper.startsWith("META-INF/")) return false;
        return upper.endsWith(".SF")
                || upper.endsWith(".RSA")
                || upper.endsWith(".DSA")
                || upper.endsWith(".EC")
                || upper.equals("META-INF/MANIFEST.MF")
                || upper.startsWith("META-INF/SIG-");
    }

    private static void writeStoredBytes(ZipOutputStream zos, String name, byte[] data) throws IOException {
        ZipEntry out = new ZipEntry(name);
        out.setMethod(ZipEntry.STORED);
        out.setSize(data.length);
        out.setCompressedSize(data.length);
        CRC32 crc = new CRC32();
        crc.update(data);
        out.setCrc(crc.getValue());
        zos.putNextEntry(out);
        zos.write(data);
        zos.closeEntry();
    }

    private static void writeDeflatedBytes(ZipOutputStream zos, String name, byte[] data) throws IOException {
        ZipEntry out = new ZipEntry(name);
        out.setMethod(ZipEntry.DEFLATED);
        zos.putNextEntry(out);
        zos.write(data);
        zos.closeEntry();
    }

    private static byte[] readEntryBytes(ZipFile zf, ZipEntry e) throws IOException {
        try (InputStream is = zf.getInputStream(e);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void copyStream(InputStream is, File dst) throws IOException {
        try (InputStream in = is; FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) fos.write(buf, 0, n);
        }
    }

    private static long computeCrc(File f) throws IOException {
        CRC32 crc = new CRC32();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = fis.read(buf)) != -1) crc.update(buf, 0, n);
        }
        return crc.getValue();
    }

    static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        f.delete();
    }

    static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    static boolean isValidPackageName(String pkg) {
        if (pkg == null || !pkg.contains(".")) return false;
        return pkg.matches("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$");
    }
}
