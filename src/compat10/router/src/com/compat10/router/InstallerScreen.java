package com.compat10.router;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.IBinder;
import android.os.Message;
import android.os.Parcel;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Toast;

import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

// in KitKat installer app: Install button ask first which Android. app that can not run on KitKat
// is not asked. adb and app store do not use this screen
final class InstallerScreen {
    static final String PACKAGE = "com.android.packageinstaller";
    private static final String TAG = "compat10router";

    private InstallerScreen() {}

    static void hook(ClassLoader loader, final Set<String> newApps) {
        hookDone(loader);
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass(PACKAGE + ".PackageInstallerActivity", loader), "onClick",
                View.class, new XC_MethodHook() {
                    private boolean mAnswered;

                    @Override protected void beforeHookedMethod(MethodHookParam param) {
                        if (mAnswered) return;
                        try {
                            final Activity screen = (Activity) param.thisObject;
                            final View button = (View) param.args[0];
                            if (button != XposedHelpers.getObjectField(screen, "mOk")) return;
                            // until permission list is scrolled to end, this button only scroll
                            if (!(Boolean) XposedHelpers.getObjectField(screen, "mOkCanInstall")
                                    && XposedHelpers.getObjectField(screen, "mScrollView") != null) return;
                            final PackageInfo app = (PackageInfo) XposedHelpers.getObjectField(screen, "mPkgInfo");
                            if (newApps.contains(app.packageName)) return;
                            ask(screen, button, app.packageName);
                            param.setResult(null);
                        } catch (Throwable t) {
                            Log.e(TAG, "not asked", t);
                        }
                    }

                    private void ask(final Activity screen, final View button, final String name) {
                        new AlertDialog.Builder(screen).setTitle(text(screen, "installer_choose_title")).setItems(
                                new CharSequence[] {text(screen, "installer_choice_art"), text(screen, "installer_choice_dalvik")},
                                new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface dialog, int which) {
                                        answer(screen, button, name, which == 0 ? Choices.ART : Choices.DALVIK);
                                    }
                                }).show();
                    }

                    private void answer(Activity screen, View button, String name, String choice) {
                        String reply = null;
                        try {
                            reply = screen.getPackageManager().getInstallerPackageName(
                                    Choices.PREFIX + choice + ':' + name);
                        } catch (RuntimeException e) {
                            Log.e(TAG, "choice not sent", e);
                        }
                        if (!Choices.DONE.equals(reply)) {
                            Toast.makeText(screen, text(screen, "installer_choice_not_saved"), Toast.LENGTH_LONG).show();
                            return;
                        }
                        mAnswered = true;
                        try {
                            XposedHelpers.callMethod(screen, "onClick", button);
                        } finally {
                            mAnswered = false;
                        }
                    }
                });
    }

    // after ok install of Android 10 app, result screen get third button: open Config app on that app
    // InstallAppProgress handler get INSTALL_COMPLETE (what 1), result in arg1 (1 = ok)
    private static void hookDone(ClassLoader loader) {
        XposedHelpers.findAndHookMethod(XposedHelpers.findClass(PACKAGE + ".InstallAppProgress$1", loader), "handleMessage",
                Message.class, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam param) {
                        final Message msg = (Message) param.args[0];
                        if (msg.what != 1 || msg.arg1 != 1) return;
                        try {
                            final Activity screen = (Activity) XposedHelpers.getObjectField(param.thisObject, "this$0");
                            final ApplicationInfo app = (ApplicationInfo) XposedHelpers.getObjectField(screen, "mAppInfo");
                            if (app == null || !android10(app.packageName)) return;
                            final Button done = (Button) XposedHelpers.getObjectField(screen, "mDoneButton");
                            final ViewGroup row = (ViewGroup) done.getParent();
                            if (row.findViewWithTag(TAG) != null) return;
                            final Button config = new Button(screen);
                            config.setTag(TAG);
                            config.setText(text(screen, "config_installer_button"));
                            config.setOnClickListener(new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    try {
                                        screen.startActivity(new Intent().setClassName(ConfigService.MANAGER,
                                                ConfigService.MANAGER + ".AppActivity").putExtra("package", app.packageName));
                                        screen.finish();
                                    } catch (RuntimeException e) {
                                        Log.e(TAG, "Config app not started", e);
                                    }
                                }
                            });
                            row.addView(config, row.indexOfChild(done), done.getLayoutParams());
                        } catch (Throwable t) {
                            Log.e(TAG, "no Config button", t);
                        }
                    }
                });
    }

    // ask compat10.config in system_server if app run on Android 10
    static boolean android10(String pkg) {
        final Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            final IBinder service = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                    .invoke(null, ConfigService.NAME);
            if (service == null) return false;
            data.writeString(pkg);
            service.transact(ConfigService.ANDROID10, data, reply, 0);
            return reply.readInt() == 1;
        } catch (Throwable t) {
            Log.e(TAG, "cannot ask " + ConfigService.NAME, t);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    // text of this module by string id, in phone language (hook run in installer process)
    static String text(Context context, String id) {
        try {
            final Context own = context.createPackageContext("com.compat10.router", 0);
            final int res = own.getResources().getIdentifier(id, "string", "com.compat10.router");
            if (res != 0) return own.getString(res);
        } catch (Exception e) {
            Log.e(TAG, "no text " + id, e);
        }
        return id;
    }
}
