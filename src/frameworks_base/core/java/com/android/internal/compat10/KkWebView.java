package com.android.internal.compat10;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageParser;
import android.content.pm.PackageUserState;
import android.os.Binder;
import android.os.IBinder;
import android.os.Process;
import android.util.Log;
import android.webkit.IWebViewUpdateService;
import android.webkit.WebViewFactory;
import android.webkit.WebViewProviderInfo;
import android.webkit.WebViewProviderResponse;

import java.io.File;
import java.util.Collections;

/**
 * Android 10 WebView is in compat10 tree, KitKat package manager can not see it (and it need SDK 21)
 * page is rendered inside app process, KitKat can not start separate renderer
 * @hide
 */
final class KkWebView extends IWebViewUpdateService.Default {
    static final String PACKAGE = "com.android.webview";
    private static final File DIR = new File("/system/webview");
    private static PackageParser.Package sPackage;

    private final Binder mBinder = new Binder();

    @Override public IBinder asBinder() { return mBinder; }

    static synchronized PackageInfo packageInfo(int flags) {
        if (sPackage == null) {
            try {
                final PackageParser.Package p = new PackageParser().parsePackage(DIR, 0);
                final ApplicationInfo a = p.applicationInfo;
                a.sourceDir = a.publicSourceDir = p.baseCodePath;
                a.nativeLibraryRootDir = DIR + "/lib";
                a.nativeLibraryDir = DIR + "/lib/arm";
                a.primaryCpuAbi = "armeabi-v7a";
                a.processName = PACKAGE;
                a.flags |= ApplicationInfo.FLAG_SYSTEM;
                a.dataDir = "/data/data/" + PACKAGE;
                a.seInfo = "default";
                a.uid = Process.SYSTEM_UID;
                sPackage = p;
            } catch (PackageParser.PackageParserException e) {
                Log.e(KkServices.TAG, "no WebView in " + DIR, e);
                return null;
            }
        }
        // signature is not read: it take long, and file is part of our own system
        return PackageParser.generatePackageInfo(sPackage, null, flags & ~(PackageManager.GET_SIGNATURES
                | PackageManager.GET_SIGNING_CERTIFICATES), 0, 0, Collections.emptySet(), new PackageUserState());
    }

    static ApplicationInfo applicationInfo(int flags) {
        final PackageInfo p = packageInfo(flags);
        return p != null ? p.applicationInfo : null;
    }

    @Override public WebViewProviderResponse waitForAndGetProvider() {
        final PackageInfo p = packageInfo(PackageManager.GET_META_DATA);
        return new WebViewProviderResponse(p, p != null ? WebViewFactory.LIBLOAD_SUCCESS
                : WebViewFactory.LIBLOAD_FAILED_LISTING_WEBVIEW_PACKAGES);
    }

    @Override public String getCurrentWebViewPackageName() { return PACKAGE; }

    @Override public PackageInfo getCurrentWebViewPackage() { return packageInfo(PackageManager.GET_META_DATA); }

    @Override public WebViewProviderInfo[] getAllWebViewPackages() { return getValidWebViewPackages(); }

    @Override public WebViewProviderInfo[] getValidWebViewPackages() {
        return new WebViewProviderInfo[] {new WebViewProviderInfo(PACKAGE, "Android WebView", true, false, null)};
    }

    @Override public boolean isMultiProcessEnabled() { return false; }
}
