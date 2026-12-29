package com.compat10.hello;

import android.content.Context;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

// am start -n com.compat10.hello/.MainActivity -e leaks 1
//
// list every sign that this is not stock unrooted Android 10: su/root, Xposed, raw /dev/__properties__,
// build identity, mounts, visible processes, SELinux, environment. read only, never write, never run su
// it run as normal app (clean mode is default), so it see same as real app. /proc and /data/data hiding is done at fork, root shell does not have it
// each line in logcat (tag compat10hello): "leak: <VERDICT>  <area>  <detail>"
//   CLEAN = like stock Android 10, LEAK = show KitKat/root/Xposed/compat10, INFO = neutral, or can not hide
final class LeakTest {
    private static final String T = "compat10hello";
    private static int sLeaks;

    static void start(final Context ctx) {
        new Thread(new Runnable() { public void run() { try { LeakTest.run(ctx); } catch (Throwable t) { Log.e(T, "leak: fatal", t); } } }).start();
    }

    private static void v(String area, String detail, String verdict) {
        if ("LEAK".equals(verdict)) sLeaks++;
        Log.i(T, "leak: " + verdict + "  " + area + "  " + detail);
    }

    private static boolean exists(String p) { try { return new File(p).exists(); } catch (Throwable t) { return false; } }

    private static String prop(String k) {
        try {
            Method m = Class.forName("android.os.SystemProperties").getMethod("get", String.class);
            return (String) m.invoke(null, k);
        } catch (Throwable t) { return "?"; }
    }

    private static boolean cls(String name) {
        try { Class.forName(name, false, LeakTest.class.getClassLoader()); return true; }
        catch (Throwable t) { return false; }
    }

    private static boolean pkg(Context ctx, String name) {
        try { ctx.getPackageManager().getPackageInfo(name, 0); return true; }
        catch (Throwable t) { return false; }
    }

