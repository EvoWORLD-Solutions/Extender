package com.android.internal.compat10;

import android.Manifest;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.FeatureInfo;
import android.content.pm.IPackageManager;
import android.content.pm.InstrumentationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PackageParser;
import android.content.pm.ParceledListSlice;
import android.content.pm.PermissionInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.pm.VersionedPackage;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcelable;
import android.os.Process;
import android.os.RemoteException;
import android.util.ArraySet;
import android.util.PackageUtils;

import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Android 10 IPackageManager on KitKat one
 * @hide
 */
final class KkPackageManager extends IPackageManager.Default {
    private static final String DESCRIPTOR = "android.content.pm.IPackageManager";
    private static final int GET_SIGNING_CERTIFICATES = PackageManager.GET_SIGNING_CERTIFICATES;

    private final Binder mBinder = new Binder();
    private final IBinder mRemote;

    KkPackageManager(IBinder remote) { mRemote = remote; }

    @Override public IBinder asBinder() { return mBinder; }

    private KkCall call(int code) { return new KkCall(mRemote, DESCRIPTOR, code); }

    // KitKat know first 17 flags, meaning is same
    private static int flags(int flags) { return flags & 0x1ffff; }

    // newer permission. app get it without question if it is in manifest
    private static final ArraySet<String> NEW_PERMISSIONS = new ArraySet<>(Arrays.asList(
            Manifest.permission.FOREGROUND_SERVICE, Manifest.permission.USE_BIOMETRIC,
            Manifest.permission.USE_FINGERPRINT, Manifest.permission.USE_FULL_SCREEN_INTENT,
            Manifest.permission.REQUEST_DELETE_PACKAGES, Manifest.permission.MANAGE_OWN_CALLS,
            Manifest.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Manifest.permission.ACTIVITY_RECOGNITION,
            Manifest.permission.ACCESS_MEDIA_LOCATION, Manifest.permission.ACCESS_NOTIFICATION_POLICY,
            Manifest.permission.REQUEST_COMPANION_RUN_IN_BACKGROUND,
            Manifest.permission.REQUEST_COMPANION_USE_DATA_IN_BACKGROUND));

    // permission to ask KitKat for. null = did not exist, no question needed
    static String kitkatPermission(String name) {
        if (name == null || NEW_PERMISSIONS.contains(name)) return null;
        switch (name) {
            case Manifest.permission.READ_PHONE_NUMBERS: return Manifest.permission.READ_PHONE_STATE;
            case Manifest.permission.ACCESS_BACKGROUND_LOCATION: return Manifest.permission.ACCESS_COARSE_LOCATION;
            case Manifest.permission.ANSWER_PHONE_CALLS: return Manifest.permission.CALL_PHONE;
            default: return name;
        }
    }

    private static ApplicationInfo prepared(ApplicationInfo info) {
        KkInfo.prepare(info);
        return info;
    }

    private static PackageInfo prepared(PackageInfo info, int flags) {
        if (info == null) return null;
        KkInfo.prepare(info.applicationInfo);
        if (info.requestedPermissions != null && info.requestedPermissionsFlags != null) {
            for (int i = 0; i < info.requestedPermissions.length; i++) {
                if (kitkatPermission(info.requestedPermissions[i]) == null) {
                    info.requestedPermissionsFlags[i] |= PackageInfo.REQUESTED_PERMISSION_GRANTED;
                }
            }
        }
        if ((flags & GET_SIGNING_CERTIFICATES) != 0 && info.signatures != null) {
            try {
                info.signingInfo = new SigningInfo(new PackageParser.SigningDetails(info.signatures,
                        PackageParser.SigningDetails.SignatureSchemeVersion.JAR));
            } catch (CertificateException e) {
                android.util.Log.w(KkServices.TAG, "certificates of " + info.packageName, e);
            }
            if ((flags & PackageManager.GET_SIGNATURES) == 0) info.signatures = null;
        }
        return info;
    }

