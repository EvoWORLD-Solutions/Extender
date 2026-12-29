package compat10;

import android.app.ActivityThread;
import android.content.Context;
import android.graphics.Color;
import android.graphics.HardwareRenderer;
import android.graphics.PixelFormat;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.hardware.display.DisplayManagerGlobal;
import android.hardware.display.IDisplayManager;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.DisplayInfo;
import android.view.Gravity;
import android.view.IWindowManager;
import android.view.NativeVectorDrawableAnimator;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceSession;
import android.view.View;
import android.view.WindowManagerGlobal;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Arrays;

// draw real Android 10 widgets with real renderer (hwui, Skia, GLES) in KitKat window. no app,
// no activity, no window manager
//   DrawTest info   : load framework, print what it find
//   DrawTest layout : create and measure widgets, draw nothing
//   DrawTest show   : show them for about 6 seconds
public class DrawTest {
    private static final int FRAMES = 360;

    private static void step(String s) {
        System.out.println("step: " + s);
    }

    private static void fail(String what, Throwable t) {
        System.out.println("FAIL: " + what);
        if (t != null) t.printStackTrace(System.out);
        System.out.println("DRAWTEST_FAILED");
        System.out.flush();
        Runtime.getRuntime().halt(1);
    }

    public static void main(String[] args) {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> fail("uncaught in " + t.getName(), e));
        try {
            run(args.length > 0 ? args[0] : "info");
        } catch (Throwable t) {
            fail("exception", t);
        }
    }

    private static void run(String mode) throws Exception {
        step("framework");
        System.out.println("SDK " + Build.VERSION.SDK_INT + ", Android " + Build.VERSION.RELEASE + ", patch "
                + Build.VERSION.SECURITY_PATCH + ", " + Build.MANUFACTURER + " " + Build.MODEL + ", ABIs "
                + Arrays.toString(Build.SUPPORTED_ABIS));
        final Runtime rt = Runtime.getRuntime();
        System.out.println("heap limit " + (rt.maxMemory() >> 20) + " MB, " + rt.availableProcessors() + " cores online");
        if (Build.VERSION.SDK_INT != 29) fail("SDK version", null);

        step("main looper and system context");
        Looper.prepareMainLooper();
        fakeWindowManager();
        fakeDisplayManager();
        long t = SystemClock.elapsedRealtimeNanos();
        final Context system = ActivityThread.systemMain().getSystemContext();
        final DisplayMetrics dm = system.getResources().getDisplayMetrics();
        System.out.printf("context ready in %.0f ms, density %.2f%n", (SystemClock.elapsedRealtimeNanos() - t) / 1e6,
                dm.density);
        if (mode.equals("info")) {
            done();
            return;
        }

        final int w = 900, h = 1100;
        step("widgets");
        t = SystemClock.elapsedRealtimeNanos();
        final Context c = new ContextThemeWrapper(system, android.R.style.Theme_Material_Light);
        final LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        root.setBackgroundColor(Color.WHITE);
        final TextView title = text(c, "Android " + Build.VERSION.RELEASE + " on KitKat", 64);
        final TextView letters = text(c, "ăâîșț ĂÂÎȘȚ áéíóú ñ ß Ж 漢字 \uD83D\uDE00\uD83D\uDC4D", 48);
        final TextView counter = text(c, "", 48);
        final Button button = new Button(c);
        button.setText("Button");
        final CheckBox box = new CheckBox(c);
        box.setText("Checkbox");
        box.setChecked(true);
        final ProgressBar bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(FRAMES);
        for (View v : new View[] {title, letters, counter, button, box, bar}) {
            final LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            p.bottomMargin = 40;
            root.addView(v, p);
        }
        layout(root, w, h);
        System.out.printf("widgets ready in %.0f ms%n", (SystemClock.elapsedRealtimeNanos() - t) / 1e6);
        for (View v : new View[] {title, letters, button, box, bar}) {
            System.out.println(v.getClass().getSimpleName() + " " + v.getWidth() + "x" + v.getHeight() + " at " + v.getTop());
            if (v.getWidth() <= 0 || v.getHeight() <= 0) fail("widget has no size", null);
        }
        if (mode.equals("layout")) {
            done();
            return;
        }

        step("KitKat window");
        final SurfaceSession session = new SurfaceSession();
        final SurfaceControl control = new SurfaceControl.Builder(session).setName("compat10 draw")
                .setBufferSize(w, h).setFormat(PixelFormat.RGBA_8888).build();
        final Surface surface = new Surface();
        surface.copyFrom(control);
        if (!surface.isValid()) fail("surface", null);

        step("renderer");
        final HardwareRenderer renderer = new HardwareRenderer();
        // ripple and animated icon run on render thread. in app, view root pass them to renderer
        final RenderNode node = RenderNode.create("root", new RenderNode.AnimationHost() {
            @Override
            public void registerAnimatingRenderNode(RenderNode animator) {
                renderer.registerAnimatingRenderNode(animator);
            }

            @Override
            public void registerVectorDrawableAnimator(NativeVectorDrawableAnimator animator) {
                renderer.registerVectorDrawableAnimator(animator);
            }

            @Override
            public boolean isAttached() {
                return true;
            }
        });
        node.setPosition(0, 0, w, h);
        renderer.setName("compat10");
        renderer.setLightSourceGeometry(w / 2f, 0, 1600, 2000);
        renderer.setLightSourceAlpha(0.04f, 0.2f);
        renderer.setOpaque(true);
        renderer.setContentRoot(node);
        renderer.setSurface(surface);
        t = SystemClock.elapsedRealtimeNanos();
        record(node, root, w, h);
        System.out.printf("first frame: result %d in %.0f ms%n",
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw(),
                (SystemClock.elapsedRealtimeNanos() - t) / 1e6);
        new SurfaceControl.Transaction().setLayer(control, 2000000).setPosition(control, 90, 300).show(control).apply();

        step("animate");
        final Choreographer choreographer = Choreographer.getInstance();
        final long[] s = {0, 0, 0, 0, 0};  // first frame time, last frame time, frames, late frames, time in UI code
        choreographer.postFrameCallback(new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long time) {
                final long begin = System.nanoTime();
                final int i = (int) s[2];
                if (i == 0) s[0] = time;
                else if (time - s[1] > 25000000L) s[3]++;
                s[1] = time;
                s[2]++;
                counter.setText("Frame " + i);
                title.setTranslationX(60 * (float) Math.sin(i * 0.05));
                button.setPressed(i / 60 % 2 == 1);
                box.setChecked(i / 60 % 2 == 0);
                bar.setProgress(i);
                layout(root, w, h);
                record(node, root, w, h);
                renderer.createRenderRequest().setVsyncTime(time).syncAndDraw();
                s[4] += System.nanoTime() - begin;
                if (s[2] < FRAMES) choreographer.postFrameCallback(this);
                else finish(s, renderer, surface, control, session);  // main looper can not quit
            }
        });
        Looper.loop();
    }

    private static void finish(long[] s, HardwareRenderer renderer, Surface surface, SurfaceControl control,
            SurfaceSession session) {
        final double ms = (s[1] - s[0]) / 1e6;
        System.out.printf("%d frames in %.0f ms = %.1f fps, %d late, %.2f ms of UI thread time per frame%n", s[2], ms,
                (s[2] - 1) * 1000 / ms, s[3], s[4] / 1e6 / s[2]);
        step("clean up");
        renderer.destroy();
        surface.release();
        new SurfaceControl.Transaction().remove(control).apply();
        session.kill();
        done();
    }

    private static TextView text(Context c, String s, float px) {
        final TextView v = new TextView(c);
        v.setText(s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        v.setTextColor(Color.BLACK);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        return v;
    }

    private static void layout(View root, int w, int h) {
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
    }

    private static void record(RenderNode node, View root, int w, int h) {
        final RecordingCanvas canvas = node.beginRecording(w, h);
        try {
            root.draw(canvas);
        } finally {
            node.endRecording();
        }
    }

    // same for display manager, but with real values. SurfaceFlinger know them
    private static void fakeDisplayManager() throws Exception {
        final SurfaceControl.PhysicalDisplayInfo real =
                SurfaceControl.getDisplayConfigs(SurfaceControl.getInternalDisplayToken())[0];
        System.out.printf("display %dx%d, %.2f Hz%n", real.width, real.height, real.refreshRate);
        final DisplayInfo info = new DisplayInfo();
        info.name = "Built-in screen";
        info.uniqueId = "compat10:0";
        info.type = Display.TYPE_BUILT_IN;
        info.state = Display.STATE_ON;
        info.appWidth = info.logicalWidth = info.smallestNominalAppWidth = real.width;
        info.appHeight = info.logicalHeight = info.largestNominalAppHeight = real.height;
        info.smallestNominalAppHeight = real.width;
        info.largestNominalAppWidth = real.height;
        info.supportedModes = new Display.Mode[] {new Display.Mode(1, real.width, real.height, real.refreshRate)};
        info.modeId = info.defaultModeId = 1;
        info.logicalDensityDpi = DisplayMetrics.DENSITY_DEVICE_STABLE;
        info.physicalXDpi = real.xDpi;
        info.physicalYDpi = real.yDpi;
        final IDisplayManager dm = (IDisplayManager) Proxy.newProxyInstance(DrawTest.class.getClassLoader(),
                new Class<?>[] {IDisplayManager.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getDisplayInfo")) return (int) args[0] == 0 ? new DisplayInfo(info) : null;
                    if (method.getName().equals("getDisplayIds")) return new int[] {0};
                    return zero(method.getReturnType());
                });
        final Constructor<DisplayManagerGlobal> c = DisplayManagerGlobal.class.getDeclaredConstructor(IDisplayManager.class);
        c.setAccessible(true);
        final Field f = DisplayManagerGlobal.class.getDeclaredField("sInstance");
        f.setAccessible(true);
        f.set(null, c.newInstance(dm));
    }

    private static Object zero(Class<?> r) {
        if (r == boolean.class) return false;
        if (r == int.class) return 0;
        if (r == long.class) return 0L;
        if (r == float.class) return 1f;
        return null;
    }

    // views ask window manager for navigation bar and animation scale. no translator here yet
    private static void fakeWindowManager() throws Exception {
        final Object wm = Proxy.newProxyInstance(DrawTest.class.getClassLoader(), new Class<?>[] {IWindowManager.class},
                (proxy, method, args) -> zero(method.getReturnType()));
        final Field f = WindowManagerGlobal.class.getDeclaredField("sWindowManagerService");
        f.setAccessible(true);
        f.set(null, wm);
    }

    private static void done() {
        System.out.println("DRAWTEST_OK");
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }
}