    private static String firstLine(String p) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(p))) {
            String l = r.readLine(); return l == null ? "" : l.trim();
        } catch (Throwable t) { return "?(" + t.getClass().getSimpleName() + ")"; }
    }

    private static String readlink(String p) {
        try { return new File(p).getCanonicalPath(); } catch (Throwable t) { return "?(" + t + ")"; }
    }

    private static byte[] readAll(File f, int cap) {
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[cap];
            int off = 0, r;
            while (off < cap && (r = in.read(buf, off, Math.min(65536, cap - off))) > 0) off += r;
            byte[] out = new byte[off];
            System.arraycopy(buf, 0, out, 0, off);
            return out;
        } catch (Throwable t) { return null; }
    }

    private static String readProc(File f) {
        byte[] b = readAll(f, 8192);
        if (b == null) return null;
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(x == 0 ? ' ' : (char) (x & 0xff));
        return s.toString().trim();
    }

    private static void run(Context ctx) {
        Log.i(T, "leak: ================= LEAK ENUMERATION (uid " + Process.myUid() + ", pid " + Process.myPid() + ") =================");

        // A. build identity by normal API (compat10 override it already)
        v("build", "Build SDK=" + Build.VERSION.SDK_INT + " RELEASE=" + Build.VERSION.RELEASE
                + " ID=" + Build.ID + " TAGS=" + Build.TAGS + " TYPE=" + Build.TYPE,
                (Build.VERSION.SDK_INT == 29 && !String.valueOf(Build.TAGS).contains("test-keys")) ? "CLEAN" : "LEAK");
        v("build", "Build.FINGERPRINT=" + Build.FINGERPRINT,
                String.valueOf(Build.FINGERPRINT).contains(":10/") ? "CLEAN" : "LEAK");
        for (String k : new String[]{"ro.build.version.sdk", "ro.build.version.release", "ro.build.fingerprint",
                "ro.build.tags", "ro.build.type", "ro.debuggable", "ro.secure", "ro.adb.secure",
                "ro.boot.verifiedbootstate", "ro.boot.flash.locked"}) {
            String val = prop(k);
            String verdict = "INFO";
            if (k.equals("ro.debuggable")) verdict = "1".equals(val) ? "LEAK" : "CLEAN";
            else if (k.equals("ro.secure")) verdict = "0".equals(val) ? "LEAK" : "CLEAN";
            else if (k.equals("ro.build.tags")) verdict = String.valueOf(val).contains("test-keys") ? "LEAK" : "CLEAN";
            v("prop(api)", k + "=" + val, verdict);
        }

        // B. raw property area: what native reader of /dev/__properties__ see
        rawProps();

        // C. Xposed
        for (String c : new String[]{"de.robv.android.xposed.XposedBridge", "de.robv.android.xposed.XposedHelpers",
                "de.robv.android.xposed.IXposedHookLoadPackage", "de.robv.android.xposed.XC_MethodHook",
                "org.lsposed.lspd.core.Main"}) {
            v("xposed-class", c, cls(c) ? "LEAK (loaded in this process)" : "CLEAN (absent)");
        }
        {
            StackTraceElement[] st = Thread.currentThread().getStackTrace();
            boolean hit = false;
            StringBuilder names = new StringBuilder();
            for (StackTraceElement e : st) {
                String cn = e.getClassName();
                if (cn.contains("de.robv.android.xposed") || cn.toLowerCase().contains("lsposed")) { hit = true; names.append(cn).append(' '); }
            }
            v("xposed-stack", hit ? "injected frames: " + names : st.length + " frames, none from Xposed", hit ? "LEAK" : "CLEAN");
        }
        for (String f : new String[]{"/system/framework/XposedBridge.jar", "/system/lib/libxposed_art.so",
                "/system/lib/libxposed_dalvik.so", "/system/bin/app_process.orig", "/system/xposed.prop",
                "/data/data/de.robv.android.xposed.installer"}) {
            boolean e = exists(f);
            v("xposed-file", f + (e ? " EXISTS" : " absent"), e ? "LEAK" : "CLEAN");
        }
        for (String p : new String[]{"de.robv.android.xposed.installer", "org.lsposed.manager",
                "com.ceco.kitkat.gravitybox", "com.compat10.router", "com.compat10.config"}) {
            boolean e = pkg(ctx, p);
            v("xposed-pkg", p + (e ? " VISIBLE" : " hidden"), e ? "LEAK" : "CLEAN");
        }

        // D. su / root binaries, files, apps
        List<String> suDirs = new ArrayList<>();
        String path = System.getenv("PATH");
        if (path != null) for (String d : path.split(":")) if (!d.isEmpty() && !suDirs.contains(d)) suDirs.add(d);
        for (String d : new String[]{"/system/bin", "/system/xbin", "/sbin", "/su/bin", "/vendor/bin",
                "/system/sbin", "/data/local/xbin", "/data/local/bin", "/magisk/.core/bin", "/data/adb/magisk"})
            if (!suDirs.contains(d)) suDirs.add(d);
        boolean suFound = false;
        for (String d : suDirs) if (exists(d + "/su")) { v("su-bin", d + "/su EXISTS", "LEAK"); suFound = true; }
        if (!suFound) v("su-bin", "no su on PATH or " + suDirs.size() + " common dirs", "CLEAN");
        for (String f : new String[]{"/system/app/Superuser.apk", "/system/xbin/daemonsu", "/system/xbin/busybox",
                "/system/etc/init.d", "/sbin/.magisk", "/sbin/magisk", "/data/adb/magisk", "/dev/su",
                "/cache/su", "/dev/.magisk", "/system/bin/.ext/.su"}) {
            boolean e = exists(f);
            v("root-file", f + (e ? " EXISTS" : " absent"), e ? "LEAK" : "CLEAN");
        }
        for (String p : new String[]{"eu.chainfire.supersu", "com.topjohnwu.magisk", "com.koushikdutta.superuser",
                "com.noshufou.android.su", "com.kingroot.kinguser", "com.ramdroid.appquarantine"}) {
            boolean e = pkg(ctx, p);
            v("root-pkg", p + (e ? " VISIBLE" : " hidden"), e ? "LEAK" : "CLEAN");
        }

        // E. mount
        mounts();

        // F. process that normal app should not see (no hidepid)
        processes();

        // G. SELinux
        v("selinux", "/proc/self/attr/current=" + firstLine("/proc/self/attr/current"), "INFO");
        v("selinux", "/sys/fs/selinux/enforce=" + firstLine("/sys/fs/selinux/enforce"), "INFO");
        v("selinux", "/sys/fs/selinux/policyvers=" + firstLine("/sys/fs/selinux/policyvers") + " (stock A10 is 30-33)", "INFO");

        // H. environment and self
        for (String e : new String[]{"BOOTCLASSPATH", "CLASSPATH", "PATH", "LD_LIBRARY_PATH", "TMPDIR", "ANDROID_DATA", "ANDROID_ROOT"}) {
            String val = System.getenv(e);
            String verdict = "INFO";
            if (val != null && val.contains("compat10")) verdict = "LEAK";
            else if (e.equals("TMPDIR") && val != null) verdict = "LEAK";
            v("env", e + "=" + val, verdict);
        }
        v("self", "/proc/self/exe -> " + readlink("/proc/self/exe"), "INFO");
        v("kernel", "/proc/version: " + firstLine("/proc/version"), "INFO");

        Log.i(T, "leak: ================= END: " + sLeaks + " LEAK line(s) =================");
    }

    private static void rawProps() {
        File pf = new File("/dev/__properties__");
        try {
            if (!pf.exists()) { v("raw-prop", "/dev/__properties__ absent", "INFO"); return; }
            List<File> files = new ArrayList<>();
            if (pf.isDirectory()) { File[] ch = pf.listFiles(); if (ch != null) for (File c : ch) files.add(c); }
            else files.add(pf);
            String[] sigs = {"4.4.2", "KOT49H", "KTU84", "test-keys", "L901:4.4.2"};
            boolean anyHit = false;
            for (File f : files) {
                byte[] b = readAll(f, 256 * 1024);
                if (b == null) continue;
                String s = new String(b, java.nio.charset.StandardCharsets.ISO_8859_1);
                StringBuilder hit = new StringBuilder();
                for (String sig : sigs) if (s.contains(sig)) hit.append(sig).append(' ');
                if (hit.length() > 0) {
                    anyHit = true;
                    v("raw-prop", "raw " + f.getName() + " still contains KitKat strings [ " + hit + "] while the API reports release="
                            + Build.VERSION.RELEASE, "LEAK");
                }
            }
            if (!anyHit) v("raw-prop", "scanned " + files.size() + " area file(s); no KitKat identity strings found", "CLEAN");
            v("raw-prop", "NOTE: if the raw area is KitKat's, a direct reader also sees its ro.debuggable=1 / ro.secure=0", "INFO");
        } catch (Throwable t) {
            v("raw-prop", "cannot read /dev/__properties__ (" + t + ") -> a direct reader is blocked", "CLEAN");
        }
    }

    private static void mounts() {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/self/mounts"))) {
            int total = 0;
            boolean sysRw = false;
            StringBuilder sus = new StringBuilder();
            for (String l; (l = r.readLine()) != null; ) {
                total++;
                if (l.matches("(?i).*(supersu|superuser|magisk|xposed|compat10|/su[ /]).*")) sus.append("\n     ").append(l);
                if (l.matches(".* /system [^ ]+ [^ ]*\\brw\\b.*")) sysRw = true;
            }
            if (sus.length() > 0) v("mounts", "lines naming su/xposed/magisk/compat10:" + sus, "LEAK");
            else v("mounts", total + " mount entries, none naming su/xposed/magisk/compat10", "CLEAN");
            v("mounts", "/system mounted rw: " + sysRw, sysRw ? "LEAK" : "CLEAN");
            v("mounts", total + " total mount entries", total > 200 ? "LEAK (an unusually large bind count is itself a tell)" : "INFO");
        } catch (Throwable t) { v("mounts", "cannot read /proc/self/mounts (" + t + ")", "INFO"); }
    }

    private static void processes() {
        File[] pids = new File("/proc").listFiles();
        if (pids == null) { v("proc", "cannot list /proc", "INFO"); return; }
        int total = 0;
        StringBuilder root = new StringBuilder();
        StringBuilder infra = new StringBuilder();
        for (File d : pids) {
            String n = d.getName();
            if (!n.matches("[0-9]+")) continue;
            total++;
            String cmd = readProc(new File(d, "cmdline"));
            if (cmd == null || cmd.isEmpty()) continue;
            String low = cmd.toLowerCase();
            if (low.contains("daemonsu") || low.contains("supersu") || low.contains("magisk") || low.contains("xposed") || low.endsWith("/su") || low.equals("su"))
                root.append("\n     pid ").append(n).append(" = ").append(cmd);
            else if (low.contains("zygote") || low.contains("system_server") || low.contains("surfaceflinger")
                    || low.contains("compat10") || low.contains("volte") || low.contains("rild") || low.contains("mediaserver"))
                infra.append("\n     pid ").append(n).append(" = ").append(cmd);
        }
        v("proc", "this app can see " + total + " processes system-wide", total > 60 ? "LEAK (stock A10 hides other UIDs' processes via hidepid)" : "INFO");
        v("proc", root.length() > 0 ? "root daemons visible:" + root : "no su/magisk/xposed processes visible", root.length() > 0 ? "LEAK" : "CLEAN");
        if (infra.length() > 0) v("proc", "foreign-OS / compat10 infrastructure visible (hidepid off):" + infra, "LEAK");
    }
}
