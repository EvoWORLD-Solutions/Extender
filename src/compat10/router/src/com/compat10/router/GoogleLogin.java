package com.compat10.router;

import android.content.Context;
import android.os.Handler;
import android.os.Message;
import android.util.Log;
import android.webkit.WebView;

import dalvik.system.PathClassLoader;

import java.util.Map;
import java.util.WeakHashMap;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

// Google "Add account": tell GooglePages which address sign-in window will open. KitKat window is BrowserActivity in
// GoogleLoginService, GMS has newer ones. Xposed keep this class from last restart, but GooglePages come from installed APK,
// so change there only need these two processes to start again
final class GoogleLogin {
    static final String LOGIN = "com.google.android.gsf.login", GMS = "com.google.android.gms";
    private static final String CODE = "com.compat10.router";
    private static final int MAX_FAULTS = 3;

    // object that Google page use to talk to its window, for each WebView that has one
    private static final Map<WebView, Object> sWindows = new WeakHashMap<WebView, Object>();
    private static boolean sInstalled;
    private static Handler.Callback sPages;
    private static int sFaults;

    private GoogleLogin() { }

    static synchronized void install() {
        if (sInstalled) return;  // both packages can be in one process
        sInstalled = true;
        XposedHelpers.findAndHookMethod(WebView.class, "addJavascriptInterface", Object.class, String.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.args[0] == null) return;
                synchronized (sWindows) {
                    sWindows.put((WebView) param.thisObject, param.args[0]);
                }
            }
        });
        XposedHelpers.findAndHookMethod(WebView.class, "loadUrl", String.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                final String url = (String) param.args[0];
                if (url == null || !url.startsWith("https://accounts.google.com/") || sFaults >= MAX_FAULTS) return;
                try {
                    final WebView view = (WebView) param.thisObject;
                    if (sPages == null) sPages = load(view.getContext());
                    final Object[] ask = {view, url, null};
                    synchronized (sWindows) {
                        ask[2] = sWindows.get(view);
                    }
                    final Message m = Message.obtain();
                    m.obj = ask;
                    if (sPages.handleMessage(m)) param.args[0] = ask[1];
                } catch (Throwable t) {
                    // then Google's own page stay
                    Log.e(Router.TAG, "Google sign-in: fault " + ++sFaults, t);
                }
            }
        });
    }

    private static Handler.Callback load(Context c) throws Exception {
        final String apk = c.getPackageManager().getApplicationInfo(CODE, 0).sourceDir;
        // parent must not be our own loader, it would give class of last restart
        return (Handler.Callback) new PathClassLoader(apk, Context.class.getClassLoader()).loadClass(CODE + ".GooglePages").newInstance();
    }
}
