package com.RoyalArcade.BombMan;

import android.content.Context;

import com.android.apksig.ApkSigner;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Repackages an APK with a rewritten AndroidManifest.xml and signs it (v1 + v2) using apksig.
 */
final class ApkRenamer {

    static ManifestEditor.ManifestInfo inspectApk(File apkFile) throws IOException {
        try (ZipFile zf = new ZipFile(apkFile)) {
            ZipEntry entry = zf.getEntry("AndroidManifest.xml");
            if (entry == null) {
                throw new IOException("No AndroidManifest.xml found in file");
            }
            byte[] axml = readEntry(zf, entry);
            return ManifestEditor.inspect(axml);
        }
    }

    static void renameAndSign(Context ctx, File inputApk, File outputApk,
                              String newPkg, String newLabel,
                              boolean updateAuthoritiesAndPerms,
                              boolean updateArsc,
                              StringBuilder log) throws Exception {
        File unsignedApk = new File(ctx.getCacheDir(), "unsigned_tmp.apk");
        if (unsignedApk.exists()) unsignedApk.delete();

        ManifestEditor.ManifestInfo info = inspectApk(inputApk);
        String oldPkg = info.packageName;
        if (oldPkg == null || oldPkg.isEmpty()) {
            throw new IOException("Could not determine original package name");
        }

        try (ZipFile zf = new ZipFile(inputApk);
             ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(unsignedApk))) {

            Enumeration<? extends ZipEntry> entries = zf.entries();
            int copied = 0;
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();

                // Strip old signatures
                if (isSignatureFile(name)) {
                    continue;
                }

                byte[] data = readEntry(zf, e);

                if ("AndroidManifest.xml".equals(name)) {
                    data = ManifestEditor.rewrite(data, newPkg, newLabel, updateAuthoritiesAndPerms, log);
                    writeDeflated(zos, name, data);
                } else if (updateArsc && "resources.arsc".equals(name)) {
                    data = ManifestEditor.rewriteArscStrings(data, oldPkg, newPkg, log);
                    writeStored(zos, name, data);
                } else if (e.getMethod() == ZipEntry.STORED) {
                    writeStored(zos, name, data);
                } else {
                    writeDeflated(zos, name, data);
                }
                copied++;
            }
            log.append("Repacked ").append(copied).append(" entries\n");
        }

        // Load bundled PKCS12 signer generated during build
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (InputStream is = ctx.getAssets().open("signer.p12")) {
            ks.load(is, "android".toCharArray());
        }
        String alias = ks.aliases().nextElement();
        PrivateKey privateKey = (PrivateKey) ks.getKey(alias, "android".toCharArray());
        Certificate cert = ks.getCertificate(alias);
        X509Certificate x509 = (X509Certificate) cert;

        ApkSigner.SignerConfig signerConfig = new ApkSigner.SignerConfig.Builder(
                "APK_RENAMER", privateKey, Collections.singletonList(x509)
        ).build();

        if (outputApk.exists()) outputApk.delete();

        log.append("Signing APK (v1 + v2)...\n");
        ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(signerConfig))
                .setInputApk(unsignedApk)
                .setOutputApk(outputApk)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(false)
                .setAlignFileSize(true)
                .build();
        signer.sign();

        unsignedApk.delete();
        log.append("Signed OK! Output size: ").append(formatSize(outputApk.length())).append("\n");
    }

    private static boolean isSignatureFile(String name) {
        String upper = name.toUpperCase(Locale.US);
        if (!upper.startsWith("META-INF/")) return false;
        return upper.endsWith(".SF")
                || upper.endsWith(".RSA")
                || upper.endsWith(".DSA")
                || upper.endsWith(".EC")
                || upper.equals("META-INF/MANIFEST.MF");
    }

    private static void writeStored(ZipOutputStream zos, String name, byte[] data) throws IOException {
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

    private static void writeDeflated(ZipOutputStream zos, String name, byte[] data) throws IOException {
        ZipEntry out = new ZipEntry(name);
        out.setMethod(ZipEntry.DEFLATED);
        zos.putNextEntry(out);
        zos.write(data);
        zos.closeEntry();
    }

    private static byte[] readEntry(ZipFile zf, ZipEntry e) throws IOException {
        try (InputStream is = zf.getInputStream(e);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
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
