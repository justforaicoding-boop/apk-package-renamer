package com.RoyalArcade.BombMan;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

/**
 * Targeted binary AndroidManifest.xml (AXML) editor.
 * Rewrites package name, expands shorthand component class names (.MainActivity -> oldPkg.MainActivity),
 * updates provider authorities & custom permissions, and optionally replaces app label.
 */
final class ManifestEditor {
    private static final int CHUNK_AXML_FILE = 0x0003;
    private static final int CHUNK_STRING_POOL = 0x0001;
    private static final int CHUNK_XML_START_ELEMENT = 0x0102;
    private static final int TYPE_STRING = 0x03;

    static final class ManifestInfo {
        String packageName;
        String versionName;
    }

    static ManifestInfo inspect(byte[] axml) throws IOException {
        ManifestInfo info = new ManifestInfo();
        ByteBuffer bb = ByteBuffer.wrap(axml).order(ByteOrder.LITTLE_ENDIAN);
        int type = bb.getShort(0) & 0xFFFF;
        if (type != CHUNK_AXML_FILE) {
            throw new IOException("Invalid AndroidManifest.xml header");
        }
        int headerSize = bb.getShort(2) & 0xFFFF;
        int pos = headerSize;
        ResStringPool pool = null;

        while (pos + 8 <= axml.length) {
            int cType = bb.getShort(pos) & 0xFFFF;
            int cSize = bb.getInt(pos + 4);
            if (cSize < 8 || pos + cSize > axml.length) break;

            if (cType == CHUNK_STRING_POOL) {
                pool = ResStringPool.parse(axml, pos);
            } else if (cType == CHUNK_XML_START_ELEMENT && pool != null) {
                int extPos = pos + 16;
                int nameIdx = bb.getInt(extPos + 4);
                String tag = (nameIdx >= 0 && nameIdx < pool.strings.size()) ? pool.strings.get(nameIdx) : "";
                if ("manifest".equals(tag)) {
                    int attrStart = bb.getShort(extPos + 8) & 0xFFFF;
                    int attrSize = bb.getShort(extPos + 10) & 0xFFFF;
                    int attrCount = bb.getShort(extPos + 12) & 0xFFFF;
                    int attrsPos = extPos + attrStart;
                    for (int i = 0; i < attrCount; i++) {
                        int a = attrsPos + i * attrSize;
                        int aNameIdx = bb.getInt(a + 4);
                        int aRawIdx = bb.getInt(a + 8);
                        int aDataType = bb.get(a + 15) & 0xFF;
                        int aData = bb.getInt(a + 16);
                        String aName = (aNameIdx >= 0 && aNameIdx < pool.strings.size()) ? pool.strings.get(aNameIdx) : "";
                        String val = getStringVal(pool, aRawIdx, aDataType, aData);
                        if ("package".equals(aName)) info.packageName = val;
                        if ("versionName".equals(aName)) info.versionName = val;
                    }
                    break;
                }
            }
            pos += cSize;
        }
        return info;
    }

