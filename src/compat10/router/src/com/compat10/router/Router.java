package com.compat10.router;

import android.content.pm.ApplicationInfo;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.util.Log;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

// run in KitKat system_server. ActivityManagerService.startProcessLocked() start every app by Process.start()
// for package in /data/compat10/route.txt we send the request to Android 10 zygote. same protocol,
// other argument names. app that need newer Android than KitKat can pass KitKat installer and is always
// Android 10, no line in route.txt needed. for other app installer screen ask (InstallerScreen),
// that answer (Choices) is stronger than route.txt. checked with phone's services.jar and framework.jar
//
// off switch: no route.txt at boot = no hook at all. removed later = every start goes to KitKat
// error before request is sent = KitKat start it too
public class Router implements IXposedHookLoadPackage {
    static final String TAG = "compat10router";
    private static final File ROUTES = new File("/data/compat10/route.txt");
    private static final String ZYGOTE = "/data/compat10/data/zygote/zygote";
    // activity manager wait with its lock held, and watchdog restart the system after one minute
    private static final int TIMEOUT_MS = 5000;

    private static final int INSTALL_FAILED_OLDER_SDK = -12;
    private static final int INSTALL_SUCCEEDED = 1;
    private static final int INSTALL_PARSE_FAILED_NO_CERTIFICATES = -103;
    private static final int DEX_OPT_SKIPPED = 0;
    private static final int KITKAT = 19, ANDROID_10 = 29;

    // installed app with minSdkVersion above KitKat. KitKat read every app again at boot, that fill this
    private final Set<String> mNewApps = Collections.synchronizedSet(new HashSet<String>());
    // package that this thread is starting
    private final ThreadLocal<String> mStarting = new ThreadLocal<String>();

    @Override public void handleLoadPackage(LoadPackageParam p) {
        final boolean installer = InstallerScreen.PACKAGE.equals(p.packageName);
        final boolean downloads = "com.android.providers.downloads".equals(p.packageName);
        final boolean statusBar = StatusIcons.SYSTEMUI.equals(p.packageName);
        final boolean phone = PhoneStub.PACKAGE.equals(p.packageName);
        final boolean google = GoogleLogin.LOGIN.equals(p.packageName) || GoogleLogin.GMS.equals(p.packageName);
        if (!installer && !downloads && !statusBar && !phone && !google && !"android".equals(p.packageName)) return;
        if (!ROUTES.exists()) {
            Log.i(TAG, "off: no " + ROUTES);
            return;
        }
        if (phone) {
            if (!PhoneStub.PACKAGE.equals(p.processName)) return;
            try {
                PhoneStub.load(p.classLoader);
            } catch (Throwable t) {
                Log.e(TAG, "no VoLTE in the phone app", t);
            }
            return;
        }
        if (statusBar) {
            if (!StatusIcons.SYSTEMUI.equals(p.processName)) return;
            try {
                StatusIcons.hook(p.classLoader);
            } catch (Throwable t) {
                Log.e(TAG, "no icons of Android 10 apps in the status bar", t);
            }
            try {
                DataIcon.hook(p.classLoader);
            } catch (Throwable t) {
                Log.e(TAG, "4G icon in calls", t);
            }
            return;
        }
        if (google) {
            try {
                GoogleLogin.install();
            } catch (Throwable t) {
                Log.e(TAG, "Google sign-in stays as it is", t);
            }
            return;
        }
        if (downloads) {
            NewTls.install();
            Log.i(TAG, "download manager: TLS 1.1 and 1.2 on");
            return;
        }
        if (installer) {
            try {
                hookParser(p.classLoader);  // screen read the app itself before it offer install
                InstallerScreen.hook(p.classLoader, mNewApps);
                Log.i(TAG, "asking in the installer");
            } catch (Throwable t) {
                Log.e(TAG, "no question in the installer", t);
            }
            return;
        }
        try {
            hook(p.classLoader);
            Log.i(TAG, "ready");
        } catch (Throwable t) {
            Log.e(TAG, "not active", t);
            return;
        }
        try {
            hookConfig(p.classLoader);
            hookRecents(p.classLoader);
            Splash.hook(p.classLoader, this);
        } catch (Throwable t) {
            Log.e(TAG, "no settings service", t);
        }
        try {
            NetworkLocation.hook(p.classLoader);
        } catch (Throwable t) {
            Log.e(TAG, "no own network positions", t);
        }
        try {
            hookInstaller(p.classLoader);
            Log.i(TAG, "newer apps can be installed");
        } catch (Throwable t) {
            Log.e(TAG, "newer apps cannot be installed", t);
        }
    }

