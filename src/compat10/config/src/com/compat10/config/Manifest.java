package com.compat10.config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

// package, versionCode and split of APK, read from compiled AndroidManifest.xml. outside installer KitKat parser refuse app
// for newer Android (minSdkVersion above 19), and it does not know split
final class Manifest {
    String packageName, split;
    int versionCode;

    private Manifest() {}

    static Manifest read(File apk) throws IOException {
        final ZipFile zip = new ZipFile(apk);
        try {
            final ZipEntry e = zip.getEntry("AndroidManifest.xml");
            if (e == null) throw new IOException("no manifest in " + apk.getName());
            final InputStream in = zip.getInputStream(e);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) != -1; ) out.write(b, 0, n);
            in.close();
            return parse(ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.LITTLE_ENDIAN));
        } finally {
            zip.close();
        }
    }

    private static Manifest parse(ByteBuffer b) throws IOException {
        if (b.getShort(0) != 0x0003) throw new IOException("not a compiled manifest");
        String[] strings = null;
        int p = b.getShort(2) & 0xffff;
        while (p + 8 <= b.limit()) {
            final int type = b.getShort(p) & 0xffff, size = b.getInt(p + 4);
            if (size < 8) break;
            if (type == 0x0001) {
                strings = strings(b, p);
            } else if (type == 0x0102 && strings != null) {  // first element: <manifest>
                final Manifest m = new Manifest();
                final int attrStart = p + 16 + (b.getShort(p + 24) & 0xffff), attrSize = b.getShort(p + 26) & 0xffff;
                final int count = b.getShort(p + 28) & 0xffff;
                for (int i = 0; i < count; i++) {
                    final int a = attrStart + i * attrSize;
                    final int name = b.getInt(a + 4), raw = b.getInt(a + 8), dataType = b.get(a + 15) & 0xff, data = b.getInt(a + 16);
                    final String n = name >= 0 && name < strings.length ? strings[name] : "";
                    final String text = raw >= 0 && raw < strings.length ? strings[raw]
                            : dataType == 0x03 && data >= 0 && data < strings.length ? strings[data] : null;
                    if ("package".equals(n)) m.packageName = text;
                    else if ("split".equals(n)) m.split = text;
                    else if ("versionCode".equals(n) && dataType >= 0x10 && dataType <= 0x11) m.versionCode = data;
                }
                if (m.packageName == null) throw new IOException("manifest without package");
                return m;
            }
            p += size;
        }
        throw new IOException("no <manifest> element");
    }

    private static String[] strings(ByteBuffer b, int p) {
        final int count = b.getInt(p + 8), flags = b.getInt(p + 16), start = p + b.getInt(p + 20);
        final boolean utf8 = (flags & 0x100) != 0;
        final String[] out = new String[count];
        final int offsets = p + (b.getShort(p + 2) & 0xffff);
        for (int i = 0; i < count; i++) {
            int s = start + b.getInt(offsets + i * 4);
            if (utf8) {
                s += (b.get(s) & 0x80) != 0 ? 2 : 1;  // length in chars
                int len = b.get(s) & 0xff;
                if ((len & 0x80) != 0) {
                    len = (len & 0x7f) << 8 | (b.get(s + 1) & 0xff);
                    s += 2;
                } else {
                    s += 1;
                }
                final byte[] bytes = new byte[len];
                for (int j = 0; j < len; j++) bytes[j] = b.get(s + j);
                out[i] = new String(bytes, java.nio.charset.Charset.forName("UTF-8"));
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
}
