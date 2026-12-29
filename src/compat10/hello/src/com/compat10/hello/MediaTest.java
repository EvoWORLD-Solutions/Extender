package com.compat10.hello;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.media.AudioAttributes;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.SoundPool;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;
import android.view.ViewGroup;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

// MediaPlayer, MediaMetadataRetriever, MediaRecorder and SoundPool with file made here. result in log "media:"
final class MediaTest {
    private static final int RATE = 44100, W = 320, H = 240, FPS = 30, FRAMES = 60;
    private static final AtomicInteger sFailed = new AtomicInteger();

    private interface Check {
        Object run() throws Throwable;
    }

    // each check on own thread. if stuck, print its stack and go on with others
    private static void check(String name, Check c) {
        final long start = System.nanoTime();
        final Thread t = new Thread(() -> {
            try {
                final Object r = c.run();
                Log.i(App.TAG, "media: OK " + name + ": " + r + " (" + (System.nanoTime() - start) / 1000000 + " ms)");
            } catch (Throwable e) {
                sFailed.incrementAndGet();
                Log.e(App.TAG, "media: FAILED " + name, e);
            }
        }, "media " + name);
        t.start();
        try {
            t.join(name.equals("record") ? 25000 : name.startsWith("codec:") ? 70000 : 9000);  // MediaTek can ask user first
        } catch (InterruptedException ignored) {
        }
        if (t.isAlive()) {
            sFailed.incrementAndGet();
            final Throwable where = new Throwable("stuck");
            where.setStackTrace(t.getStackTrace());
            Log.e(App.TAG, "media: FAILED " + name + " (stuck)", where);
        }
    }