    private void hook(ClassLoader loader) {
        final Class<?> result = XposedHelpers.findClass("android.os.Process$ProcessStartResult", loader);
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("android.os.Process", loader), "start", String.class,
                String.class, int.class, int.class, int[].class, int.class, int.class, int.class, String.class, String[].class,
                new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        start(param, result);
                    }
                });
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("com.android.server.am.ActivityManagerService", loader),
                "startProcessLocked", XposedHelpers.findClass("com.android.server.am.ProcessRecord", loader), String.class,
                String.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            final ApplicationInfo info = (ApplicationInfo) XposedHelpers.getObjectField(param.args[0], "info");
                            mStarting.set(info.packageName);
                        } catch (Throwable t) {
                            mStarting.remove();
                            Log.e(TAG, "unknown process", t);
                        }
                    }

                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        mStarting.remove();
                    }
                });
    }

    // service compat10.config (ConfigService), added when activity manager is ready
    private void hookConfig(final ClassLoader loader) {
        final Class<?> ams = XposedHelpers.findClass("com.android.server.am.ActivityManagerService", loader);
        XposedHelpers.findAndHookMethod(ams, "systemReady", Runnable.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                try {
                    final android.content.Context context =
                            (android.content.Context) XposedHelpers.getObjectField(param.thisObject, "mContext");
                    mConfig = new ConfigService(context, Router.this, loader);
                    XposedHelpers.findClass("android.os.ServiceManager", loader)
                            .getMethod("addService", String.class, android.os.IBinder.class)
                            .invoke(null, ConfigService.NAME, mConfig);
                    try {
                        final Rest rest = new Rest(Router.this, mConfig, context, mConfig.handler(), param.thisObject);
                        rest.hook(loader);
                        mRest = rest;
                    } catch (Throwable t) {
                        Log.e(TAG, "background switch not active", t);
                    }
                    NetworkLocation.start(mConfig);
                    mConfig.writeSu();  // uid can be changed since last boot
                    Splits.cleanup(context.getPackageManager());
                    Splits.repair(context.getPackageManager());
                    Log.i(TAG, "service " + ConfigService.NAME + " ready");
                } catch (Throwable t) {
                    Log.e(TAG, "service " + ConfigService.NAME + " not added", t);
                }
            }
        });
    }

    private volatile ConfigService mConfig;
    private volatile Rest mRest;

    // swiped out of recents, KitKat remove the task. if background switch is off, force-stop it (ConfigService)
    private void hookRecents(ClassLoader loader) {
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("com.android.server.am.ActivityManagerService", loader),
                "cleanUpRemovedTaskLocked", XposedHelpers.findClass("com.android.server.am.TaskRecord", loader), int.class,
                new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            final ConfigService config = mConfig;
                            if (config == null) return;
                            android.content.ComponentName c =
                                    (android.content.ComponentName) XposedHelpers.getObjectField(param.args[0], "realActivity");
                            if (c == null) {
                                final android.content.Intent i =
                                        (android.content.Intent) XposedHelpers.getObjectField(param.args[0], "intent");
                                if (i != null) c = i.getComponent();
                            }
                            if (c == null || !isRouted(c.getPackageName())) return;
                            final Rest rest = mRest;
                            if (rest != null) rest.removed(c.getPackageName());
                            else config.taskRemoved(c.getPackageName());
                        } catch (Throwable t) {
                            Log.e(TAG, "task removal not checked", t);
                        }
                    }
                });
    }

    private void hookInstaller(ClassLoader loader) {
        Choices.hook(loader);
        final Class<?> pkg = XposedHelpers.findClass("android.content.pm.PackageParser$Package", loader);
        // this first. else app can come in and KitKat try to compile it
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("com.android.server.pm.PackageManagerService", loader),
                "performDexOptLI", pkg, boolean.class, boolean.class, HashSet.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            final String name = (String) XposedHelpers.getObjectField(param.args[0], "packageName");
                            if (isRouted(name)) param.setResult(DEX_OPT_SKIPPED);  // Dalvik never run it
                        } catch (Throwable t) {
                            Log.e(TAG, "dexopt left to KitKat", t);
                        }
                    }
                });
        // after install KitKat rename compiled code. if there is none, it say "Out of space"
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("com.android.server.pm.PackageManagerService", loader),
                "moveDexFilesLI", pkg, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            final String name = (String) XposedHelpers.getObjectField(param.args[0], "packageName");
                            if (isRouted(name)) param.setResult(INSTALL_SUCCEEDED);
                        } catch (Throwable t) {
                            Log.e(TAG, "renaming left to KitKat", t);
                        }
                    }
                });
        hookParser(loader);
        hookSignatures(loader);
        // extractNativeLibs="false" on Android 10: KitKat scan (every boot) and install unpack nothing, old copy is removed (ApkLibs)
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("com.android.server.pm.PackageManagerService", loader),
                "copyNativeLibrariesForInternalApp", File.class, File.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            final File apk = (File) param.args[0], dir = (File) param.args[1];
                            final String name = ApkLibs.noExtract(apk);
                            if (name == null || !isRouted(name) || !ApkLibs.mappable(apk)) return;
                            if (!dir.isDirectory() && !dir.mkdirs()) return;
                            dir.setReadable(true, false);
                            dir.setExecutable(true, false);
                            final int removed = ApkLibs.clear(dir);
                            if (removed > 0) Log.i(TAG, name + ": libraries load from the APK, " + removed + " unpacked copies removed");
                            param.setResult(INSTALL_SUCCEEDED);
                        } catch (Throwable t) {
                            Log.e(TAG, "native libraries left to KitKat", t);
                        }
                    }
                });
        // app bundle: ok install make staged parts live, any other install remove old ones (Splits)
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass("com.android.server.pm.PackageManagerService", loader),
                "installPackageLI", XposedHelpers.findClass("com.android.server.pm.PackageManagerService$InstallArgs", loader),
                boolean.class, XposedHelpers.findClass("com.android.server.pm.PackageManagerService$PackageInstalledInfo", loader),
                new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            final Object res = param.args[2];
                            if (XposedHelpers.getIntField(res, "returnCode") != INSTALL_SUCCEEDED) return;
                            final Object pkg = XposedHelpers.getObjectField(res, "pkg");
                            if (pkg == null) return;
                            final String name = (String) XposedHelpers.getObjectField(pkg, "packageName");
                            final android.content.pm.Signature[] sigs =
                                    (android.content.pm.Signature[]) XposedHelpers.getObjectField(pkg, "mSignatures");
                            Splits.installed(name, XposedHelpers.getIntField(pkg, "mVersionCode"),
                                    sigs != null && sigs.length > 0 ? sigs[0].toByteArray() : new byte[0],
                                    ((android.content.pm.ApplicationInfo) XposedHelpers.getObjectField(pkg, "applicationInfo"))
                                            .nativeLibraryDir);
                            final android.content.pm.ApplicationInfo info =
                                    (android.content.pm.ApplicationInfo) XposedHelpers.getObjectField(pkg, "applicationInfo");
                            final File base = new File(info.sourceDir);
                            if (name.equals(ApkLibs.noExtract(base)) && isRouted(name)
                                    && ApkLibs.mappable(base, Splits.live(name)) && info.nativeLibraryDir != null) {
                                Log.i(TAG, name + ": libraries load from the APK, " + ApkLibs.clear(new File(info.nativeLibraryDir))
                                        + " unpacked copies removed");
                            }
                        } catch (Throwable t) {
                            Log.e(TAG, "splits not updated", t);
                        }
                    }
                });
    }

    // app for Android 7+ has often only APK Signature Scheme v2, KitKat does not know it and say "no
    // certificates". such app can only run on Android 10. here same check give KitKat the signer
    // (ApkSignatureV2), so update must be from same developer. MediaTek collectCertificates(pkg, flags, threads)
    // do the work, the one with two arguments call it
    private void hookSignatures(ClassLoader loader) {
        final Class<?> parser = XposedHelpers.findClass("android.content.pm.PackageParser", loader);
        final Class<?> pkgClass = XposedHelpers.findClass("android.content.pm.PackageParser$Package", loader);
        XposedHelpers.findAndHookMethod(parser, "collectCertificates", pkgClass, int.class, int.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(param.getResult()) || param.hasThrowable()) return;
                final Object pkg = param.args[0];
                try {
                    if (XposedHelpers.getIntField(param.thisObject, "mParseError") != INSTALL_PARSE_FAILED_NO_CERTIFICATES) return;
                    final File apk = new File((String) XposedHelpers.getObjectField(param.thisObject, "mArchiveSourcePath"));
                    if (!ApkSignatureV2.has(apk)) return;
                    final long start = android.os.SystemClock.uptimeMillis();
                    final java.security.cert.X509Certificate[] certs = ApkSignatureV2.verify(apk);
                    final android.content.pm.Signature[] sigs = new android.content.pm.Signature[certs.length];
                    final Set<java.security.PublicKey> keys = new HashSet<java.security.PublicKey>();
                    for (int i = 0; i < certs.length; i++) {
                        sigs[i] = new android.content.pm.Signature(certs[i].getEncoded());
                        keys.add(certs[i].getPublicKey());
                    }
                    XposedHelpers.setObjectField(pkg, "mSignatures", sigs);
                    XposedHelpers.setObjectField(pkg, "mSigningKeys", keys);
                    XposedHelpers.setIntField(param.thisObject, "mParseError", INSTALL_SUCCEEDED);
                    param.setResult(true);
                    Log.i(TAG, XposedHelpers.getObjectField(pkg, "packageName") + ": v2 signature verified in "
                            + (android.os.SystemClock.uptimeMillis() - start) + " ms");
                } catch (Throwable t) {
                    Log.e(TAG, apk(param) + ": v2 signature not accepted", t);
                }
            }
        });
    }

    private static String apk(XC_MethodHook.MethodHookParam param) {
        try {
            return (String) XposedHelpers.getObjectField(param.thisObject, "mArchiveSourcePath");
        } catch (Throwable t) {
            return "?";
        }
    }

    private void hookParser(ClassLoader loader) {
        final Class<?> parser = XposedHelpers.findClass("android.content.pm.PackageParser", loader);
        XposedHelpers.findAndHookMethod(parser, "parsePackage", File.class, String.class,
                XposedHelpers.findClass("android.util.DisplayMetrics", loader), int.class, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        if (param.hasThrowable()) return;
                        if (param.getResult() == null) {
                            try {
                                parseAgain(param, parser);
                            } catch (Throwable t) {
                                Log.e(TAG, param.args[0] + " stays refused", t);
                            }
                        }
                        if (param.getResult() != null) {
                            try {
                                optionalLibraries(param.getResult());
                            } catch (Throwable t) {
                                Log.e(TAG, "libraries of " + param.args[0] + " left as they are", t);
                            }
                        }
                    }
                });
    }

    private static final String TREE_PERMISSIONS = "/data/compat10/system/etc/permissions/";

    // Android 10 app that mark library as required (<uses-library android:required="true">, like org.apache.http.legacy)
    // KitKat refuse install when it has no such library. if Android 10 tree has it (KkInfo.asked() add it to
    // class path), say to KitKat it is optional. if nobody has it, it stay required and install fail
    @SuppressWarnings("unchecked")
    private void optionalLibraries(Object pkg) {
        final String name = (String) XposedHelpers.getObjectField(pkg, "packageName");
        if (!mNewApps.contains(name) && !isRouted(name)) return;
        final java.util.ArrayList<String> required = (java.util.ArrayList<String>) XposedHelpers.getObjectField(pkg, "usesLibraries");
        if (required == null || required.isEmpty()) return;
        java.util.ArrayList<String> optional = (java.util.ArrayList<String>) XposedHelpers.getObjectField(pkg, "usesOptionalLibraries");
        for (java.util.Iterator<String> i = required.iterator(); i.hasNext(); ) {
            final String lib = i.next();
            if (new File("/system/etc/permissions/" + lib + ".xml").exists()) continue;  // KitKat has it
            if (!new File(TREE_PERMISSIONS + lib + ".xml").exists()) continue;  // nobody has it. KitKat refuse, same as Android
            i.remove();
            if (optional == null) {
                optional = new java.util.ArrayList<String>();
                XposedHelpers.setObjectField(pkg, "usesOptionalLibraries", optional);
            }
            if (!optional.contains(lib)) optional.add(lib);
            Log.i(TAG, name + ": library " + lib + " is Android 10's, told KitKat it is optional");
        }
    }

    // KitKat refused app because of minSdkVersion. read it again as Android 10
    private void parseAgain(XC_MethodHook.MethodHookParam param, Class<?> parser) throws Throwable {
        if (!ROUTES.exists()) return;
        if ((Integer) XposedHelpers.callMethod(param.thisObject, "getParseError") != INSTALL_FAILED_OLDER_SDK) return;
        final Object result;
        synchronized (mNewApps) {
            XposedHelpers.setStaticIntField(parser, "SDK_VERSION", ANDROID_10);
            try {
                result = XposedBridge.invokeOriginalMethod(param.method, param.thisObject, param.args);
            } finally {
                XposedHelpers.setStaticIntField(parser, "SDK_VERSION", KITKAT);
            }
        }
        if (result == null) return;  // need more than Android 10, or broken
        final String name = (String) XposedHelpers.getObjectField(result, "packageName");
        mNewApps.add(name);
        param.setResult(result);
        Log.i(TAG, name + " needs a newer Android than KitKat: it runs on Android 10");
    }

    boolean isRouted(String name) {
        if (!ROUTES.exists()) return false;
        if (mNewApps.contains(name)) return true;
        final Boolean chosen = Choices.get(name);
        if (chosen != null) return chosen;
        try {
            final BufferedReader in = new BufferedReader(new FileReader(ROUTES));
            try {
                for (String s; (s = in.readLine()) != null; ) {
                    if (s.trim().equals(name)) return true;
                }
            } finally {
                in.close();
            }
        } catch (IOException e) {
            Log.e(TAG, "cannot read " + ROUTES, e);
        }
        return false;
    }

    // skip our zygote until this time, after it failed (timeout, broken answer). each wait is inside KitKat
    // activity manager lock. many 5 s waits can reach 60 s watchdog and system_server restart (BOOT_PLAN.md)
    private static volatile long sSkipUntil;
    private static final long SKIP_MS = 60000;

    private void start(XC_MethodHook.MethodHookParam param, Class<?> resultClass) {
        final LocalSocket socket = new LocalSocket();
        boolean sent = false;
        String name = null;
        try {
            name = mStarting.get();
            if (name == null || !isRouted(name)) return;
            final Object result = resultClass.newInstance();
            final byte[] request = request(param.args, name);
            if (android.os.SystemClock.uptimeMillis() < sSkipUntil) throw new IOException("zygote skipped after a failure");
            socket.connect(new LocalSocketAddress(ZYGOTE, LocalSocketAddress.Namespace.FILESYSTEM));
            socket.setSoTimeout(TIMEOUT_MS);
            sent = true;
            socket.getOutputStream().write(request);
            final DataInputStream in = new DataInputStream(socket.getInputStream());
            final int pid = in.readInt();
            in.readBoolean();  // wrapper used. must read it, close with unread data look like broken connection for zygote
            if (pid <= 0) throw new IOException("the zygote could not fork");
            XposedHelpers.setIntField(result, "pid", pid);
            param.setResult(result);
            Log.i(TAG, param.args[1] + " started by Android 10, pid " + pid);
        } catch (Throwable t) {
            if (name == null || !isRouted(name)) return;  // not ours, KitKat start it as always
            if (sent) {
                // maybe it started anyway, second process would be worse. skip zygote for a while (sSkipUntil)
                sSkipUntil = android.os.SystemClock.uptimeMillis() + SKIP_MS;
                Log.e(TAG, name + " not started, Android 10's zygote skipped for " + SKIP_MS / 1000 + " s", t);
            } else {
                // zygote is not running (at boot it come later) or skipped. never use Dalvik: it can not run this app, or run
                // "API 29" choice on wrong side. activity manager handle this exception, app start at later event
                Log.e(TAG, name + " not started: " + t.getMessage());
            }
            param.setThrowable(new RuntimeException("Android 10's zygote failed", t));
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    // args: class, process name, uid, gid, groups, debug flags, storage mode, target SDK, SELinux info, more arguments
    private static byte[] request(Object[] args, String packageName) throws IOException {
        final List<String> out = new ArrayList<String>();
        out.add("--runtime-args");
        out.add("--setuid=" + args[2]);
        out.add("--setgid=" + args[3]);
        // lowest five flags are same in both. no hidden API ban for Android 10, same as KitKat
        out.add("--runtime-flags=" + ((Integer) args[5] & 0x1f));
        out.add("--target-sdk-version=" + args[7]);
        final int[] groups = (int[]) args[4];
        if (groups != null && groups.length > 0) {
            final StringBuilder s = new StringBuilder("--setgroups=");
            for (int i = 0; i < groups.length; i++) s.append(i > 0 ? "," : "").append(groups[i]);
            out.add(s.toString());
        }
        if (args[1] != null) out.add("--nice-name=" + args[1]);
        if (args[8] != null) out.add("--seinfo=" + args[8]);
        out.add("--package-name=" + packageName);
        out.add((String) args[0]);
        if (args[9] != null) {
            for (String s : (String[]) args[9]) out.add(s);
        }
        final StringBuilder text = new StringBuilder().append(out.size()).append('\n');
        for (String s : out) {
            if (s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) throw new IOException("line break in an argument");
            text.append(s).append('\n');
        }
        return text.toString().getBytes("UTF-8");
    }
}