    private static int packageFlags(int flags) {
        return flags((flags & GET_SIGNING_CERTIFICATES) != 0 ? flags | PackageManager.GET_SIGNATURES : flags);
    }

    // packages
    // "Clean stock device" of Config app (KkRoot): app must not see root app and Xposed module
    private volatile ArraySet<String> mRoot;

    private ArraySet<String> rootPackages() {
        ArraySet<String> root = mRoot;
        if (root != null) return root;
        root = new ArraySet<>(KkRoot.KNOWN);
        // compat10: clean app must not see our own apps too
        // router is found below by xposedmodule meta-data. Config app and test app are plain KitKat apps, so write them here
        root.add("com.compat10.config");
        root.add("com.compat10.hello");
        try (KkCall c = call(38)) {  // every app with meta-data, no filter
            final ParceledListSlice<?> list =
                    c.i(flags(PackageManager.GET_META_DATA)).i(0).sendOpt(ParceledListSlice.CREATOR);
            for (Object o : list.getList()) {
                final ApplicationInfo a = (ApplicationInfo) o;
                if (a.metaData != null && a.metaData.containsKey("xposedmodule")) root.add(a.packageName);
            }
        } catch (Exception e) {
            android.util.Log.w("compat10", "Xposed modules not listed", e);
        }
        root.remove(android.app.ActivityThread.currentPackageName());
        mRoot = root;
        return root;
    }

    private boolean hidden(String pkg) {
        return pkg != null && KkRoot.clean() && rootPackages().contains(pkg);
    }

    private boolean hidden(ResolveInfo r) {
        if (r == null) return false;
        final android.content.pm.ComponentInfo c = r.activityInfo != null ? r.activityInfo
                : r.serviceInfo != null ? r.serviceInfo : r.providerInfo;
        return c != null && hidden(c.packageName);
    }

    private ParceledListSlice filter(ParceledListSlice<?> list) {
        if (list == null || !KkRoot.clean()) return list;
        final java.util.ArrayList<android.os.Parcelable> out = new java.util.ArrayList<>();
        for (Object o : list.getList()) {
            final String pkg = o instanceof PackageInfo ? ((PackageInfo) o).packageName
                    : o instanceof ApplicationInfo ? ((ApplicationInfo) o).packageName
                    : o instanceof ResolveInfo ? (hidden((ResolveInfo) o) ? "" : null)
                    : o instanceof android.content.pm.ComponentInfo ? ((android.content.pm.ComponentInfo) o).packageName : null;
            if (pkg == null || !(pkg.isEmpty() || hidden(pkg))) out.add((android.os.Parcelable) o);
        }
        return new ParceledListSlice<>(out);
    }

    @Override public boolean isPackageAvailable(String pkg, int userId) throws RemoteException {
        if (hidden(pkg)) return false;
        try (KkCall c = call(1)) { return c.s(pkg).i(userId).sendBool(); }
    }

    @Override public PackageInfo getPackageInfo(String pkg, int flags, int userId) throws RemoteException {
        if (KkWebView.PACKAGE.equals(pkg)) return KkWebView.packageInfo(flags);
        if (hidden(pkg)) return null;
        try (KkCall c = call(2)) {
            return prepared(c.s(pkg).i(packageFlags(flags)).i(userId).sendOpt(PackageInfo.CREATOR), flags);
        }
    }

    @Override public PackageInfo getPackageInfoVersioned(VersionedPackage pkg, int flags, int userId)
            throws RemoteException {
        return getPackageInfo(pkg.getPackageName(), flags, userId);
    }

    @Override public int getPackageUid(String pkg, int flags, int userId) throws RemoteException {
        if (KkWebView.PACKAGE.equals(pkg)) return android.os.Process.SYSTEM_UID;
        if (hidden(pkg)) return -1;
        try (KkCall c = call(3)) { return c.s(pkg).i(userId).sendInt(); }
    }