    static byte[] rewrite(byte[] axml, String newPkg, String newLabel,
                          boolean updateAuthoritiesAndPerms, StringBuilder log) throws IOException {
        byte[] work = axml.clone();
        ByteBuffer bb = ByteBuffer.wrap(work).order(ByteOrder.LITTLE_ENDIAN);
        int fileType = bb.getShort(0) & 0xFFFF;
        if (fileType != CHUNK_AXML_FILE) {
            throw new IOException("Invalid AndroidManifest.xml");
        }
        int fileHeaderSize = bb.getShort(2) & 0xFFFF;

        int poolOffset = -1;
        int poolSize = 0;
        ResStringPool pool = null;

        int pos = fileHeaderSize;
        while (pos + 8 <= work.length) {
            int cType = bb.getShort(pos) & 0xFFFF;
            int cSize = bb.getInt(pos + 4);
            if (cSize < 8 || pos + cSize > work.length) break;
            if (cType == CHUNK_STRING_POOL) {
                poolOffset = pos;
                poolSize = cSize;
                pool = ResStringPool.parse(work, pos);
                break;
            }
            pos += cSize;
        }
        if (pool == null) {
            throw new IOException("No string pool found in AndroidManifest.xml");
        }

        // First find old package name
        ManifestInfo info = inspect(work);
        String oldPkg = info.packageName;
        if (oldPkg == null || oldPkg.isEmpty()) {
            throw new IOException("Could not read current package name from manifest");
        }
        if (oldPkg.equals(newPkg)) {
            throw new IOException("New package name is the same as the current one");
        }

        Map<String, Integer> addedCache = new HashMap<>();
        int changedCount = 0;
        int expandedCount = 0;

        pos = poolOffset + poolSize;
        while (pos + 8 <= work.length) {
            int cType = bb.getShort(pos) & 0xFFFF;
            int cSize = bb.getInt(pos + 4);
            if (cSize < 8 || pos + cSize > work.length) break;

            if (cType == CHUNK_XML_START_ELEMENT) {
                int extPos = pos + 16;
                int nameIdx = bb.getInt(extPos + 4);
                String tag = getStr(pool, nameIdx);
                int attrStart = bb.getShort(extPos + 8) & 0xFFFF;
                int attrSize = bb.getShort(extPos + 10) & 0xFFFF;
                int attrCount = bb.getShort(extPos + 12) & 0xFFFF;
                int attrsPos = extPos + attrStart;

                for (int i = 0; i < attrCount; i++) {
                    int a = attrsPos + i * attrSize;
                    int aNameIdx = bb.getInt(a + 4);
                    int aRawIdx = bb.getInt(a + 8);
                    int aDataType = bb.get(a + 15) & 0xFF;
                    int aData = bb.getInt(a + 16);
                    String aName = getStr(pool, aNameIdx);
                    String val = getStringVal(pool, aRawIdx, aDataType, aData);

                    // 1. manifest package
                    if ("manifest".equals(tag) && "package".equals(aName)) {
                        int newIdx = getOrAdd(pool, addedCache, newPkg);
                        setAttrString(bb, a, newIdx);
                        changedCount++;
                        continue;
                    }

                    // 2. optional new app label
                    if ("application".equals(tag) && "label".equals(aName) && newLabel != null && !newLabel.isEmpty()) {
                        int newIdx = getOrAdd(pool, addedCache, newLabel);
                        setAttrString(bb, a, newIdx);
                        changedCount++;
                        continue;
                    }

                    // 3. Expand shorthand component class names BEFORE changing package
                    if (isComponentTag(tag) && "name".equals(aName) && val != null && !val.isEmpty()) {
                        String expanded = null;
                        if (val.startsWith(".")) {
                            expanded = oldPkg + val;
                        } else if (!val.contains(".")) {
                            expanded = oldPkg + "." + val;
                        }
                        if (expanded != null) {
                            int newIdx = getOrAdd(pool, addedCache, expanded);
                            setAttrString(bb, a, newIdx);
                            expandedCount++;
                        }
                        continue;
                    }

                    if (!updateAuthoritiesAndPerms || val == null || val.isEmpty()) {
                        continue;
                    }

                    // 4. provider android:authorities (can contain semicolon-separated values)
                    if ("provider".equals(tag) && "authorities".equals(aName)) {
                        String replaced = replaceAuthorities(val, oldPkg, newPkg);
                        if (!replaced.equals(val)) {
                            int newIdx = getOrAdd(pool, addedCache, replaced);
                            setAttrString(bb, a, newIdx);
                            changedCount++;
                        }
                        continue;
                    }

                    // 5. custom permissions declared/referenced by this package
                    boolean isPermAttr =
                            (("permission".equals(tag) || "permission-group".equals(tag) || "uses-permission".equals(tag)) && "name".equals(aName))
                                    || "permission".equals(aName)
                                    || "readPermission".equals(aName)
                                    || "writePermission".equals(aName);

                    if (isPermAttr && (val.equals(oldPkg) || val.startsWith(oldPkg + "."))) {
                        String replaced = newPkg + val.substring(oldPkg.length());
                        int newIdx = getOrAdd(pool, addedCache, replaced);
                        setAttrString(bb, a, newIdx);
                        changedCount++;
                    }
                }
            }
            pos += cSize;
        }

        byte[] newPoolBytes = pool.build();
        ByteArrayOutputStream out = new ByteArrayOutputStream(work.length + 1024);
        out.write(work, 0, poolOffset);
        out.write(newPoolBytes);
        out.write(work, poolOffset + poolSize, work.length - (poolOffset + poolSize));

        byte[] result = out.toByteArray();
        ByteBuffer outBb = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN);
        outBb.putInt(4, result.length);

