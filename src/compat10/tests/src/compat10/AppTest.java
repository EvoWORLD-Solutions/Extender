package compat10;

import android.app.ActivityManager;
import android.app.ActivityThread;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.input.InputManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserManager;
import android.view.Choreographer;
import android.view.ContextThemeWrapper;
import android.view.Display;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;

// test KitKat translators without starting an app
//   AppTest calls  : ask KitKat services and print answers, change nothing
//   AppTest window : normal Android 10 window by KitKat window manager for 30 seconds, touch it
public class AppTest {
    private static final long SHOW_MS = 30000;
    private static int sFailed;

    private interface Question {
        Object ask() throws Throwable;
    }

    private static void ask(String name, Question q) {
        try {
            System.out.println(name + ": " + q.ask());
        } catch (Throwable t) {
            sFailed++;
            System.out.println("FAIL " + name);
            t.printStackTrace(System.out);
        }
        System.out.flush();
    }

    private static void finish() {
        System.out.println(sFailed == 0 ? "APPTEST_OK" : "APPTEST_FAILED: " + sFailed);
        System.out.flush();
        Runtime.getRuntime().halt(sFailed == 0 ? 0 : 1);
    }

    public static void main(String[] args) {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            System.out.println("FAIL: uncaught in " + t.getName());
            e.printStackTrace(System.out);
            sFailed++;
            finish();
        });
        Looper.prepareMainLooper();
        // package "android" is system user. KitKat check that both fit
        Process.setGid(Process.SYSTEM_UID);
        Process.setUid(Process.SYSTEM_UID);
        System.out.println("uid " + Process.myUid());
        final Context context = ActivityThread.systemMain().getSystemContext();
        if (args.length > 0 && args[0].equals("window")) {
            window(context);
            Looper.loop();
        } else {
            calls(context);
            finish();
        }
    }

    private static void calls(Context c) {
        final ActivityManager am = c.getSystemService(ActivityManager.class);
        ask("configuration", () -> ActivityManager.getService().getConfiguration());
        ask("memory", () -> {
            final ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(m);
            return (m.availMem >> 20) + " of " + (m.totalMem >> 20) + " MB free, low below " + (m.threshold >> 20);
        });
        ask("running apps", () -> {
            final List<ActivityManager.RunningAppProcessInfo> list = am.getRunningAppProcesses();
            final StringBuilder s = new StringBuilder().append(list.size());
            for (ActivityManager.RunningAppProcessInfo i : list) {
                s.append(' ').append(i.processName).append('=').append(i.pid).append('/').append(i.importance);
            }
            return s;
        });
        ask("top task", () -> {
            final ActivityManager.RunningTaskInfo t = am.getRunningTasks(1).get(0);
            return t.id + " " + t.topActivity + " activities " + t.numActivities;
        });
        ask("recent tasks", () -> am.getRecentTasks(5, 0).size());
        ask("permission", () -> ActivityManager.getService().checkPermission("android.permission.INTERNET", 1, 1000));

        final PackageManager pm = c.getPackageManager();
        ask("packages", () -> pm.getInstalledPackages(0).size() + " installed, " + pm.getInstalledApplications(0).size()
                + " applications");
        for (String name : new String[] {"com.android.settings", "com.android.providers.settings"}) {
            ask(name, () -> {
                final PackageInfo p = pm.getPackageInfo(name, PackageManager.GET_ACTIVITIES | PackageManager.GET_PROVIDERS
                        | PackageManager.GET_SERVICES | PackageManager.GET_RECEIVERS | PackageManager.GET_PERMISSIONS
                        | PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_META_DATA
                        | PackageManager.GET_SHARED_LIBRARY_FILES);
                final ApplicationInfo a = p.applicationInfo;
                return "version " + p.versionName + " (" + p.getLongVersionCode() + "), uid " + a.uid + ", target "
                        + a.targetSdkVersion + ", min " + a.minSdkVersion + ", " + a.sourceDir + ", data " + a.dataDir
                        + ", libs " + a.nativeLibraryDir + ", shared " + Arrays.toString(a.sharedLibraryFiles)
                        + ", activities " + count(p.activities) + ", services " + count(p.services) + ", receivers "
                        + count(p.receivers) + ", providers " + count(p.providers) + ", permissions "
                        + count(p.requestedPermissions) + ", signers " + count(p.signingInfo.getApkContentsSigners())
                        + ", first activity " + (p.activities != null ? p.activities[0] + " theme 0x"
                        + Integer.toHexString(p.activities[0].theme) + " launch " + p.activities[0].launchMode
                        + " changes 0x" + Integer.toHexString(p.activities[0].configChanges) : "none");
            });
        }
        ask("home", () -> {
            final ResolveInfo r = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0);
            return r.activityInfo.packageName + "/" + r.activityInfo.name;
        });
        ask("launcher entries", () -> {
            final List<ResolveInfo> l = pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
            return l.size() + ", first " + l.get(0);
        });
        ask("settings provider", () -> {
            final ProviderInfo p = pm.resolveContentProvider("settings", 0);
            return p.packageName + " " + p.name + " process " + p.processName + " exported " + p.exported;
        });
        ask("settings activity", () -> pm.getActivityInfo(
                new ComponentName("com.android.settings", "com.android.settings.Settings"), 0).taskAffinity);
        ask("features", () -> pm.getSystemAvailableFeatures().length + ", camera "
                + pm.hasSystemFeature(PackageManager.FEATURE_CAMERA) + ", nfc "
                + pm.hasSystemFeature(PackageManager.FEATURE_NFC) + ", libraries "
                + Arrays.toString(pm.getSystemSharedLibraryNames()));
        ask("uid 1000", () -> pm.getNameForUid(1000) + " " + pm.getPackagesForUid(1000).length);

        ask("display", () -> {
            final Display d = c.getSystemService(WindowManager.class).getDefaultDisplay();
            final Point p = new Point();
            d.getRealSize(p);
            return p + ", " + d.getRefreshRate() + " Hz, rotation " + d.getRotation() + ", " + d;
        });
        ask("input", () -> {
            final InputManager im = InputManager.getInstance();
            final StringBuilder s = new StringBuilder();
            for (int id : im.getInputDeviceIds()) {
                final InputDevice d = im.getInputDevice(id);
                s.append(id).append('=').append(d.getName()).append(" sources 0x")
                        .append(Integer.toHexString(d.getSources())).append(" ranges ")
                        .append(d.getMotionRanges().size()).append(" keymap ")
                        .append(d.getKeyCharacterMap().getKeyboardType()).append("; ");
            }
            return s;
        });
        ask("screen on", () -> c.getSystemService(PowerManager.class).isInteractive());
        ask("volume", () -> {
            final AudioManager a = c.getSystemService(AudioManager.class);
            return a.getStreamVolume(AudioManager.STREAM_MUSIC) + " of " + a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    + ", ringer " + a.getRingerMode();
        });
        ask("user", () -> {
            final UserManager u = c.getSystemService(UserManager.class);
            return "unlocked " + u.isUserUnlocked() + ", restrictions " + u.getUserRestrictions();
        });
        ask("clipboard", () -> {
            final ClipData clip = c.getSystemService(ClipboardManager.class).getPrimaryClip();
            return clip == null ? "empty" : clip.getItemCount() + " item, " + clip.getDescription().getMimeTypeCount()
                    + " type (contents not printed)";
        });
        ask("keyguard", () -> android.view.WindowManagerGlobal.getWindowManagerService().isKeyguardLocked()
                + ", animator scale " + android.view.WindowManagerGlobal.getWindowManagerService()
                .getCurrentAnimatorScale());
    }

    private static int count(Object[] a) {
        return a != null ? a.length : 0;
    }

    private static void window(Context system) {
        final long start = SystemClock.elapsedRealtime();
        final Context c = new ContextThemeWrapper(system, android.R.style.Theme_Material_Light);
        final WindowManager wm = c.getSystemService(WindowManager.class);
        final LinearLayout root = new LinearLayout(c) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() != MotionEvent.ACTION_MOVE) {
                    System.out.printf("touch: action %d, %d finger(s), x %.0f y %.0f, screen x %.0f y %.0f, pressure %.2f, "
                            + "delivered after %d ms%n", e.getActionMasked(), e.getPointerCount(), e.getX(), e.getY(),
                            e.getRawX(), e.getRawY(), e.getPressure(), SystemClock.uptimeMillis() - e.getEventTime());
                    System.out.flush();
                }
                return super.dispatchTouchEvent(e);
            }

            @Override public void onWindowFocusChanged(boolean focus) {
                System.out.println("window focus " + focus);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        root.setBackgroundColor(Color.WHITE);
        final TextView title = new TextView(c);
        title.setText("Android 10: touch me");
        title.setTextSize(26);
        title.setTextColor(Color.BLACK);
        title.setGravity(Gravity.CENTER);
        final Button count = new Button(c);
        count.setText("Count: 0");
        final int[] clicks = {0};
        count.setOnClickListener(v -> count.setText("Count: " + ++clicks[0]));
        final Button popup = new Button(c);
        popup.setText("Open a pop-up");
        popup.setOnClickListener(v -> {
            final TextView t = new TextView(c);
            t.setText("A second window. Tap outside to close it.");
            t.setPadding(40, 40, 40, 40);
            t.setTextColor(Color.WHITE);
            t.setBackgroundColor(0xff3366cc);
            final PopupWindow p = new PopupWindow(t, 700, 200, true);
            p.setOutsideTouchable(true);
            p.setOnDismissListener(() -> System.out.println("pop-up closed"));
            p.showAsDropDown(popup);
            System.out.println("pop-up opened");
        });
        // click sound read setting from KitKat settings provider, it refuse process that KitKat did not start
        count.setSoundEffectsEnabled(false);
        popup.setSoundEffectsEnabled(false);
        final SeekBar bar = new SeekBar(c);
        final ScrollView scroll = new ScrollView(c);
        final TextView lines = new TextView(c);
        final StringBuilder s = new StringBuilder();
        for (int i = 1; i <= 200; i++) s.append("Line ").append(i).append(": scroll this list\n");
        lines.setText(s);
        lines.setTextSize(18);
        scroll.addView(lines);
        final int match = LinearLayout.LayoutParams.MATCH_PARENT;
        final int wrap = LinearLayout.LayoutParams.WRAP_CONTENT;
        root.addView(title, match, wrap);
        root.addView(count, match, wrap);
        root.addView(popup, match, wrap);
        root.addView(bar, match, wrap);
        root.addView(scroll, new LinearLayout.LayoutParams(match, 0, 1));

        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(900, 1300,
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT, WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.RGBA_8888);
        lp.setTitle("compat10 window");
        wm.addView(root, lp);
        System.out.println("window added");
        root.getViewTreeObserver().addOnDrawListener(new android.view.ViewTreeObserver.OnDrawListener() {
            private boolean mSeen;
            @Override public void onDraw() {
                if (mSeen) return;
                mSeen = true;
                final int[] at = new int[2];
                root.getLocationOnScreen(at);
                System.out.println("first draw after " + (SystemClock.elapsedRealtime() - start) + " ms, "
                        + root.getWidth() + "x" + root.getHeight() + " at " + at[0] + "," + at[1] + ", hardware "
                        + root.isHardwareAccelerated());
            }
        });

        final long[] f = {0, 0, 0};  // last frame, frames, late frames
        final Choreographer choreographer = Choreographer.getInstance();
        choreographer.postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long time) {
                if (f[0] != 0 && time - f[0] > 25000000L) f[2]++;
                f[0] = time;
                f[1]++;
                title.setTranslationX(60 * (float) Math.sin(f[1] * 0.05));
                choreographer.postFrameCallback(this);
            }
        });
        new Handler().postDelayed(() -> {
            System.out.printf("%d frames in %d ms, %d late, clicks %d, scrolled to %d, slider %d%n", f[1], SHOW_MS, f[2],
                    clicks[0], scroll.getScrollY(), bar.getProgress());
            wm.removeViewImmediate(root);
            System.out.println("window removed");
            finish();
        }, SHOW_MS);
    }
}