    @Override public int[] getPackageGids(String pkg, int flags, int userId) throws RemoteException {
        if (hidden(pkg)) return null;
        try (KkCall c = call(4)) { return c.s(pkg).send().reply.createIntArray(); }
    }

    @Override public ApplicationInfo getApplicationInfo(String pkg, int flags, int userId) throws RemoteException {
        if (KkWebView.PACKAGE.equals(pkg)) return KkWebView.applicationInfo(flags);
        if (hidden(pkg)) return null;
        try (KkCall c = call(11)) {
            return prepared(c.s(pkg).i(flags(flags)).i(userId).sendOpt(ApplicationInfo.CREATOR));
        }
    }

    @Override public ParceledListSlice getInstalledPackages(int flags, int userId) throws RemoteException {
        try (KkCall c = call(36)) {
            final ParceledListSlice<?> list = c.i(packageFlags(flags)).i(userId).sendOpt(ParceledListSlice.CREATOR);
            for (Object o : list.getList()) prepared((PackageInfo) o, flags);
            return filter(list);
        }
    }

    @Override public ParceledListSlice getPackagesHoldingPermissions(String[] permissions, int flags, int userId)
            throws RemoteException {
        try (KkCall c = call(37)) {
            c.data.writeStringArray(permissions);
            final ParceledListSlice<?> list = c.i(packageFlags(flags)).i(userId).sendOpt(ParceledListSlice.CREATOR);
            for (Object o : list.getList()) prepared((PackageInfo) o, flags);
            return filter(list);
        }
    }

    @Override public ParceledListSlice getInstalledApplications(int flags, int userId) throws RemoteException {
        try (KkCall c = call(38)) {
            final ParceledListSlice<?> list = c.i(flags(flags)).i(userId).sendOpt(ParceledListSlice.CREATOR);
            for (Object o : list.getList()) prepared((ApplicationInfo) o);
            return filter(list);
        }
    }

    @Override public String getInstallerPackageName(String pkg) throws RemoteException {
        if (KkWebView.PACKAGE.equals(pkg)) return null;
        try (KkCall c = call(49)) { return c.s(pkg).sendString(); }
    }

    // components
    private <T> T component(int code, ComponentName name, int flags, int userId, Parcelable.Creator<T> creator)
            throws RemoteException {
        try (KkCall c = call(code)) { return c.opt(name).i(flags(flags)).i(userId).sendOpt(creator); }
    }

    @Override public ActivityInfo getActivityInfo(ComponentName name, int flags, int userId)
            throws RemoteException {
        return component(12, name, flags, userId, ActivityInfo.CREATOR);
    }

    @Override public ActivityInfo getReceiverInfo(ComponentName name, int flags, int userId)
            throws RemoteException {
        return component(13, name, flags, userId, ActivityInfo.CREATOR);
    }

    @Override public ServiceInfo getServiceInfo(ComponentName name, int flags, int userId) throws RemoteException {
        return component(14, name, flags, userId, ServiceInfo.CREATOR);
    }

    @Override public ProviderInfo getProviderInfo(ComponentName name, int flags, int userId)
            throws RemoteException {
        return component(15, name, flags, userId, ProviderInfo.CREATOR);
    }

    private KkCall intent(int code, Intent intent, String type, int flags, int userId) {
        return call(code).opt(intent).s(type).i(flags(flags)).i(userId);
    }

    private ParceledListSlice query(int code, Intent intent, String type, int flags, int userId)
            throws RemoteException {
        try (KkCall c = intent(code, intent, type, flags, userId)) {
            return filter(new ParceledListSlice<>(c.sendList(ResolveInfo.CREATOR)));
        }
    }

