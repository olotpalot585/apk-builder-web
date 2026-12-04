package com.apkbuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Pure-Java 4-byte alignment fallback for devices where the native zipalign
 * binary cannot run (non-arm64 with no imported toolchain). Rewrites the APK
 * so every STORED entry's data starts on a 4-byte boundary - what
 * "zipalign -f 4" guarantees. DEFLATED entries pass through as-is.
 */
public final class JavaZipAligner {
    private JavaZipAligner() {}

    private static final int ALIGN = 4;

    static class Entry {
        String name;
        boolean stored;
        byte[] raw;      // uncompressed bytes
        byte[] payload;  // bytes as written (raw for STORED, deflated for others)
        long crc;
        int extraPad;
    }

    public static void align(File inApk, File outApk, BuildLogger log) throws BuildException {
        List<Entry> entries = new ArrayList<Entry>();
        try {
            ZipFile zin = new ZipFile(inApk);
            try {
                Enumeration<? extends ZipEntry> en = zin.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory()) continue;
                    Entry ne = new Entry();
                    ne.name = e.getName();
                    // dex + arsc must be STORED so alignment applies to them.
                    ne.stored = e.getMethod() == ZipEntry.STORED
                            || ne.name.equals("resources.arsc")
                            || ne.name.endsWith(".dex");
                    InputStream in = zin.getInputStream(e);
                    try {
                        ne.raw = Util.readAll(in);
                    } finally {
                        in.close();
                    }
                    CRC32 c = new CRC32();
                    c.update(ne.raw);
                    ne.crc = c.getValue();
                    if (ne.stored) {
                        ne.payload = ne.raw;
                    } else {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        DeflaterOutputStream dos = new DeflaterOutputStream(bos);
                        dos.write(ne.raw);
                        dos.finish();
                        dos.flush();
                        ne.payload = bos.toByteArray();
                    }
                    entries.add(ne);
                }
            } finally {
                zin.close();
            }
        } catch (IOException e) {
            throw new BuildException("ZipAlign", "Java aligner could not read APK: " + e);
        }
        // Padding math: data offset = running offset + 30 + nameLen + pad.
        long offset = 0;
        for (Entry e : entries) {
            byte[] nb = utf8(e.name);
            if (e.stored) {
                int mod = (int) ((offset + 30 + nb.length) % ALIGN);
                e.extraPad = mod == 0 ? 0 : (ALIGN - mod);
            } else {
                e.extraPad = 0;
            }
            offset += 30 + nb.length + e.extraPad + e.payload.length;
        }
        if (outApk.exists()) outApk.delete();
        try {
            FileOutputStream fos = new FileOutputStream(outApk);
            try {
                List<Long> localOffs = new ArrayList<Long>();
                for (Entry e : entries) {
                    localOffs.add(Long.valueOf(fos.getChannel().position()));
                    writeLocal(fos, e);
                    fos.write(e.payload);
                }
                long centralStart = fos.getChannel().position();
                for (int i = 0; i < entries.size(); i++) {
                    writeCentral(fos, entries.get(i), localOffs.get(i).longValue());
                }
                long centralSize = fos.getChannel().position() - centralStart;
                writeEnd(fos, entries.size(), centralSize, centralStart);
            } finally {
                fos.close();
            }
        } catch (IOException e) {
            throw new BuildException("ZipAlign", "Java aligner could not write APK: " + e);
        }
        if (log != null) log.log("ZipAlign", "Aligned with pure-Java fallback (4-byte): " + outApk.getName());
    }

    static byte[] utf8(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (Exception e) {
            return s.getBytes();
        }
    }

    static void writeLocal(OutputStream o, Entry e) throws IOException {
        byte[] nb = utf8(e.name);
        writeInt(o, 0x04034b50);
        writeShort(o, 20);
        writeShort(o, 0x0800);
        writeShort(o, e.stored ? 0 : 8);
        writeShort(o, 0);
        writeShort(o, 0);
        writeInt(o, e.crc);
        if (e.stored) {
            writeInt(o, e.raw.length);
            writeInt(o, e.raw.length);
        } else {
            writeInt(o, e.payload.length);
            writeInt(o, e.raw.length);
        }
        writeShort(o, nb.length);
        writeShort(o, e.extraPad);
        o.write(nb);
        for (int i = 0; i < e.extraPad; i++) o.write(0);
    }

    static void writeCentral(OutputStream o, Entry e, long localOff) throws IOException {
        byte[] nb = utf8(e.name);
        writeInt(o, 0x02014b50);
        writeShort(o, 20);
        writeShort(o, 20);
        writeShort(o, 0x0800);
        writeShort(o, e.stored ? 0 : 8);
        writeShort(o, 0);
        writeShort(o, 0);
        writeInt(o, e.crc);
        if (e.stored) {
            writeInt(o, e.raw.length);
            writeInt(o, e.raw.length);
        } else {
            writeInt(o, e.payload.length);
            writeInt(o, e.raw.length);
        }
        writeShort(o, nb.length);
        writeShort(o, e.extraPad);
        writeShort(o, 0);
        writeShort(o, 0);
        writeShort(o, 0);
        writeInt(o, 0);
        writeInt(o, localOff);
        o.write(nb);
        for (int i = 0; i < e.extraPad; i++) o.write(0);
    }

    static void writeEnd(OutputStream o, int count, long centralSize, long centralStart) throws IOException {
        writeInt(o, 0x06054b50);
        writeShort(o, 0);
        writeShort(o, 0);
        writeShort(o, count);
        writeShort(o, count);
        writeInt(o, centralSize);
        writeInt(o, centralStart);
        writeShort(o, 0);
    }

    static void writeShort(OutputStream o, int v) throws IOException {
        o.write(v & 0xFF);
        o.write((v >> 8) & 0xFF);
    }

    static void writeInt(OutputStream o, long v) throws IOException {
        o.write((int) (v & 0xFF));
        o.write((int) ((v >> 8) & 0xFF));
        o.write((int) ((v >> 16) & 0xFF));
        o.write((int) ((v >> 24) & 0xFF));
    }

    /** Best-effort verify: STORED entries' data offsets are 4-byte aligned. */
    public static boolean verify(File apk) {
        FileInputStreamHolder h = new FileInputStreamHolder(apk);
        if (h.data == null) return false;
        byte[] buf = h.data;
        int pos = 0;
        try {
            while (pos + 30 <= buf.length) {
                int sig = sigAt(buf, pos);
                if (sig == 0x06054b50 || sig == 0x02014b50) break;
                if (sig != 0x04034b50) break;
                int method = u16(buf, pos + 8);
                int nameLen = u16(buf, pos + 26);
                int extraLen = u16(buf, pos + 28);
                long compSize = u32(buf, pos + 18);
                long dataOff = (long) pos + 30 + nameLen + extraLen;
                if (method == 0 && dataOff % 4 != 0) return false;
                pos = (int) (dataOff + compSize);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static int sigAt(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8) | ((b[p + 2] & 0xFF) << 16) | ((b[p + 3] & 0xFF) << 24);
    }

    static int u16(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8);
    }

    static long u32(byte[] b, int p) {
        return ((long) (b[p] & 0xFF)) | (((long) (b[p + 1] & 0xFF)) << 8)
                | (((long) (b[p + 2] & 0xFF)) << 16) | (((long) (b[p + 3] & 0xFF)) << 24);
    }

    static class FileInputStreamHolder {
        byte[] data;
        FileInputStreamHolder(File f) {
            java.io.FileInputStream fis = null;
            try {
                fis = new java.io.FileInputStream(f);
                data = Util.readAll(fis);
            } catch (Exception e) {
                data = null;
            } finally {
                if (fis != null) try { fis.close(); } catch (Exception ignored) { }
            }
        }
    }

    /** Inflater helper kept for tests. */
    @SuppressWarnings("unused")
    static byte[] inflate(byte[] deflated) throws IOException {
        InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(deflated));
        try {
            return Util.readAll(in);
        } finally {
            in.close();
        }
    }
}