        log.append("Manifest: ").append(oldPkg).append(" -> ").append(newPkg)
                .append(" (").append(changedCount).append(" attrs updated, ")
                .append(expandedCount).append(" class names expanded)\n");
        return result;
    }

    static byte[] rewriteArscStrings(byte[] arsc, String oldPkg, String newPkg, StringBuilder log) throws IOException {
        ByteBuffer bb = ByteBuffer.wrap(arsc).order(ByteOrder.LITTLE_ENDIAN);
        int type = bb.getShort(0) & 0xFFFF;
        if (type != 0x0002) {
            return arsc;
        }
        int headerSize = bb.getShort(2) & 0xFFFF;
        int poolOffset = headerSize;
        int cType = bb.getShort(poolOffset) & 0xFFFF;
        if (cType != CHUNK_STRING_POOL) {
            return arsc;
        }
        int poolSize = bb.getInt(poolOffset + 4);
        ResStringPool pool = ResStringPool.parse(arsc, poolOffset);
        int replaced = 0;
        for (int i = 0; i < pool.strings.size(); i++) {
            String s = pool.strings.get(i);
            if (s.equals(oldPkg)) {
                pool.strings.set(i, newPkg);
                replaced++;
            } else if (s.startsWith(oldPkg + ".fileprovider") || s.startsWith(oldPkg + ".provider")) {
                pool.strings.set(i, newPkg + s.substring(oldPkg.length()));
                replaced++;
            }
        }
        if (replaced == 0) {
            return arsc;
        }
        byte[] newPoolBytes = pool.build();
        ByteArrayOutputStream out = new ByteArrayOutputStream(arsc.length + 256);
        out.write(arsc, 0, poolOffset);
        out.write(newPoolBytes);
        out.write(arsc, poolOffset + poolSize, arsc.length - (poolOffset + poolSize));
        byte[] result = out.toByteArray();
        ByteBuffer outBb = ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN);
        outBb.putInt(4, result.length);
        log.append("resources.arsc: replaced ").append(replaced).append(" exact strings\n");
        return result;
    }

    private static boolean isComponentTag(String tag) {
        return "application".equals(tag)
                || "activity".equals(tag)
                || "activity-alias".equals(tag)
                || "service".equals(tag)
                || "receiver".equals(tag)
                || "provider".equals(tag);
    }

    private static String replaceAuthorities(String val, String oldPkg, String newPkg) {
        String[] parts = val.split(";");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(';');
            String p = parts[i];
            if (p.equals(oldPkg) || p.startsWith(oldPkg + ".")) {
                sb.append(newPkg).append(p.substring(oldPkg.length()));
            } else {
                sb.append(p);
            }
        }
        return sb.toString();
    }

    private static int getOrAdd(ResStringPool pool, Map<String, Integer> cache, String s) {
        Integer existing = cache.get(s);
        if (existing != null) return existing;
        int idx = pool.addString(s);
        cache.put(s, idx);
        return idx;
    }

    private static void setAttrString(ByteBuffer bb, int attrOffset, int stringIdx) {
        bb.putInt(attrOffset + 8, stringIdx);
        bb.putShort(attrOffset + 12, (short) 8);
        bb.put(attrOffset + 14, (byte) 0);
        bb.put(attrOffset + 15, (byte) TYPE_STRING);
        bb.putInt(attrOffset + 16, stringIdx);
    }

    private static String getStr(ResStringPool pool, int idx) {
        return (idx >= 0 && idx < pool.strings.size()) ? pool.strings.get(idx) : "";
    }

    private static String getStringVal(ResStringPool pool, int rawIdx, int dataType, int data) {
        if (rawIdx >= 0 && rawIdx < pool.strings.size()) {
            return pool.strings.get(rawIdx);
        }
        if (dataType == TYPE_STRING && data >= 0 && data < pool.strings.size()) {
            return pool.strings.get(data);
        }
        return null;
    }
}