    @Override public ResolveInfo resolveIntent(Intent intent, String type, int flags, int userId)
            throws RemoteException {
        try (KkCall c = intent(29, intent, type, flags, userId)) {
            final ResolveInfo r = c.sendOpt(ResolveInfo.CREATOR);
            return hidden(r) ? null : r;
        }
    }

    @Override public ResolveInfo resolveService(Intent intent, String type, int flags, int userId)
            throws RemoteException {
        try (KkCall c = intent(33, intent, type, flags, userId)) {
            final ResolveInfo r = c.sendOpt(ResolveInfo.CREATOR);
            return hidden(r) ? null : r;
        }
    }

    @Override public ParceledListSlice queryIntentActivities(Intent intent, String type, int flags, int userId)
            throws RemoteException {
        return query(30, intent, type, flags, userId);
    }

    @Override public ParceledListSlice queryIntentReceivers(Intent intent, String type, int flags, int userId)
            throws RemoteException {
        return query(32, intent, type, flags, userId);
    }

    @Override public ParceledListSlice queryIntentServices(Intent intent, String type, int flags, int userId)
            throws RemoteException {
        return query(34, intent, type, flags, userId);
    }

    @Override public ParceledListSlice queryIntentContentProviders(Intent intent, String type, int flags,
            int userId) throws RemoteException {
        return query(35, intent, type, flags, userId);
    }

    @Override public ParceledListSlice queryIntentActivityOptions(ComponentName caller, Intent[] specifics,
            String[] specificTypes, Intent intent, String type, int flags, int userId) throws RemoteException {
        try (KkCall c = call(31)) {
            c.opt(caller);
            c.data.writeTypedArray(specifics, 0);
            c.data.writeStringArray(specificTypes);
            c.opt(intent).s(type).i(flags(flags)).i(userId);
            return filter(new ParceledListSlice<>(c.sendList(ResolveInfo.CREATOR)));
        }
    }

    @Override public ProviderInfo resolveContentProvider(String name, int flags, int userId)
            throws RemoteException {
        try (KkCall c = call(40)) {
            final ProviderInfo p = c.s(name).i(flags(flags)).i(userId).sendOpt(ProviderInfo.CREATOR);
            return p != null && hidden(p.packageName) ? null : p;
        }
    }

    @Override public ParceledListSlice queryContentProviders(String process, int uid, int flags, String metaData)
            throws RemoteException {
        try (KkCall c = call(42)) {
            return filter(new ParceledListSlice<>(c.s(process).i(uid).i(flags(flags)).sendList(ProviderInfo.CREATOR)));
        }
    }

    @Override public InstrumentationInfo getInstrumentationInfo(ComponentName name, int flags)
            throws RemoteException {
        try (KkCall c = call(43)) { return c.opt(name).i(flags(flags)).sendOpt(InstrumentationInfo.CREATOR); }
    }

    @Override public ComponentName getHomeActivities(List<ResolveInfo> out) throws RemoteException {
        try (KkCall c = call(60)) {
            final ComponentName home = c.sendOpt(ComponentName.CREATOR);
            c.reply.readTypedList(out, ResolveInfo.CREATOR);
            return home;
        }
    }

    @Override public void setComponentEnabledSetting(ComponentName name, int state, int flags, int userId)
            throws RemoteException {
        try (KkCall c = call(61)) { c.opt(name).i(state).i(flags & 1).i(userId).send(); }
    }

    @Override public int getComponentEnabledSetting(ComponentName name, int userId) throws RemoteException {
        if (KkWebView.PACKAGE.equals(name.getPackageName())) return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        try (KkCall c = call(62)) { return c.opt(name).i(userId).sendInt(); }
    }

    @Override public int getApplicationEnabledSetting(String pkg, int userId) throws RemoteException {
        if (KkWebView.PACKAGE.equals(pkg)) return PackageManager.COMPONENT_ENABLED_STATE_DEFAULT;
        try (KkCall c = call(64)) { return c.s(pkg).i(userId).sendInt(); }
    }