    private static void must(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    static void start(final Activity a, final String files) {
        final TextureView view = new TextureView(a);
        a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        a.addContentView(view, new ViewGroup.LayoutParams(640, 480));
        new Thread(() -> {
            if (files.startsWith("codec:")) check(files, () -> codec(a, view, new File(files.substring(6))));
            else if (files.startsWith("/")) for (String f : files.split(",")) check(f, () -> info(new File(f)) + ", played " + play(new File(f), null));
            else run(a, view);
            Log.i(App.TAG, "media: END, failed: " + sFailed);
        }, "media").start();
    }

    // video by MediaCodec in this process to a surface, at clip speed. same as Instagram player
    private static String codec(Activity a, TextureView view, File f) throws Exception {
        for (int i = 0; i < 50 && !view.isAvailable(); i++) Thread.sleep(100);
        must(view.isAvailable(), "no surface");
        final MediaExtractor e = new MediaExtractor();
        e.setDataSource(f.getPath());
        MediaFormat format = null;
        for (int i = 0; i < e.getTrackCount() && format == null; i++) {
            if (e.getTrackFormat(i).getString(MediaFormat.KEY_MIME).startsWith("video/")) {
                format = e.getTrackFormat(i);
                e.selectTrack(i);
            }
        }
        final android.media.MediaCodec c = android.media.MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
        final String name = c.getName();
        int frames = 0, late = 0, saved = 0;
        long start = 0, worst = 0;
        final long cpu = android.os.Process.getElapsedCpuTime(), wall = System.nanoTime();
        try {
            c.configure(format, new Surface(view.getSurfaceTexture()), null, 0);
            c.start();
            final android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
            for (boolean fed = false, end = false; !end; ) {
                must(System.nanoTime() - wall < 60000000000L, "stuck after " + frames);
                final int in = fed ? -1 : c.dequeueInputBuffer(0);
                if (in >= 0) {
                    final int n = e.readSampleData(c.getInputBuffer(in), 0);
                    fed = n < 0;
                    c.queueInputBuffer(in, 0, Math.max(n, 0), fed ? 0 : e.getSampleTime(), fed ? android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    e.advance();
                }
                final int out = c.dequeueOutputBuffer(info, 5000);
                if (out < 0) continue;
                end = (info.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (start == 0) start = System.nanoTime() - info.presentationTimeUs * 1000;
                final long wait = start + info.presentationTimeUs * 1000 - System.nanoTime();
                if (wait > 0) Thread.sleep(wait / 1000000, (int) (wait % 1000000));
                else if (wait < -50000000) late++;
                worst = Math.max(worst, -wait / 1000000);
                c.releaseOutputBuffer(out, info.size > 0);
                if (info.size > 0 && ++frames == 60) {
                    Thread.sleep(50);
                    final CountDownLatch done = new CountDownLatch(1);
                    a.runOnUiThread(() -> {
                        try (FileOutputStream o = new FileOutputStream(new File(a.getFilesDir(), "codec.png"))) {
                            view.getBitmap().compress(Bitmap.CompressFormat.PNG, 90, o);
                        } catch (Exception x) {
                            Log.w(App.TAG, "media: picture", x);
                        }
                        done.countDown();
                    });
                    done.await(5, TimeUnit.SECONDS);
                    start = 0;  // picture above took time
                }
            }
        } finally {
            c.release();
            e.release();
        }
        final long ms = (System.nanoTime() - wall) / 1000000;
        return name + " " + format.getInteger(MediaFormat.KEY_WIDTH) + "x" + format.getInteger(MediaFormat.KEY_HEIGHT) + ", " + frames
                + " pictures in " + ms + " ms, " + late + " over 50 ms late, worst " + worst + " ms, CPU " + (android.os.Process.getElapsedCpuTime() - cpu) * 100 / ms + "% of a core";
    }

    private static void run(Activity a, TextureView view) {
        final File wav = new File(a.getFilesDir(), "t.wav"), m4a = new File(a.getFilesDir(), "t.m4a"),
                mp4 = new File(a.getFilesDir(), "t.mp4"), rec = new File(a.getFilesDir(), "rec.m4a");
        check("make wav", () -> wav(wav));
        check("make m4a", () -> encode(m4a, false));
        check("make mp4", () -> encode(mp4, true));
        check("extractor", () -> {
            final MediaExtractor e = new MediaExtractor();
            e.setDataSource(mp4.getPath());
            must(e.getTrackCount() == 1, "tracks " + e.getTrackCount());
            final String mime = e.getTrackFormat(0).getString(MediaFormat.KEY_MIME);
            e.release();
            return mime;
        });
        check("info wav", () -> info(wav));
        check("info m4a", () -> info(m4a));
        check("info mp4", () -> info(mp4));
        check("video picture", () -> {
            final MediaMetadataRetriever r = new MediaMetadataRetriever();
            r.setDataSource(mp4.getPath());
            final Bitmap b = r.getFrameAtTime(1000000, MediaMetadataRetriever.OPTION_CLOSEST);
            r.release();
            must(b != null, "no picture");
            return b.getWidth() + "x" + b.getHeight() + " " + colours(b);
        });
        check("video preview", () -> {  // app make preview like this: one buffer, any picture near start
            final int before = pid();
            final MediaMetadataRetriever r = new MediaMetadataRetriever();
            r.setDataSource(mp4.getPath());
            final Bitmap b = r.getFrameAtTime(), small = r.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 120);
            r.release();
            must(b != null && small != null, "no picture");
            must(pid() == before, "KitKat's media server died");
            return b.getWidth() + "x" + b.getHeight() + " " + colours(b) + ", " + small.getWidth() + "x" + small.getHeight();
        });
        check("media session", () -> {
            final android.media.session.MediaSession s = new android.media.session.MediaSession(a, "test");
            final CountDownLatch played = new CountDownLatch(1), changed = new CountDownLatch(1);
            final android.os.Handler main = new android.os.Handler(a.getMainLooper());
            s.setCallback(new android.media.session.MediaSession.Callback() {
                @Override public void onPlay() { played.countDown(); }
            }, main);
            s.setActive(true);
            final android.media.session.MediaController c = new android.media.session.MediaController(a, s.getSessionToken());
            c.registerCallback(new android.media.session.MediaController.Callback() {
                @Override public void onPlaybackStateChanged(android.media.session.PlaybackState st) { changed.countDown(); }
            }, main);
            c.getTransportControls().play();
            must(played.await(2, TimeUnit.SECONDS), "play did not arrive");
            s.setPlaybackState(new android.media.session.PlaybackState.Builder()
                    .setState(android.media.session.PlaybackState.STATE_PLAYING, 0, 1).build());
            must(changed.await(2, TimeUnit.SECONDS), "state did not arrive");
            final String volume = c.getPlaybackInfo().getCurrentVolume() + " of " + c.getPlaybackInfo().getMaxVolume();
            s.release();
            return "volume " + volume;
        });
        check("volume keys", () -> {
            final android.media.AudioManager am = a.getSystemService(android.media.AudioManager.class);
            final int music = android.media.AudioManager.STREAM_MUSIC, before = am.getStreamVolume(music),
                    max = am.getStreamMaxVolume(music);
            final int[] now = new int[2];
            a.setVolumeControlStream(music);
            for (int code : new int[] {android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN}) {
                for (int action = 0; action < 2; action++) {
                    final android.view.KeyEvent e = new android.view.KeyEvent(action, code);
                    a.runOnUiThread(() -> a.getWindow().getDecorView().dispatchKeyEvent(e));
                }
                Thread.sleep(500);
                now[code == android.view.KeyEvent.KEYCODE_VOLUME_UP ? 0 : 1] = am.getStreamVolume(music);
            }
            final String all = before + ", up " + now[0] + ", down " + now[1] + " of " + max;
            must(max > 0 && am.getStreamMaxVolume(music) == max, "maximum changes: " + all);
            must(now[0] == Math.min(max, before + 1) && now[1] == now[0] - 1, all);
            am.setStreamVolume(music, before, 0);
            must(am.getStreamVolume(music) == before, "not set back");
            return all;
        });
        check("repeated calls", () -> {  // each call twice. before, only first one reached KitKat
            final StringBuilder s = new StringBuilder();
            final android.media.AudioManager am = a.getSystemService(android.media.AudioManager.class);
            final android.os.PowerManager power = a.getSystemService(android.os.PowerManager.class);
            final android.os.Vibrator vibrator = a.getSystemService(android.os.Vibrator.class);
            final android.net.ConnectivityManager net = a.getSystemService(android.net.ConnectivityManager.class);
            for (int i = 0; i < 3; i++) {
                must(power.isInteractive(), "screen off, call " + i);
                must(vibrator.hasVibrator(), "no vibrator, call " + i);
                must(net.getActiveNetworkInfo() != null, "no network, call " + i);
                must(am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM) > 0, "alarm volume, call " + i);
                s.append(am.getRingerMode()).append(' ');
            }
            return "ringer mode " + s;
        });
        check("sound devices", () -> {  // no output = player run silent
            final android.media.AudioManager am = a.getSystemService(android.media.AudioManager.class);
            final StringBuilder s = new StringBuilder();
            boolean speaker = false, mic = false;
            for (android.media.AudioDeviceInfo d : am.getDevices(android.media.AudioManager.GET_DEVICES_ALL)) {
                s.append(d.isSink() ? " out" : " in").append(d.getType());
                speaker |= d.isSink() && d.getType() == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
                mic |= d.isSource() && d.getType() == android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC;
            }
            must(speaker && mic, "devices:" + s);
            final int call = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build().getVolumeControlStream();
            must(call == android.media.AudioManager.STREAM_VOICE_CALL, "a call uses stream " + call);
            return s + ", call stream " + call;
        });
        check("hear media", () -> hear(440, () -> play(wav, null)));
        check("opus codec", () -> decode(a));  // same as ExoPlayer. voice message is Opus
        check("hear opus", () -> {
            final File f = opus(a);
            return hear(0, () -> {
                final MediaPlayer p = new MediaPlayer();
                try {
                    p.setDataSource(f.getPath());
                    p.prepare();
                    p.start();
                    Thread.sleep(2200);
                    must(p.getCurrentPosition() > 1200, "position " + p.getCurrentPosition());
                } finally {
                    p.release();
                }
                return null;
            });
        });
        check("hear call", () -> {
            final android.media.AudioManager am = a.getSystemService(android.media.AudioManager.class);
            am.setMode(android.media.AudioManager.MODE_IN_COMMUNICATION);
            am.setSpeakerphoneOn(true);
            try {
                return hear(440, () -> play(wav, null, android.media.AudioManager.STREAM_VOICE_CALL));
            } finally {
                am.setSpeakerphoneOn(false);
                am.setMode(android.media.AudioManager.MODE_NORMAL);
            }
        });
        check("play wav", () -> play(wav, null));
        check("play m4a", () -> play(m4a, null));
        check("play mp4", () -> {
            final AtomicInteger frames = new AtomicInteger();
            final CountDownLatch ready = new CountDownLatch(1);
            a.runOnUiThread(() -> {
                view.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                    @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) { ready.countDown(); }
                    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) { }
                    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
                    @Override public void onSurfaceTextureUpdated(SurfaceTexture s) { frames.incrementAndGet(); }
                });
                if (view.isAvailable()) ready.countDown();
            });
            must(ready.await(5, TimeUnit.SECONDS), "no surface");
            final String r = play(mp4, new Surface(view.getSurfaceTexture()));
            final Bitmap[] b = new Bitmap[1];
            final CountDownLatch done = new CountDownLatch(1);
            a.runOnUiThread(() -> { b[0] = view.getBitmap(); done.countDown(); });
            done.await(5, TimeUnit.SECONDS);
            must(frames.get() > FRAMES / 2, "only " + frames.get() + " pictures");
            return r + ", " + frames.get() + " of " + FRAMES + " pictures, " + colours(b[0]);
        });
        check("SoundPool", () -> {
            final SoundPool p = new SoundPool.Builder().setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).build()).build();
            final CountDownLatch loaded = new CountDownLatch(1);
            final int[] status = {-1};
            p.setOnLoadCompleteListener((pool, id, s) -> { status[0] = s; loaded.countDown(); });
            p.load(m4a.getPath(), 1);
            must(loaded.await(5, TimeUnit.SECONDS), "not loaded");
            p.release();
            must(status[0] == 0, "status " + status[0]);
            return "loaded";
        });
        check("record", () -> {
            final MediaRecorder r = new MediaRecorder();
            r.setAudioSource(MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioSamplingRate(RATE);
            r.setOutputFile(rec.getPath());
            r.prepare();
            r.start();
            Thread.sleep(2000);
            r.stop();
            r.release();
            return rec.length() + " bytes, " + info(rec);
        });
        check("broken file refused", () -> {
            final File bad = new File(a.getFilesDir(), "bad.mp4");
            final FileOutputStream o = new FileOutputStream(bad);
            o.write(new byte[5000]);
            o.close();
            final MediaPlayer p = new MediaPlayer();
            try {
                p.setDataSource(bad.getPath());
                p.prepare();
            } catch (java.io.IOException expected) {
                return expected.getMessage();
            } finally {
                p.release();
            }
            throw new AssertionError("played");
        });
    }

    // KitKat media server, pid from its service manager
    private static int pid() throws Exception {
        for (String d : new File("/proc").list()) {
            if (!Character.isDigit(d.charAt(0))) continue;
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/" + d + "/cmdline"))) {
                final String s = r.readLine();
                if (s != null && s.trim().equals("/system/bin/mediaserver")) return Integer.parseInt(d);
            } catch (java.io.IOException gone) {
            }
        }
        return -1;
    }

    private static String info(File f) {
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        r.setDataSource(f.getPath());
        final String ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION),
                mime = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
        r.release();
        must(ms != null && Integer.parseInt(ms) > 1000, "duration " + ms);
        return mime + " " + ms + " ms";
    }

    private static String play(File f, Surface to) throws Exception {
        return play(f, to, android.media.AudioManager.STREAM_MUSIC);
    }

    private static String play(File f, Surface to, int stream) throws Exception {
        final MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioStreamType(stream);
            final CountDownLatch end = new CountDownLatch(1);
            final int[] error = new int[2];
            p.setOnCompletionListener(x -> end.countDown());
            p.setOnErrorListener((x, what, extra) -> { error[0] = what; error[1] = extra; end.countDown(); return true; });
            p.setDataSource(f.getPath());
            if (to != null) p.setSurface(to);
            p.setVolume(0.2f, 0.2f);
            p.prepare();
            final int ms = p.getDuration();
            final long start = System.nanoTime();
            p.start();
            Thread.sleep(700);
            final int half = p.getCurrentPosition();
            must(end.await(ms + 4000, TimeUnit.MILLISECONDS), "did not end, position " + p.getCurrentPosition());
            must(error[0] == 0, "error " + error[0] + " " + error[1]);
            final long took = (System.nanoTime() - start) / 1000000;
            must(half > 200 && half < 900, "position after 700 ms: " + half);
            must(took > ms - 300 && took < ms + 1500, "took " + took + " of " + ms + " ms");
            return ms + " ms in " + took;
        } finally {
            p.release();
        }
    }

    // left half red, right half blue
    private static String colours(Bitmap b) {
        final int l = b.getPixel(b.getWidth() / 4, b.getHeight() / 2), r = b.getPixel(b.getWidth() * 3 / 4, b.getHeight() / 2);
        final String s = String.format("%06x %06x", l & 0xffffff, r & 0xffffff);
        must(Color.red(l) > 180 && Color.blue(l) < 80 && Color.blue(r) > 180 && Color.red(r) < 80, "colours " + s);
        return s;
    }

    private static File opus(Activity a) throws Exception {
        final File f = new File(a.getFilesDir(), "t.opus");
        try (java.io.InputStream in = a.getResources().openRawResource(a.getResources().getIdentifier("testopus", "raw", a.getPackageName())); FileOutputStream out = new FileOutputStream(f)) {
            final byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        }
        return f;
    }

    private static String decode(Activity a) throws Exception {
        final MediaExtractor e = new MediaExtractor();
        e.setDataSource(opus(a).getPath());
        e.selectTrack(0);
        final MediaFormat format = e.getTrackFormat(0);
        final String name = new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format);
        must(name != null, "no decoder for " + format);
        final MediaCodec c = MediaCodec.createByCodecName(name);
        try {
            c.configure(format, null, null, 0);
            c.start();
            final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            final long limit = System.nanoTime() + 7000000000L;
            long samples = 0;
            double sum = 0;
            for (boolean in = false; samples < 96000 * 5; ) {
                must(System.nanoTime() < limit, "stuck after " + samples);
                final int i = in ? -1 : c.dequeueInputBuffer(5000);
                if (i >= 0) {
                    final int n = e.readSampleData(c.getInputBuffer(i), 0);
                    in = n < 0;
                    c.queueInputBuffer(i, 0, Math.max(0, n), in ? 0 : e.getSampleTime(), in ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    e.advance();
                }
                final int o = c.dequeueOutputBuffer(info, 5000);
                if (o < 0) continue;
                final java.nio.ShortBuffer b = c.getOutputBuffer(o).order(ByteOrder.nativeOrder()).asShortBuffer();
                samples += b.remaining();
                while (b.hasRemaining()) {
                    final int x = b.get();
                    sum += x * x;
                }
                c.releaseOutputBuffer(o, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
            final int level = (int) Math.sqrt(sum / Math.max(1, samples));
            final String s = name + ", " + samples + " samples, level " + level + ", " + c.getOutputFormat();
            must(samples > 48000 && level > 50, s);
            return s;
        } finally {
            c.release();
            e.release();
        }
    }

    // does microphone hear this tone (0: any sound) better while c play it than before?
    private static String hear(int hz, Check c) throws Throwable {
        final int rate = 16000;
        final android.media.AudioRecord r = new android.media.AudioRecord(MediaRecorder.AudioSource.MIC, rate,
                android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, rate * 2);
        must(r.getState() == android.media.AudioRecord.STATE_INITIALIZED, "no microphone");
        r.startRecording();
        final Throwable[] error = new Throwable[1];
        try {
            level(r, rate / 2, hz, rate);  // start of recording is not steady
            final double before = level(r, rate / 2, hz, rate);
            final Thread t = new Thread(() -> {
                try {
                    c.run();
                } catch (Throwable e) {
                    error[0] = e;
                }
            });
            t.start();
            level(r, rate * 7 / 10, hz, rate);
            final double during = level(r, rate, hz, rate);
            t.join(6000);
            if (error[0] != null) throw error[0];
            final String s = String.format("%d Hz: %.1f before, %.1f while playing", hz, before, during);
            must(during > (hz == 0 ? 2 : 5) * before && during > 5, s);
            return s;
        } finally {
            r.stop();
            r.release();
        }
    }

    // strength of one frequency (Goertzel) in next n samples of microphone
    private static double level(android.media.AudioRecord r, int n, int hz, int rate) {
        final short[] d = new short[n];
        for (int got = 0; got < n; ) {
            final int k = r.read(d, got, n - got);
            must(k > 0, "microphone: " + k);
            got += k;
        }
        if (hz == 0) {
            double sum = 0, mean = 0;
            for (short x : d) mean += x;
            mean /= n;
            for (short x : d) sum += (x - mean) * (x - mean);
            return Math.sqrt(sum / n);
        }
        final double w = 2 * Math.cos(2 * Math.PI * hz / rate);
        double a = 0, b = 0;
        for (short x : d) {
            final double y = x + w * a - b;
            b = a;
            a = y;
        }
        return Math.sqrt(Math.max(0, a * a + b * b - w * a * b)) * 2 / n;
    }

    private static short tone(int i) {
        return (short) (Math.sin(i * 2 * Math.PI * 440 / RATE) * 8000);
    }

    private static String wav(File f) throws Exception {
        final int n = RATE * 2;
        final ByteBuffer b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + n * 2).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(n * 2);
        for (int i = 0; i < n; i++) b.putShort(tone(i));
        final FileOutputStream o = new FileOutputStream(f);
        o.write(b.array());
        o.close();
        return f.length() + " bytes";
    }

    // two seconds of AAC or H.264
    private static String encode(File f, boolean video) throws Exception {
        final MediaFormat format = video ? MediaFormat.createVideoFormat("video/avc", W, H) : MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 1);
        format.setInteger(MediaFormat.KEY_BIT_RATE, video ? 1000000 : 96000);
        if (video) {
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        } else {
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        }
        final MediaCodec c = MediaCodec.createEncoderByType(format.getString(MediaFormat.KEY_MIME));
        c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        c.start();
        final MediaMuxer m = new MediaMuxer(f.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int track = -1, frame = 0, sample = 0, samples = 0;
        boolean fed = false;
        final long limit = System.nanoTime() + 7000000000L;
        while (true) {
            must(System.nanoTime() < limit, "encoder stuck after " + samples);
            if (!fed) {
                final int in = c.dequeueInputBuffer(10000);
                if (in >= 0) {
                    if (video) {
                        fed = frame == FRAMES;
                        final ByteBuffer raw = c.getInputBuffer(in);
                        final int size = raw.capacity();
                        if (!fed) fill(c.getInputImage(in));
                        c.queueInputBuffer(in, 0, fed ? 0 : Math.min(size, W * H * 3 / 2), frame * 1000000L / FPS,
                                fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                        frame++;
                    } else {
                        final ByteBuffer b = c.getInputBuffer(in).order(ByteOrder.LITTLE_ENDIAN);
                        final long us = sample * 1000000L / RATE;
                        final int n = Math.min(b.remaining() / 2, RATE * 2 - sample);
                        for (int i = 0; i < n; i++) b.putShort(tone(sample++));
                        fed = sample >= RATE * 2;
                        c.queueInputBuffer(in, 0, n * 2, us, fed ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    }
                }
            }
            final int out = c.dequeueOutputBuffer(info, 10000);
            if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = m.addTrack(c.getOutputFormat());
                m.start();
            } else if (out >= 0) {
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    m.writeSampleData(track, c.getOutputBuffer(out), info);
                    samples++;
                }
                c.releaseOutputBuffer(out, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
        }
        final String name = c.getName();
        c.stop();
        c.release();
        m.stop();
        m.release();
        return samples + " samples, " + f.length() + " bytes, " + name;
    }

    private static void fill(Image image) {
        final int[][] yuv = {{76, 29}, {84, 255}, {255, 107}};  // red, blue
        for (int p = 0; p < 3; p++) {
            final Image.Plane plane = image.getPlanes()[p];
            final ByteBuffer b = plane.getBuffer();
            final int w = p == 0 ? W : W / 2, h = p == 0 ? H : H / 2;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) b.put(y * plane.getRowStride() + x * plane.getPixelStride(), (byte) yuv[p][x < w / 2 ? 0 : 1]);
            }
        }
    }
}
