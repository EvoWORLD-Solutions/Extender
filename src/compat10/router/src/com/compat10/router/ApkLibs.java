package com.compat10.router;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

// app with android:extractNativeLibs="false" (Android 6) want its library direct from APK, Android 10 linker do that
// ("base.apk!/lib/armeabi-v7a"), library folder is empty. but KitKat always unpack. so for this app on Android 10
// skip unpack and remove old copy. some app check where its library come from
// only when every library is uncompressed and at 4 KB boundary, linker need this. else KitKat unpack as before
final class ApkLibs {
    private static final String TAG = "compat10router";
    private static final String LIBS = "lib/armeabi-v7a/";
    private static final int EXTRACT_NATIVE_LIBS = 0x010104ea;  // android.R.attr.extractNativeLibs
    private static final int PAGE = 4096;

    private ApkLibs() {}

    // package name if manifest say extractNativeLibs="false", else null
    static String noExtract(File apk) {
        try {
            final ByteBuffer b = manifest(apk);
            if (b == null || b.getShort(0) != 0x0003) return null;
            String[] strings = null;
            int[] ids = new int[0];
            String pkg = null;
            int p = b.getShort(2) & 0xffff;
            while (p + 8 <= b.limit()) {
                final int type = b.getShort(p) & 0xffff, size = b.getInt(p + 4);
                if (size < 8) break;
                if (type == 0x0001) {
                    strings = strings(b, p);
                } else if (type == 0x0180) {
                    ids = new int[(size - 8) / 4];
                    for (int i = 0; i < ids.length; i++) ids[i] = b.getInt(p + 8 + i * 4);
                } else if (type == 0x0102 && strings != null) {
                    final int nameIdx = b.getInt(p + 20);
                    final String element = nameIdx >= 0 && nameIdx < strings.length ? strings[nameIdx] : "";
                    final int attrStart = p + 16 + (b.getShort(p + 24) & 0xffff), attrSize = b.getShort(p + 26) & 0xffff;
                    final int count = b.getShort(p + 28) & 0xffff;
                    for (int i = 0; i < count; i++) {
                        final int a = attrStart + i * attrSize;
                        final int name = b.getInt(a + 4), raw = b.getInt(a + 8), dataType = b.get(a + 15) & 0xff;
                        final int data = b.getInt(a + 16);
                        if ("manifest".equals(element) && name >= 0 && name < strings.length && "package".equals(strings[name])) {
                            pkg = raw >= 0 && raw < strings.length ? strings[raw]
                                    : dataType == 0x03 && data >= 0 && data < strings.length ? strings[data] : null;
                        }
                        if ("application".equals(element) && name >= 0 && name < ids.length && ids[name] == EXTRACT_NATIVE_LIBS) {
                            return dataType == 0x12 && data == 0 ? pkg : null;  // boolean false
                        }
                    }
                    if ("application".equals(element)) return null;  // not set = true
                }
                p += size;
            }
        } catch (Exception e) {
            Log.w(TAG, "manifest of " + apk + " not read", e);
        }
        return null;
    }