    // permissions, users, certificates
    @Override public PermissionInfo getPermissionInfo(String name, String pkg, int flags) throws RemoteException {
        try (KkCall c = call(7)) { return c.s(name).i(flags(flags)).sendOpt(PermissionInfo.CREATOR); }
    }

    @Override public int checkPermission(String name, String pkg, int userId) throws RemoteException {
        final String kk = kitkatPermission(name);
        if (kk == null) return PackageManager.PERMISSION_GRANTED;
        try (KkCall c = call(16)) { return KkRuntimePermissions.adjust(name, pkg, c.s(kk).s(pkg).sendInt()); }
    }

    @Override public int checkUidPermission(String name, int uid) throws RemoteException {
        final String kk = kitkatPermission(name);
        if (kk == null) return PackageManager.PERMISSION_GRANTED;
        try (KkCall c = call(17)) { return KkRuntimePermissions.adjust(name, uid, c.s(kk).i(uid).sendInt()); }
    }

    @Override public int checkSignatures(String a, String b) throws RemoteException {
        try (KkCall c = call(23)) { return c.s(a).s(b).sendInt(); }
    }

    @Override public int checkUidSignatures(int a, int b) throws RemoteException {
        try (KkCall c = call(24)) { return c.i(a).i(b).sendInt(); }
    }

    @Override public boolean hasSigningCertificate(String pkg, byte[] certificate, int type)
            throws RemoteException {
        final PackageInfo info = getPackageInfo(pkg, PackageManager.GET_SIGNATURES, Process.myUserHandle()
                .getIdentifier());
        if (info == null || info.signatures == null) return false;
        for (Signature s : info.signatures) {
            final byte[] raw = s.toByteArray();
            if (Arrays.equals(certificate, type == PackageManager.CERT_INPUT_SHA256
                    ? PackageUtils.computeSha256DigestBytes(raw) : raw)) {
                return true;
            }
        }
        return false;
    }

    @Override public boolean hasUidSigningCertificate(int uid, byte[] certificate, int type)
            throws RemoteException {
        final String[] packages = getPackagesForUid(uid);
        return packages != null && packages.length > 0 && hasSigningCertificate(packages[0], certificate, type);
    }

    @Override public String[] getPackagesForUid(int uid) throws RemoteException {
        try (KkCall c = call(25)) { return c.i(uid).send().reply.createStringArray(); }
    }

    @Override public String getNameForUid(int uid) throws RemoteException {
        try (KkCall c = call(26)) { return c.i(uid).sendString(); }
    }

    @Override public int getUidForSharedUser(String name) throws RemoteException {
        try (KkCall c = call(27)) { return c.s(name).sendInt(); }
    }

    @Override public int getFlagsForUid(int uid) throws RemoteException {
        try (KkCall c = call(28)) { return c.i(uid).sendInt(); }
    }

    // device
    @Override public String[] getSystemSharedLibraryNames() throws RemoteException {
        try (KkCall c = call(71)) { return c.send().reply.createStringArray(); }
    }

    @Override public ParceledListSlice getSystemAvailableFeatures() throws RemoteException {
        try (KkCall c = call(72)) {
            final FeatureInfo[] all = c.send().reply.createTypedArray(FeatureInfo.CREATOR);
            return new ParceledListSlice<>(all != null ? Arrays.asList(all) : new ArrayList<FeatureInfo>());
        }
    }

    @Override public boolean hasSystemFeature(String name, int version) throws RemoteException {
        if (version > 0) return false;  // KitKat feature has no version
        if (PackageManager.FEATURE_WEBVIEW.equals(name)) return true;  // on KitKat this is not a feature yet
        try (KkCall c = call(73)) { return c.s(name).sendBool(); }
    }

    @Override public boolean isSafeMode() throws RemoteException {
        try (KkCall c = call(75)) { return c.sendBool(); }
    }
}
