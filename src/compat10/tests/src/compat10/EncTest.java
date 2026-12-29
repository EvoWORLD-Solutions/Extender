package compat10;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecInfo.CodecCapabilities;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Looper;
import android.view.Surface;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;

// video encoder: EncTest list | EncTest bytes|surface mime width height frames bitrate. write /data/local/tmp/enc.bin
public class EncTest {
    static void say(String s) { System.out.println(s); }

    static String sColor;  // optional 7th argument: number of input colour format

    public static void main(String[] a) throws Exception {
        Looper.prepareMainLooper();
        int rc = 1;
        try {
            if (a.length > 6) sColor = a[6];
            if (a[0].equals("list")) list(); else if (a[0].equals("profiles")) profiles(); else if (a[0].equals("accounts")) accounts(); else if (a[0].equals("gms")) gms(); else run(a[0].equals("surface"), a[1], Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]), Integer.parseInt(a[5]));
            say("ENCTEST_OK"); rc = 0;
        } catch (Throwable t) { t.printStackTrace(System.out); }
        System.out.flush();
        Runtime.getRuntime().halt(rc);
    }

    // provider installer of Google service (Gmail: "Failed to install provider"), called same as Gmail client library, print whole error
    static void gms() throws Exception {
        final android.content.Context sys = android.app.ActivityThread.systemMain().getSystemContext();
        final android.content.Context g = sys.createPackageContext("com.google.android.gms",
                android.content.Context.CONTEXT_INCLUDE_CODE | android.content.Context.CONTEXT_IGNORE_SECURITY);
        say("gms context: " + g.getPackageCodePath() + " libs " + g.getApplicationInfo().nativeLibraryDir);
        for (String n : new String[] {"com.google.android.gms.common.security.ProviderInstallerImpl",
                "com.google.android.gms.providerinstaller.ProviderInstallerImpl"}) {
            try {
                g.getClassLoader().loadClass(n);
                say("class found: " + n);
            } catch (Throwable t) {
                say("class missing: " + n + ": " + t);
            }
        }
        try {
            g.getClassLoader().loadClass("com.google.android.gms.common.security.ProviderInstallerImpl")
                    .getMethod("insertProvider", android.content.Context.class).invoke(null, g);
            say("insertProvider OK, first provider: " + java.security.Security.getProviders()[0].getName());
        } catch (Throwable t) {
            for (Throwable c = t; c != null; c = c.getCause()) {
                say("cause: " + c);
                final StackTraceElement[] s = c.getStackTrace();
                for (int i = 0; i < Math.min(12, s.length); i++) say("    at " + s[i]);
            }
        }
    }

    // accounts through translator (KkAccounts). only count and type, never name
    static void accounts() throws Exception {
        final android.accounts.IAccountManager am = android.accounts.IAccountManager.Stub.asInterface(
                android.os.ServiceManager.getService("account"));
        final java.util.TreeMap<String, Integer> types = new java.util.TreeMap<>();
        for (android.accounts.Account x : am.getAccounts(null, "android")) types.merge(x.type, 1, Integer::sum);
        say("accounts by type: " + types);
        say("google accounts: " + am.getAccountsAsUser("com.google", 0, "android").length);
        int n = 0;
        for (android.accounts.AuthenticatorDescription d : am.getAuthenticatorTypes(0)) n++;
        say("authenticators: " + n);
        final java.util.Map m = am.getAccountsAndVisibilityForPackage("com.compat10.hello", "com.google");
        say("visible to an app: " + m.size());
    }

    // recording profile of both cameras (phone/media_profiles_V1_0.xml). silent, open no camera
    static void profiles() {
        for (int camera = 0; camera < 2; camera++) {
            for (int q = 0; q <= 8; q++) {
                if (!android.media.CamcorderProfile.hasProfile(camera, q)) continue;
                final android.media.CamcorderProfile p = android.media.CamcorderProfile.get(camera, q);
                say("camera " + camera + " quality " + q + ": " + p.videoFrameWidth + "x" + p.videoFrameHeight + " " + p.videoFrameRate
                        + " fps " + p.videoBitRate + " video " + p.videoCodec + " audio " + p.audioCodec + " " + p.audioSampleRate);
            }
        }
    }

    static void list() {
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
            if (!i.isEncoder()) continue;
            for (String t : i.getSupportedTypes()) {
                CodecCapabilities c = i.getCapabilitiesForType(t);
                StringBuilder s = new StringBuilder(i.getName() + " " + t + " hw=" + i.isHardwareAccelerated() + " colors");
                for (int f : c.colorFormats) s.append(" 0x").append(Integer.toHexString(f));
                s.append(" profiles");
                for (MediaCodecInfo.CodecProfileLevel p : c.profileLevels) s.append(" ").append(p.profile).append("/").append(p.level);
                say(s.toString());
            }
        }
    }

    static void run(boolean surface, String mime, int w, int h, int frames, int bitrate) throws Exception {
        MediaFormat f = MediaFormat.createVideoFormat(mime, w, h);
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        String fc = sColor;
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, surface ? CodecCapabilities.COLOR_FormatSurface : fc != null ? Integer.parseInt(fc) : CodecCapabilities.COLOR_FormatYUV420Flexible);
        MediaCodec c = MediaCodec.createEncoderByType(mime);
        say("using " + c.getName());
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        Surface s = surface ? c.createInputSurface() : null;
        c.start();
        say("input " + c.getInputFormat());
        FileOutputStream out = new FileOutputStream("/data/local/tmp/enc.bin");
        MediaMuxer mux = new MediaMuxer("/data/local/tmp/enc.mp4", MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int track = -1;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long start = System.nanoTime(), fill = 0, bytes = 0, idle = start;
        int in = 0, got = 0, keys = 0;
        boolean eos = false;
        Paint p = new Paint();
        while (true) {
            if (System.nanoTime() - idle > 5_000_000_000L) throw new Exception("stuck: " + in + " in, " + got + " out");
            if (surface && in < frames) {
                Canvas cv = s.lockHardwareCanvas();
                cv.drawColor(Color.rgb(0, 0, 160));
                p.setColor(Color.YELLOW); cv.drawRect(in * 8 % w, 100, in * 8 % w + 80, 180, p);
                
                p.setColor(Color.RED); cv.drawRect(w - 40, 0, w, 40, p);
                s.unlockCanvasAndPost(cv);
                in++;
                Thread.sleep(20);
                if (in == frames) c.signalEndOfInputStream();
            } else if (!surface && !eos) {
                int i = c.dequeueInputBuffer(0);
                if (i >= 0) {
                    if (in == frames) { c.queueInputBuffer(i, 0, 0, in * 33333L, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eos = true; }
                    else {
                        long t = System.nanoTime();
                        int size = c.getInputBuffer(i).capacity();
                        Image img = c.getInputImage(i);
                        if (in == 0) {
                            say("buffer " + size + " image " + img);
                            if (img != null) for (Image.Plane q : img.getPlanes()) say("  plane row " + q.getRowStride() + " pixel " + q.getPixelStride() + " size " + q.getBuffer().capacity());
                        }
                        draw(img, w, h, in);
                        fill += System.nanoTime() - t;
                        c.queueInputBuffer(i, 0, size, in * 33333L, 0);
                        in++;
                    }
                }
            }
            int o = c.dequeueOutputBuffer(info, 2000);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { say("output " + c.getOutputFormat()); track = mux.addTrack(c.getOutputFormat()); mux.start(); }
            if (o < 0) continue;
            idle = System.nanoTime();
            ByteBuffer b = c.getOutputBuffer(o);
            byte[] d = new byte[info.size];
            b.position(info.offset); b.get(d);
            out.write(d);
            if (track >= 0 && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) { b.position(info.offset); mux.writeSampleData(track, b, info); }
            bytes += d.length;
            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) got++;
            if ((info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) keys++;
            c.releaseOutputBuffer(o, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
        }
        double sec = (System.nanoTime() - start) / 1e9;
        say(String.format("%d in, %d out, %d key frames, %d bytes, %.2f s, %.1f fps, filling %.1f ms each", in, got, keys, bytes, sec, got / sec, fill / 1e6 / Math.max(1, in)));
        out.close(); mux.stop(); mux.release(); c.stop(); c.release();
        if (s != null) s.release();
    }

    static byte[] row;
    // blue picture, yellow box move 8 pixels a frame, red corner at top right
    static void draw(Image img, int w, int h, int n) {
        Image.Plane[] q = img.getPlanes();
        int x0 = n * 8 % w;
        for (int k = 0; k < 3; k++) {
            int div = k == 0 ? 1 : 2, ps = q[k].getPixelStride(), rs = q[k].getRowStride();
            ByteBuffer b = q[k].getBuffer();
            byte bg = (byte) (k == 0 ? 30 : k == 1 ? 210 : 118), box = (byte) (k == 0 ? 210 : k == 1 ? 16 : 146), red = (byte) (k == 0 ? 81 : k == 1 ? 90 : 240);
            for (int y = 0; y < h / div; y++) {
                boolean inBox = y * div >= 100 && y * div < 180;
                if (n >= 8 && !inBox && q[1].getPixelStride() == 1) continue;  // reused buffer keep its background (not NV12, that is converted in place)
                for (int x = 0; x < w / div; x++) {
                    int X = x * div;
                    b.put(y * rs + x * ps, inBox && X >= x0 && X < x0 + 80 ? box : y * div < 40 && X >= w - 40 ? red : bg);
                }
            }
        }
    }
}
