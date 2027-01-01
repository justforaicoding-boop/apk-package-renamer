package com.RoyalArcade.BombMan;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal Android ResStringPool (chunk type 0x0001) parser and writer.
 * Supports UTF-8 and UTF-16LE pools and preserves style data.
 */
final class ResStringPool {
    static final int CHUNK_STRING_POOL = 0x0001;
    static final int FLAG_UTF8 = 1 << 8;

    final int headerSize;
    final int flags;
    final List<String> strings;
    final byte[] styleOffsetsBytes;
    final byte[] styleDataBytes;
    final int styleCount;

    private ResStringPool(int headerSize, int flags, List<String> strings,
                          int styleCount, byte[] styleOffsetsBytes, byte[] styleDataBytes) {
        this.headerSize = headerSize;
        this.flags = flags;
        this.strings = strings;
        this.styleCount = styleCount;
        this.styleOffsetsBytes = styleOffsetsBytes;
        this.styleDataBytes = styleDataBytes;
    }

    static ResStringPool parse(byte[] data, int offset) throws IOException {
        ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int type = bb.getShort(offset) & 0xFFFF;
        if (type != CHUNK_STRING_POOL) {
            throw new IOException("Expected string pool chunk, got 0x" + Integer.toHexString(type));
        }
        int headerSize = bb.getShort(offset + 2) & 0xFFFF;
        int chunkSize = bb.getInt(offset + 4);
        int stringCount = bb.getInt(offset + 8);
        int styleCount = bb.getInt(offset + 12);
        int flags = bb.getInt(offset + 16);
        int stringsStart = bb.getInt(offset + 20);
        int stylesStart = bb.getInt(offset + 24);
        boolean isUtf8 = (flags & FLAG_UTF8) != 0;

        int offsetsBase = offset + headerSize;
        int[] strOffsets = new int[stringCount];
        for (int i = 0; i < stringCount; i++) {
            strOffsets[i] = bb.getInt(offsetsBase + i * 4);
        }

        byte[] styleOffBytes = new byte[styleCount * 4];
        if (styleCount > 0) {
            System.arraycopy(data, offsetsBase + stringCount * 4, styleOffBytes, 0, styleOffBytes.length);
        }

        List<String> list = new ArrayList<>(stringCount);
        int strBase = offset + stringsStart;
        for (int i = 0; i < stringCount; i++) {
            int pos = strBase + strOffsets[i];
            if (isUtf8) {
                // First length: UTF-16 char count (skip)
                int p = pos;
                int b1 = data[p++] & 0xFF;
                if ((b1 & 0x80) != 0) p++;
                // Second length: UTF-8 byte length
                int byteLen = data[p++] & 0xFF;
                if ((byteLen & 0x80) != 0) {
                    byteLen = ((byteLen & 0x7F) << 8) | (data[p++] & 0xFF);
                }
                list.add(new String(data, p, byteLen, StandardCharsets.UTF_8));
            } else {
                int len = bb.getShort(pos) & 0xFFFF;
                int p = pos + 2;
                if ((len & 0x8000) != 0) {
                    int low = bb.getShort(p) & 0xFFFF;
                    p += 2;
                    len = ((len & 0x7FFF) << 16) | low;
                }
                list.add(new String(data, p, len * 2, StandardCharsets.UTF_16LE));
            }
        }

        byte[] styleData = new byte[0];
        if (styleCount > 0 && stylesStart > 0 && stylesStart < chunkSize) {
            int len = chunkSize - stylesStart;
            styleData = new byte[len];
            System.arraycopy(data, offset + stylesStart, styleData, 0, len);
        }

        return new ResStringPool(headerSize, flags, list, styleCount, styleOffBytes, styleData);
    }

    int addString(String s) {
        int idx = strings.size();
        strings.add(s);
        return idx;
    }

    byte[] build() throws IOException {
        boolean isUtf8 = (flags & FLAG_UTF8) != 0;
        // Clear SORTED flag since we may edit/append strings
        int outFlags = flags & ~(1);

        int stringCount = strings.size();
        int[] offsets = new int[stringCount];
        ByteArrayOutputStream strBuf = new ByteArrayOutputStream();

        for (int i = 0; i < stringCount; i++) {
            offsets[i] = strBuf.size();
            String s = strings.get(i);
            if (isUtf8) {
                byte[] utf8 = s.getBytes(StandardCharsets.UTF_8);
                writeUtf8Len(strBuf, s.length());
                writeUtf8Len(strBuf, utf8.length);
                strBuf.write(utf8);
                strBuf.write(0);
            } else {
                int charLen = s.length();
                if (charLen >= 0x8000) {
                    int hi = ((charLen >>> 16) & 0x7FFF) | 0x8000;
                    int lo = charLen & 0xFFFF;
                    strBuf.write(hi & 0xFF);
                    strBuf.write((hi >>> 8) & 0xFF);
                    strBuf.write(lo & 0xFF);
                    strBuf.write((lo >>> 8) & 0xFF);
                } else {
                    strBuf.write(charLen & 0xFF);
                    strBuf.write((charLen >>> 8) & 0xFF);
                }
                byte[] u16 = s.getBytes(StandardCharsets.UTF_16LE);
                strBuf.write(u16);
                strBuf.write(0);
                strBuf.write(0);
            }
        }

        // Pad string data to 4-byte boundary
        while ((strBuf.size() & 3) != 0) {
            strBuf.write(0);
        }
        byte[] strBytes = strBuf.toByteArray();

        int hdrSize = 28;
        int stringsStart = hdrSize + stringCount * 4 + styleCount * 4;
        int stylesStart = (styleCount > 0) ? (stringsStart + strBytes.length) : 0;
        int totalSize = stringsStart + strBytes.length + styleDataBytes.length;

        ByteBuffer out = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN);
        out.putShort((short) CHUNK_STRING_POOL);
        out.putShort((short) hdrSize);
        out.putInt(totalSize);
        out.putInt(stringCount);
        out.putInt(styleCount);
        out.putInt(outFlags);
        out.putInt(stringsStart);
        out.putInt(stylesStart);

        for (int off : offsets) {
            out.putInt(off);
        }
        if (styleOffsetsBytes.length > 0) {
            out.put(styleOffsetsBytes);
        }
        out.put(strBytes);
        if (styleDataBytes.length > 0) {
            out.put(styleDataBytes);
        }
        return out.array();
    }

    private static void writeUtf8Len(ByteArrayOutputStream out, int len) {
        if (len >= 0x80) {
            out.write(((len >>> 8) & 0x7F) | 0x80);
            out.write(len & 0xFF);
        } else {
            out.write(len);
        }
    }
}