    // true if every armeabi-v7a library can be mapped from APK: stored, data at page boundary
    static boolean mappable(File apk) {
        RandomAccessFile f = null;
        try {
            f = new RandomAccessFile(apk, "r");
            final long length = f.length();
            final int tail = (int) Math.min(length, 0xffff + 22);
            final byte[] end = new byte[tail];
            f.seek(length - tail);
            f.readFully(end);
            final ByteBuffer e = ByteBuffer.wrap(end).order(ByteOrder.LITTLE_ENDIAN);
            int eocd = -1;
            for (int i = tail - 22; i >= 0; i--) {
                if (e.getInt(i) == 0x06054b50) {
                    eocd = i;
                    break;
                }
            }
            if (eocd < 0) return false;
            final int entries = e.getShort(eocd + 10) & 0xffff;
            final long cdSize = e.getInt(eocd + 12) & 0xffffffffL, cdOffset = e.getInt(eocd + 16) & 0xffffffffL;
            final byte[] cd = new byte[(int) cdSize];
            f.seek(cdOffset);
            f.readFully(cd);
            final ByteBuffer c = ByteBuffer.wrap(cd).order(ByteOrder.LITTLE_ENDIAN);
            final byte[] local = new byte[30];
            int p = 0;
            for (int i = 0; i < entries; i++) {
                if (c.getInt(p) != 0x02014b50) return false;
                final int method = c.getShort(p + 10) & 0xffff;
                final int nameLen = c.getShort(p + 28) & 0xffff, extraLen = c.getShort(p + 30) & 0xffff;
                final int commentLen = c.getShort(p + 32) & 0xffff;
                final long headerOffset = c.getInt(p + 42) & 0xffffffffL;
                final String name = new String(cd, p + 46, nameLen, Charset.forName("UTF-8"));
                p += 46 + nameLen + extraLen + commentLen;
                if (!name.startsWith(LIBS) || !name.endsWith(".so") || name.indexOf('/', LIBS.length()) >= 0) continue;
                if (method != 0) return false;  // compressed
                f.seek(headerOffset);
                f.readFully(local);
                final ByteBuffer l = ByteBuffer.wrap(local).order(ByteOrder.LITTLE_ENDIAN);
                if (l.getInt(0) != 0x04034b50) return false;
                final long data = headerOffset + 30 + (l.getShort(26) & 0xffff) + (l.getShort(28) & 0xffff);
                if (data % PAGE != 0) return false;
            }
            return true;
        } catch (Exception ex) {
            Log.w(TAG, "libraries of " + apk + " not checked", ex);
            return false;
        } finally {
            try {
                if (f != null) f.close();
            } catch (IOException ignored) {
                // read only
            }
        }
    }

    // base and all splits (folder or null) can be mapped
    static boolean mappable(File base, File splits) {
        if (!mappable(base)) return false;
        final File[] apks = splits != null ? splits.listFiles() : null;
        if (apks != null) {
            for (File apk : apks) {
                if (apk.getName().endsWith(".apk") && !mappable(apk)) return false;
            }
        }
        return true;
    }

    // remove unpacked library from app folder. folder itself stay, empty like Android 10. return how many
    static int clear(File dir) {
        int count = 0;
        final File[] files = dir != null ? dir.listFiles() : null;
        if (files == null) return 0;
        for (File f : files) {
            final String n = f.getName();
            if ((n.endsWith(".so") || n.endsWith(".so.part")) && f.isFile() && f.delete()) count++;
        }
        return count;
    }

    private static ByteBuffer manifest(File apk) throws IOException {
        final ZipFile zip = new ZipFile(apk);
        try {
            final ZipEntry e = zip.getEntry("AndroidManifest.xml");
            if (e == null) return null;
            final InputStream in = zip.getInputStream(e);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) != -1; ) out.write(b, 0, n);
            in.close();
            return ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        } finally {
            zip.close();
        }
    }

    private static String[] strings(ByteBuffer b, int p) {
        final int count = b.getInt(p + 8), flags = b.getInt(p + 16), start = p + b.getInt(p + 20);
        final boolean utf8 = (flags & 0x100) != 0;
        final String[] out = new String[count];
        final int offsets = p + (b.getShort(p + 2) & 0xffff);
        for (int i = 0; i < count; i++) {
            int s = start + b.getInt(offsets + i * 4);
            if (utf8) {
                s += (b.get(s) & 0x80) != 0 ? 2 : 1;
                int len = b.get(s) & 0xff;
                if ((len & 0x80) != 0) {
                    len = (len & 0x7f) << 8 | (b.get(s + 1) & 0xff);
                    s += 2;
                } else {
                    s += 1;
                }
                final byte[] bytes = new byte[len];
                for (int j = 0; j < len; j++) bytes[j] = b.get(s + j);
                out[i] = new String(bytes, Charset.forName("UTF-8"));
            } else {
                int len = b.getShort(s) & 0xffff;
                if ((len & 0x8000) != 0) {
                    len = (len & 0x7fff) << 16 | (b.getShort(s + 2) & 0xffff);
                    s += 4;
                } else {
                    s += 2;
                }
                final char[] chars = new char[len];
                for (int j = 0; j < len; j++) chars[j] = (char) b.getShort(s + j * 2);
                out[i] = new String(chars);
            }
        }
        return out;
    }

    // test on phone: CLASSPATH=router.apk app_process / com.compat10.router.ApkLibs <apk> [splits folder]
    public static void main(String[] args) {
        final File base = new File(args[0]);
        System.out.println("package with extractNativeLibs=false: " + noExtract(base));
        System.out.println("mappable: " + mappable(base, args.length > 1 ? new File(args[1]) : null));
    }
}
