#!/usr/bin/env python3
"""compat10: Android 10 data classes read and write KitKat (MTK) binder format
everything app exchange goes to KitKat or through it, inside Bundle too, so change the classes themselves
format: phone's own jars, read with kkfmt.py. reapply_zygote.sh run this in ~/aosp10 after reset"""

J = 'frameworks/base/core/java/android/'


errors = []


def read(path):
    return open(path, encoding='utf-8').read()


def write(path, s):
    open(path, 'w', encoding='utf-8').write(s)


def sub(path, *pairs):
    s = read(path)
    for a, b in pairs:
        if s.count(a) != 1:
            errors.append((path, s.count(a), a))
        s = s.replace(a, b)
    write(path, s)


def body(path, header, new):
    """replace body of the one method that start with this header"""
    s = read(path)
    assert s.count(header) == 1, (path, s.count(header), header)
    at = s.index('{', s.index(header))
    depth, i = 1, at + 1
    while depth:
        depth += {'{': 1, '}': -1}.get(s[i], 0)
        i += 1
    write(path, s[:at] + '{  // compat10: KitKat format\n' + new.strip('\n') + '\n    }' + s[i:])


# android.content.pm
P = J + 'content/pm/'
sub(P + 'PackageItemInfo.java',
    ('''        dest.writeInt(banner);
        dest.writeInt(showUserIcon);
''', ''),
    ('''        banner = source.readInt();
        showUserIcon = source.readInt();
''', '''        showUserIcon = UserHandle.USER_NULL;  // compat10: KitKat's format has no banner or user icon
'''))

body(P + 'ApplicationInfo.java', 'public void writeToParcel(Parcel dest, int parcelableFlags)', '''
        super.writeToParcel(dest, parcelableFlags);
        dest.writeString(taskAffinity);
        dest.writeString(permission);
        dest.writeString(processName);
        dest.writeString(className);
        dest.writeInt(theme);
        dest.writeInt(flags & 0x01ffffff);
        dest.writeInt(0);  // MTK flags
        dest.writeInt(requiresSmallestWidthDp);
        dest.writeInt(compatibleWidthLimitDp);
        dest.writeInt(largestWidthLimitDp);
        dest.writeString(sourceDir);
        dest.writeString(publicSourceDir);
        dest.writeString(nativeLibraryDir);
        dest.writeStringArray(resourceDirs);
        dest.writeString(seInfo);
        dest.writeStringArray(sharedLibraryFiles);
        dest.writeString(dataDir);
        dest.writeInt(uid);
        dest.writeInt(targetSdkVersion);
        dest.writeInt(enabled ? 1 : 0);
        dest.writeInt(enabledSetting);
        dest.writeInt(installLocation);
        dest.writeString(manageSpaceActivityName);
        dest.writeString(backupAgentName);
        dest.writeInt(descriptionRes);
        dest.writeInt(uiOptions);''')
body(P + 'ApplicationInfo.java', 'private ApplicationInfo(Parcel source)', '''
        super(source);
        taskAffinity = source.readString();
        permission = source.readString();
        processName = source.readString();
        className = source.readString();
        theme = source.readInt();
        // The top bits mean other things on KitKat (privileged, forward locked...)
        flags = (source.readInt() & 0x01ffffff) | FLAG_EXTRACT_NATIVE_LIBS | FLAG_USES_CLEARTEXT_TRAFFIC;
        source.readInt();  // MTK flags
        requiresSmallestWidthDp = source.readInt();
        compatibleWidthLimitDp = source.readInt();
        largestWidthLimitDp = source.readInt();
        sourceDir = source.readString();
        publicSourceDir = source.readString();
        nativeLibraryDir = source.readString();
        resourceDirs = source.readStringArray();
        seInfo = source.readString();
        sharedLibraryFiles = source.readStringArray();
        dataDir = source.readString();
        uid = source.readInt();
        targetSdkVersion = source.readInt();
        enabled = source.readInt() != 0;
        enabledSetting = source.readInt();
        installLocation = source.readInt();
        manageSpaceActivityName = source.readString();
        backupAgentName = source.readString();
        descriptionRes = source.readInt();
        uiOptions = source.readInt();
        // What KitKat does not know
        scanSourceDir = sourceDir;
        scanPublicSourceDir = publicSourceDir;
        nativeLibraryRootDir = nativeLibraryDir;
        primaryCpuAbi = "armeabi-v7a";
        deviceProtectedDataDir = dataDir;
        credentialProtectedDataDir = dataDir;
        minSdkVersion = Math.min(targetSdkVersion, 19);
        iconRes = icon;
        privateFlags = PRIVATE_FLAG_REQUEST_LEGACY_EXTERNAL_STORAGE
                | PRIVATE_FLAG_ACTIVITIES_RESIZE_MODE_UNRESIZEABLE;
        com.android.internal.compat10.KkSplits.fill(this);  // app bundles: parts KitKat does not know''')

body(P + 'ComponentInfo.java', 'public void writeToParcel(Parcel dest, int parcelableFlags)', '''
        super.writeToParcel(dest, parcelableFlags);
        applicationInfo.writeToParcel(dest, parcelableFlags);
        dest.writeString(processName);
        dest.writeInt(descriptionRes);
        dest.writeInt(enabled ? 1 : 0);
        dest.writeInt(exported ? 1 : 0);''')
body(P + 'ComponentInfo.java', 'protected ComponentInfo(Parcel source)', '''
        super(source);
        applicationInfo = ApplicationInfo.CREATOR.createFromParcel(source);
        processName = source.readString();
        descriptionRes = source.readInt();
        enabled = (source.readInt() != 0);
        exported = (source.readInt() != 0);''')

body(P + 'ActivityInfo.java', 'public void writeToParcel(Parcel dest, int parcelableFlags)', '''
        super.writeToParcel(dest, parcelableFlags);
        dest.writeInt(theme);
        dest.writeInt(launchMode);
        dest.writeString(permission);
        dest.writeString(taskAffinity);
        dest.writeString(targetActivity);
        dest.writeInt(flags);
        dest.writeInt(screenOrientation);
        dest.writeInt(configChanges);
        dest.writeInt(softInputMode);
        dest.writeInt(uiOptions);
        dest.writeString(parentActivityName);''')
body(P + 'ActivityInfo.java', 'private ActivityInfo(Parcel source)', '''
        super(source);
        theme = source.readInt();
        launchMode = source.readInt();
        permission = source.readString();
        taskAffinity = source.readString();
        targetActivity = source.readString();
        flags = source.readInt();
        screenOrientation = source.readInt();
        configChanges = source.readInt();
        softInputMode = source.readInt();
        uiOptions = source.readInt();
        parentActivityName = source.readString();''')

sub(P + 'ServiceInfo.java',
    ('        dest.writeInt(mForegroundServiceType);\n', ''),
    ('        mForegroundServiceType = source.readInt();\n', ''))
sub(P + 'ProviderInfo.java',
    ('        out.writeInt(forceUriPermissions ? 1 : 0);\n', ''),
    ('        forceUriPermissions = in.readInt() != 0;\n', ''))

body(P + 'PackageInfo.java', 'public void writeToParcel(Parcel dest, int parcelableFlags)', '''
        dest.writeString(packageName);
        dest.writeInt(versionCode);
        dest.writeString(versionName);
        dest.writeString(sharedUserId);
        dest.writeInt(0);  // MTK: theme package
        dest.writeInt(0);  // MTK: theme name
        dest.writeInt(sharedUserLabel);
        if (applicationInfo != null) {
            dest.writeInt(1);
            applicationInfo.writeToParcel(dest, parcelableFlags);
        } else {
            dest.writeInt(0);
        }
        dest.writeLong(firstInstallTime);
        dest.writeLong(lastUpdateTime);
        dest.writeIntArray(gids);
        dest.writeTypedArray(activities, parcelableFlags);
        dest.writeTypedArray(receivers, parcelableFlags);
        dest.writeTypedArray(services, parcelableFlags);
        dest.writeTypedArray(providers, parcelableFlags);
        dest.writeTypedArray(instrumentation, parcelableFlags);
        dest.writeTypedArray(permissions, parcelableFlags);
        dest.writeStringArray(requestedPermissions);
        dest.writeIntArray(requestedPermissionsFlags);
        dest.writeTypedArray(signatures, parcelableFlags);
        dest.writeTypedArray(configPreferences, parcelableFlags);
        dest.writeTypedArray(reqFeatures, parcelableFlags);
        dest.writeInt(installLocation);
        dest.writeInt(requiredForAllUsers ? 1 : 0);
        dest.writeString(restrictedAccountType);
        dest.writeString(requiredAccountType);''')
body(P + 'PackageInfo.java', 'private PackageInfo(Parcel source)', '''
        packageName = source.readString();
        versionCode = source.readInt();
        versionName = source.readString();
        sharedUserId = source.readString();
        source.readInt();  // MTK: theme package
        source.readInt();  // MTK: theme name
        sharedUserLabel = source.readInt();
        if (source.readInt() != 0) {
            applicationInfo = ApplicationInfo.CREATOR.createFromParcel(source);
            applicationInfo.setVersionCode(versionCode);
        }
        firstInstallTime = source.readLong();
        lastUpdateTime = source.readLong();
        gids = source.createIntArray();
        activities = source.createTypedArray(ActivityInfo.CREATOR);
        receivers = source.createTypedArray(ActivityInfo.CREATOR);
        services = source.createTypedArray(ServiceInfo.CREATOR);
        providers = source.createTypedArray(ProviderInfo.CREATOR);
        instrumentation = source.createTypedArray(InstrumentationInfo.CREATOR);
        permissions = source.createTypedArray(PermissionInfo.CREATOR);
        requestedPermissions = source.createStringArray();
        requestedPermissionsFlags = source.createIntArray();
        signatures = source.createTypedArray(Signature.CREATOR);
        configPreferences = source.createTypedArray(ConfigurationInfo.CREATOR);
        reqFeatures = source.createTypedArray(FeatureInfo.CREATOR);
        installLocation = source.readInt();
        requiredForAllUsers = source.readInt() != 0;
        restrictedAccountType = source.readString();
        requiredAccountType = source.readString();''')

sub(P + 'ResolveInfo.java',
    ('        dest.writeInt(targetUserId);\n', ''),
    ('''        dest.writeInt(noResourceId ? 1 : 0);
        dest.writeInt(iconResourceId);
        dest.writeInt(handleAllWebDataURI ? 1 : 0);
        dest.writeInt(isInstantAppAvailable ? 1 : 0);
''', ''),
    ('        targetUserId = source.readInt();\n', '        targetUserId = UserHandle.USER_CURRENT;  // compat10: KitKat format\n'),
    ('''        noResourceId = source.readInt() != 0;
        iconResourceId = source.readInt();
        handleAllWebDataURI = source.readInt() != 0;
        instantAppAvailable = isInstantAppAvailable = source.readInt() != 0;
''', '        iconResourceId = icon;\n'))
sub(P + 'PermissionInfo.java',
    ('        dest.writeString(backgroundPermission);\n', ''),
    ('        dest.writeInt(requestRes);\n', ''),
    ('        backgroundPermission = source.readString();\n', '        backgroundPermission = null;  // compat10: not in KitKat\'s format\n'),
    ('        requestRes = source.readInt();\n', ''))
sub(P + 'FeatureInfo.java',
    ('        dest.writeInt(version);\n', ''),
    ('        version = source.readInt();\n', ''))
body(P + 'InstrumentationInfo.java', 'public void writeToParcel(Parcel dest, int parcelableFlags)', '''
        super.writeToParcel(dest, parcelableFlags);
        dest.writeString(targetPackage);
        dest.writeString(sourceDir);
        dest.writeString(publicSourceDir);
        dest.writeString(dataDir);
        dest.writeString(nativeLibraryDir);
        dest.writeInt(handleProfiling ? 1 : 0);
        dest.writeInt(functionalTest ? 1 : 0);''')
body(P + 'InstrumentationInfo.java', 'private InstrumentationInfo(Parcel source)', '''
        super(source);
        targetPackage = source.readString();
        sourceDir = source.readString();
        publicSourceDir = source.readString();
        dataDir = source.readString();
        nativeLibraryDir = source.readString();
        handleProfiling = source.readInt() != 0;
        functionalTest = source.readInt() != 0;
        deviceProtectedDataDir = dataDir;
        credentialProtectedDataDir = dataDir;
        primaryCpuAbi = "armeabi-v7a";''')
sub(P + 'UserInfo.java',
    ('        dest.writeString(lastLoggedInFingerprint);\n', ''),
    ('''        dest.writeInt(profileGroupId);
        dest.writeInt(guestToRemove ? 1 : 0);
        dest.writeInt(restrictedProfileParentId);
        dest.writeInt(profileBadge);
''', ''),
    ('        lastLoggedInFingerprint = source.readString();\n', ''),
    ('''        profileGroupId = source.readInt();
        guestToRemove = source.readInt() != 0;
        restrictedProfileParentId = source.readInt();
        profileBadge = source.readInt();
''', '''        profileGroupId = NO_PROFILE_GROUP_ID;  // compat10: KitKat format
        restrictedProfileParentId = NO_PROFILE_GROUP_ID;
'''))

# android.content
C = J + 'content/'
sub(C + 'Intent.java',
    ('        out.writeString(mIdentifier);\n', ''),
    ('        out.writeInt(mContentUserHint);\n', ''),
    ('        mIdentifier = in.readString();\n', ''),
    ('        mContentUserHint = in.readInt();\n', ''))
sub(C + 'IntentFilter.java',
    ('''        dest.writeInt(getAutoVerify() ? 1 : 0);
        dest.writeInt(mInstantAppVisibility);
        dest.writeInt(mOrder);
''', ''),
    ('''        setAutoVerify(source.readInt() > 0);
        setVisibilityToInstantApp(source.readInt());
        mOrder = source.readInt();
''', ''))
sub(J + 'os/PatternMatcher.java',
    ('        dest.writeIntArray(mParsedPattern);\n', ''),
    ('        mParsedPattern = src.createIntArray();\n',
     '''        mParsedPattern = mType == PATTERN_ADVANCED_GLOB
                ? parseAndVerifyAdvancedPattern(mPattern) : null;  // compat10: KitKat format
'''))
sub(C + 'ClipData.java',
    ('            writeHtmlTextToParcel(item.mHtmlText, dest, flags);\n',
     '            dest.writeString(item.mHtmlText);  // compat10: KitKat format\n'),
    ('            String htmlText = readHtmlTextFromParcel(in);\n', '            String htmlText = in.readString();\n'))
sub(C + 'ClipDescription.java',
    ('''        dest.writeStringList(mMimeTypes);
        dest.writePersistableBundle(mExtras);
        dest.writeLong(mTimeStamp);
''', '''        // compat10: KitKat format
        dest.writeStringArray(mMimeTypes.toArray(new String[mMimeTypes.size()]));
'''),
    ('''        mMimeTypes = in.createStringArrayList();
        mExtras = in.readPersistableBundle();
        mTimeStamp = in.readLong();
''', '''        mMimeTypes = in.createStringArrayList();
        mTimeStamp = System.currentTimeMillis();
'''))
sub(C + 'ContentValues.java',
    ('''        parcel.writeInt(mMap.size());
        parcel.writeArrayMap(mMap);
''', '        parcel.writeMap(mMap);  // compat10: KitKat format\n'),
    ('''        mMap = new ArrayMap<>(in.readInt());
        in.readArrayMap(mMap, null);
''', '''        mMap = new ArrayMap<>();
        in.readMap(mMap, null);
'''))
sub(C + 'ContentProviderOperation.java',
    ('        mFailureAllowed = source.readInt() != 0;\n', '        mFailureAllowed = false;  // compat10: KitKat format\n'),
    ('        dest.writeInt(mFailureAllowed ? 1 : 0);\n', ''))
body(C + 'ContentProviderResult.java', 'public ContentProviderResult(Parcel source)', '''
        int type = source.readInt();
        if (type == 1) {
            count = source.readInt();
            uri = null;
        } else {
            count = null;
            uri = Uri.CREATOR.createFromParcel(source);
        }
        failure = null;''')
body(C + 'ContentProviderResult.java', 'public void writeToParcel(Parcel dest, int flags)', '''
        if (uri == null) {
            dest.writeInt(1);
            dest.writeInt(count != null ? count : 0);
        } else {
            dest.writeInt(2);
            uri.writeToParcel(dest, 0);
        }''')

body(C + 'res/Configuration.java', 'public void writeToParcel(Parcel dest, int flags)', '''
        dest.writeFloat(fontScale);
        dest.writeInt(mcc);
        dest.writeInt(mnc);
        final Locale first = locale != null || mLocaleList == null || mLocaleList.isEmpty()
                ? locale : mLocaleList.get(0);
        if (first == null) {
            dest.writeInt(0);
        } else {
            dest.writeInt(1);
            dest.writeString(first.getLanguage());
            dest.writeString(first.getCountry());
            dest.writeString(first.getVariant());
        }
        dest.writeInt(userSetLocale ? 1 : 0);
        dest.writeInt(touchscreen);
        dest.writeInt(keyboard);
        dest.writeInt(keyboardHidden);
        dest.writeInt(hardKeyboardHidden);
        dest.writeInt(navigation);
        dest.writeInt(navigationHidden);
        dest.writeInt(orientation);
        dest.writeInt(screenLayout);
        dest.writeInt(uiMode);
        dest.writeInt(screenWidthDp);
        dest.writeInt(screenHeightDp);
        dest.writeInt(smallestScreenWidthDp);
        dest.writeInt(densityDpi);
        dest.writeInt(compatScreenWidthDp);
        dest.writeInt(compatScreenHeightDp);
        dest.writeInt(compatSmallestScreenWidthDp);
        dest.writeInt(seq);
        dest.writeInt(0);  // MTK: locale set by the SIM
        dest.writeString(mKitkatSkin);''')
body(C + 'res/Configuration.java', 'public void readFromParcel(Parcel source)', '''
        fontScale = source.readFloat();
        mcc = source.readInt();
        mnc = source.readInt();
        if (source.readInt() != 0) {
            locale = new Locale(source.readString(), source.readString(), source.readString());
            mLocaleList = new LocaleList(locale);
        } else {
            locale = null;
            mLocaleList = LocaleList.getEmptyLocaleList();
        }
        userSetLocale = source.readInt() == 1;
        touchscreen = source.readInt();
        keyboard = source.readInt();
        keyboardHidden = source.readInt();
        hardKeyboardHidden = source.readInt();
        navigation = source.readInt();
        navigationHidden = source.readInt();
        orientation = source.readInt();
        screenLayout = source.readInt();
        uiMode = source.readInt();
        screenWidthDp = source.readInt();
        screenHeightDp = source.readInt();
        smallestScreenWidthDp = source.readInt();
        densityDpi = source.readInt();
        compatScreenWidthDp = source.readInt();
        compatScreenHeightDp = source.readInt();
        compatSmallestScreenWidthDp = source.readInt();
        seq = source.readInt();
        source.readInt();  // MTK: locale set by the SIM
        mKitkatSkin = source.readString();
        // What KitKat does not know
        colorMode = COLOR_MODE_WIDE_COLOR_GAMUT_NO | COLOR_MODE_HDR_NO;
        windowConfiguration.setToDefaults();
        windowConfiguration.setWindowingMode(WindowConfiguration.WINDOWING_MODE_FULLSCREEN);
        assetsSeq = ASSETS_SEQ_UNDEFINED;''')
sub(C + 'res/Configuration.java',
    ('    private LocaleList mLocaleList;\n', '''    private LocaleList mLocaleList;

    // compat10: MTK's theme package, part of KitKat's format
    private String mKitkatSkin = "/system/framework/framework-res.apk";
'''))

# android.app
sub(J + 'app/ActivityManager.java',
    ('''            dest.writeInt(processState);
            dest.writeInt(isFocused ? 1 : 0);
            dest.writeLong(lastActivityTime);
''', ''),
    ('''            processState = source.readInt();
            isFocused = source.readInt() != 0;
            lastActivityTime = source.readLong();
''', '''            isFocused = importance == IMPORTANCE_FOREGROUND;  // compat10: KitKat format
'''))
body(J + 'app/ActivityManager.java', '''        public void readFromParcel(Parcel source) {
            id = source.readInt();
            super.readFromParcel(source);''', '''
            id = source.readInt();
            taskId = id;
            baseActivity = ComponentName.readFromParcel(source);
            topActivity = ComponentName.readFromParcel(source);
            if (source.readInt() != 0) Bitmap.CREATOR.createFromParcel(source);
            description = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(source);
            numActivities = source.readInt();
            numRunning = source.readInt();
            isRunning = numRunning > 0;
            baseIntent = new Intent().setComponent(baseActivity);''')
body(J + 'app/ActivityManager.java', '''        public void readFromParcel(Parcel source) {
            id = source.readInt();
            persistentId = source.readInt();
            super.readFromParcel(source);''', '''
            id = source.readInt();
            persistentId = source.readInt();
            taskId = id;
            baseIntent = source.readInt() != 0 ? Intent.CREATOR.createFromParcel(source) : new Intent();
            origActivity = ComponentName.readFromParcel(source);
            description = android.text.TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(source);
            stackId = source.readInt();
            baseActivity = baseIntent.getComponent();''')

# android.os, android.accounts
sub(J + 'os/ParcelFileDescriptor.java',
    ('''            if (mCommFd != null) {
                out.writeInt(1);
                out.writeFileDescriptor(mFd);
                out.writeFileDescriptor(mCommFd);
            } else {
                out.writeInt(0);
                out.writeFileDescriptor(mFd);
            }
''', '''            out.writeFileDescriptor(mFd);  // compat10: KitKat order
            if (mCommFd != null) {
                out.writeInt(1);
                out.writeFileDescriptor(mCommFd);
            } else {
                out.writeInt(0);
            }
'''),
    ('''            int hasCommChannel = in.readInt();
            final FileDescriptor fd = in.readRawFileDescriptor();
''', '''            final FileDescriptor fd = in.readRawFileDescriptor();
            int hasCommChannel = in.readInt();
'''))
sub(J + 'os/Message.java',
    ('''        dest.writeInt(sendingUid);
        dest.writeInt(workSourceUid);
''', ''),
    ('''        sendingUid = source.readInt();
        workSourceUid = source.readInt();
''', ''))
# KitKat Google service take message by its own class, not IMessenger (push registration of app)
# client library in app know this, but from SDK 21 it use Messenger of system
sub(J + 'os/Messenger.java', ('''    public void send(Message message) throws RemoteException {
        mTarget.send(message);
    }
''', '''    public void send(Message message) throws RemoteException {
        if (isCompat()) {
            final Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(COMPAT);
                data.writeInt(1);
                message.writeToParcel(data, 0);
                mTarget.asBinder().transact(IBinder.FIRST_CALL_TRANSACTION, data, null, IBinder.FLAG_ONEWAY);
            } finally {
                data.recycle();
            }
            return;
        }
        mTarget.send(message);
    }

    // compat10
    private static final String COMPAT = "com.google.android.gms.iid.IMessengerCompat";
    private Boolean mCompat;

    private boolean isCompat() throws RemoteException {
        if (mCompat == null) {
            final IBinder target = mTarget.asBinder();
            mCompat = target instanceof BinderProxy && COMPAT.equals(target.getInterfaceDescriptor());
        }
        return mCompat;
    }
'''))
body(J + 'accounts/Account.java', 'public Account(Parcel in)', '''
        this.name = in.readString();
        this.type = in.readString();
        if (TextUtils.isEmpty(name)) {
            throw new android.os.BadParcelableException("the name must not be empty: " + name);
        }
        if (TextUtils.isEmpty(type)) {
            throw new android.os.BadParcelableException("the type must not be empty: " + type);
        }
        this.accessId = null;''')
sub(J + 'accounts/Account.java', ('        dest.writeString(accessId);\n', ''))
s = read(J + 'os/Debug.java')
for f in ('dalvikRss', 'dalvikSwappedOutPss', 'nativeRss', 'nativeSwappedOutPss', 'otherRss', 'otherSwappedOutPss'):
    for line in ('            dest.writeInt(%s);\n' % f, '            %s = source.readInt();\n' % f):
        assert s.count(line) == 1, line
        s = s.replace(line, '')
for line in ('            dest.writeInt(hasSwappedOutPss ? 1 : 0);\n', '            hasSwappedOutPss = source.readInt() != 0;\n'):
    assert s.count(line) == 1, line
    s = s.replace(line, '')
a, b = '            otherStats = source.createIntArray();\n', '            dest.writeIntArray(otherStats);\n'
assert s.count(a) == 1 and s.count(b) == 1
# KitKat count other kinds of "other" memory. drop details, total stay
s = s.replace(a, '''            source.createIntArray();
            java.util.Arrays.fill(otherStats, 0);
''')
write(J + 'os/Debug.java', s)

# android.view
V = J + 'view/'
body(V + 'WindowManager.java', 'public void writeToParcel(Parcel out, int parcelableFlags)',
     '            com.android.internal.compat10.KkWindow.writeLayoutParams(this, getTitle(), out, parcelableFlags);')
body(V + 'WindowManager.java', 'public final void setSurfaceInsets(View view, boolean manual, boolean preservePrevious)', '''
            // KitKat's surfaces are exactly as large as the window: no room for shadows around it
            surfaceInsets.set(0, 0, 0, 0);
            hasManualSurfaceInsets = manual;
            preservePreviousSurfaceInsets = preservePrevious;''')
body(V + 'DisplayInfo.java', 'public void readFromParcel(Parcel source)', '''
        layerStack = source.readInt();
        flags = source.readInt();
        type = source.readInt();
        source.readString();  // address: another type on Android 10
        name = source.readString();
        appWidth = source.readInt();
        appHeight = source.readInt();
        smallestNominalAppWidth = source.readInt();
        smallestNominalAppHeight = source.readInt();
        largestNominalAppWidth = source.readInt();
        largestNominalAppHeight = source.readInt();
        logicalWidth = source.readInt();
        logicalHeight = source.readInt();
        overscanLeft = source.readInt();
        overscanTop = source.readInt();
        overscanRight = source.readInt();
        overscanBottom = source.readInt();
        rotation = source.readInt();
        final float refreshRate = source.readFloat();
        logicalDensityDpi = source.readInt();
        physicalXDpi = source.readFloat();
        physicalYDpi = source.readFloat();
        ownerUid = source.readInt();
        ownerPackageName = source.readString();
        // What KitKat does not know
        displayId = layerStack;
        uniqueId = "local:" + layerStack;
        final boolean turned = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270;
        modeId = defaultModeId = 1;
        supportedModes = new Display.Mode[] {new Display.Mode(1, turned ? logicalHeight : logicalWidth,
                turned ? logicalWidth : logicalHeight, refreshRate)};
        colorMode = Display.COLOR_MODE_DEFAULT;
        supportedColorModes = new int[] {Display.COLOR_MODE_DEFAULT};
        presentationDeadlineNanos = (long) (1000000000L / Math.max(refreshRate, 1f)) - 1000000;
        state = Display.STATE_ON;''')
body(V + 'DisplayInfo.java', 'public void writeToParcel(Parcel dest, int flags)', '''
        dest.writeInt(layerStack);
        dest.writeInt(this.flags);
        dest.writeInt(type);
        dest.writeString(null);
        dest.writeString(name);
        dest.writeInt(appWidth);
        dest.writeInt(appHeight);
        dest.writeInt(smallestNominalAppWidth);
        dest.writeInt(smallestNominalAppHeight);
        dest.writeInt(largestNominalAppWidth);
        dest.writeInt(largestNominalAppHeight);
        dest.writeInt(logicalWidth);
        dest.writeInt(logicalHeight);
        dest.writeInt(overscanLeft);
        dest.writeInt(overscanTop);
        dest.writeInt(overscanRight);
        dest.writeInt(overscanBottom);
        dest.writeInt(rotation);
        dest.writeFloat(getMode().getRefreshRate());
        dest.writeInt(logicalDensityDpi);
        dest.writeFloat(physicalXDpi);
        dest.writeFloat(physicalYDpi);
        dest.writeInt(ownerUid);
        dest.writeString(ownerPackageName);''')
sub(V + 'KeyEvent.java',
    ('        out.writeInt(mDisplayId);\n', ''),
    ('        out.writeString(mCharacters);\n', ''),
    ('        mCharacters = in.readString();\n', ''),
    ('        mDisplayId = in.readInt();\n', '        mDisplayId = Display.DEFAULT_DISPLAY;  // compat10: KitKat format\n'))
sub(V + 'InputDevice.java',
    ('        out.writeInt(mHasMicrophone ? 1 : 0);\n', ''),
    ('        out.writeInt(numRanges);\n', ''),
    ('''            out.writeFloat(range.mResolution);
        }
''', '''            out.writeFloat(range.mResolution);
        }
        out.writeInt(-1);  // compat10: KitKat format
'''),
    ('        mHasMicrophone = in.readInt() != 0;\n', '        mHasMicrophone = false;\n'),
    ('''        int numRanges = in.readInt();
        if (numRanges > MAX_RANGES) {
            numRanges = MAX_RANGES;
        }

        for (int i = 0; i < numRanges; i++) {
            addMotionRange(in.readInt(), in.readInt(), in.readFloat(), in.readFloat(),
                    in.readFloat(), in.readFloat(), in.readFloat());
        }
''', '''        for (;;) {  // compat10: KitKat format
            final int axis = in.readInt();
            if (axis < 0) break;
            addMotionRange(axis, in.readInt(), in.readFloat(), in.readFloat(), in.readFloat(),
                    in.readFloat(), in.readFloat());
        }
'''))
sub(V + 'Surface.java',
    ('            mIsSingleBuffered = source.readInt() != 0;\n', '            mIsSingleBuffered = false;  // compat10: KitKat format\n'),
    ('            dest.writeInt(mIsSingleBuffered ? 1 : 0);\n', ''))

# content providers
sub(C + 'ContentProviderNative.java',
    ('                    Bundle queryArgs = data.readBundle();\n', '''                    // compat10: KitKat sends the selection and sort order one by one
                    final String selection = data.readString();
                    final int argCount = data.readInt();
                    String[] selectionArgs = null;
                    if (argCount > 0) {
                        selectionArgs = new String[argCount];
                        for (int i = 0; i < argCount; i++) {
                            selectionArgs[i] = data.readString();
                        }
                    }
                    Bundle queryArgs = ContentResolver.createSqlQueryBundle(
                            selection, selectionArgs, data.readString());
'''),
    ('''            data.writeBundle(queryArgs);
            data.writeStrongBinder(adaptor.getObserver().asBinder());
''', '''            // compat10: KitKat expects the selection and sort order one by one
            data.writeString(queryArgs == null ? null
                    : queryArgs.getString(ContentResolver.QUERY_ARG_SQL_SELECTION));
            final String[] selectionArgs = queryArgs == null ? null
                    : queryArgs.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS);
            data.writeInt(selectionArgs == null ? 0 : selectionArgs.length);
            for (int i = 0; selectionArgs != null && i < selectionArgs.length; i++) {
                data.writeString(selectionArgs[i]);
            }
            String sortOrder = queryArgs == null ? null
                    : queryArgs.getString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER);
            if (sortOrder == null && queryArgs != null
                    && queryArgs.containsKey(ContentResolver.QUERY_ARG_SORT_COLUMNS)) {
                sortOrder = ContentResolver.createSqlSortClause(queryArgs);
            }
            data.writeString(sortOrder);
            data.writeStrongBinder(adaptor.getObserver().asBinder());
'''),
    ('''                    String callingPkg = data.readString();
                    String authority = data.readString();
                    final int numOperations = data.readInt();
''', '''                    String callingPkg = data.readString();
                    String authority = null;  // compat10: not in KitKat's format
                    final int numOperations = data.readInt();
'''),
    ('''                    String callingPkg = data.readString();
                    String authority = data.readString();
                    String method = data.readString();
''', '''                    String callingPkg = data.readString();
                    String authority = null;  // compat10: not in KitKat's format
                    String method = data.readString();
'''),
    ('''            data.writeString(callingPkg);
            data.writeString(authority);
            data.writeInt(operations.size());
''', '''            data.writeString(callingPkg);
            data.writeInt(operations.size());
'''),
    ('''            data.writeString(callingPkg);
            data.writeString(authority);
            data.writeString(method);
''', '''            data.writeString(callingPkg);
            data.writeString(method);
'''))
s = read(C + 'ContentProvider.java')
a = '            validateIncomingAuthority(authority);\n'
assert s.count(a) == 2, s.count(a)
write(C + 'ContentProvider.java',
      s.replace(a, '            if (authority != null) validateIncomingAuthority(authority);  // compat10: KitKat sends none\n'))

# styled text: skip span that KitKat read different
sub(J + 'text/TextUtils.java',
    ('''                    final int spanTypeId = ps.getSpanTypeIdInternal();
''', '''                    final int spanTypeId = ps.getSpanTypeIdInternal();
                    // compat10: bullets, quotes, fonts and newer styles have another format on KitKat
                    if (spanTypeId == BULLET_SPAN || spanTypeId == QUOTE_SPAN || spanTypeId == TYPEFACE_SPAN
                            || spanTypeId > ABSOLUTE_SIZE_SPAN) {
                        continue;
                    }
'''))

# keyboard
I = V + 'inputmethod/'
sub(I + 'EditorInfo.java',
    ('''        if (hintLocales != null) {
            hintLocales.writeToParcel(dest, flags);
        } else {
            LocaleList.getEmptyLocaleList().writeToParcel(dest, flags);
        }
        dest.writeStringArray(contentMimeTypes);
        UserHandle.writeToParcel(targetInputMethodUser, dest);
''', ''),
    ('''                    LocaleList hintLocales = LocaleList.CREATOR.createFromParcel(source);
                    res.hintLocales = hintLocales.isEmpty() ? null : hintLocales;
                    res.contentMimeTypes = source.readStringArray();
                    res.targetInputMethodUser = UserHandle.readFromParcel(source);
''', ''))
sub(I + 'ExtractedText.java',
    ('        TextUtils.writeToParcel(hint, dest, flags);\n', ''),
    ('                    res.hint = TextUtils.CHAR_SEQUENCE_CREATOR.createFromParcel(source);\n', ''))
sub(I + 'InputMethodInfo.java',
    ('        mIsVrOnly = source.readBoolean();\n', '        mIsVrOnly = false;  // compat10: KitKat format\n'),
    ('        mSubtypes = new InputMethodSubtypeArray(source);\n',
     '        mSubtypes = new InputMethodSubtypeArray(source.createTypedArrayList(InputMethodSubtype.CREATOR));\n'),
    ('        dest.writeBoolean(mIsVrOnly);\n', ''),
    ('        mSubtypes.writeToParcel(dest);\n', '''        final ArrayList<InputMethodSubtype> subtypes = new ArrayList<>();
        for (int i = 0; i < mSubtypes.getCount(); i++) subtypes.add(mSubtypes.get(i));
        dest.writeTypedList(subtypes);
'''))
sub(I + 'InputMethodSubtype.java',
    ('''        s = source.readString();
        mSubtypeLanguageTag = s != null ? s : LANGUAGE_TAG_NONE;
''', '        mSubtypeLanguageTag = LANGUAGE_TAG_NONE;  // compat10: KitKat format\n'),
    ('        dest.writeString(mSubtypeLanguageTag);\n', ''))
sub(J + 'text/style/SuggestionSpan.java',
    ('        mLanguageTag = src.readString();\n', '''        src.readString();  // compat10: KitKat has a class and a package to notify here
        src.readString();
        mLanguageTag = mLocaleStringForCompatibility == null ? ""
                : mLocaleStringForCompatibility.replace('_', '-');
'''),
    ('        dest.writeString(mLanguageTag);\n', '        dest.writeString("");\n        dest.writeString("");\n'))
# location
L = 'frameworks/base/location/java/android/location/'
body(L + 'Location.java', 'public void writeToParcel(Parcel parcel, int flags) ', '''
        parcel.writeString(mProvider);
        parcel.writeLong(mTime);
        parcel.writeLong(mElapsedRealtimeNanos);
        parcel.writeDouble(mLatitude);
        parcel.writeDouble(mLongitude);
        parcel.writeInt(hasAltitude() ? 1 : 0);
        parcel.writeDouble(mAltitude);
        parcel.writeInt(hasSpeed() ? 1 : 0);
        parcel.writeFloat(mSpeed);
        parcel.writeInt(hasBearing() ? 1 : 0);
        parcel.writeFloat(mBearing);
        parcel.writeInt(hasAccuracy() ? 1 : 0);
        parcel.writeFloat(mHorizontalAccuracyMeters);
        parcel.writeBundle(mExtras);
        parcel.writeInt(isFromMockProvider() ? 1 : 0);''')
body(L + 'Location.java', 'public Location createFromParcel(Parcel in) ', '''
            Location l = new Location(in.readString());
            l.mTime = in.readLong();
            l.mElapsedRealtimeNanos = in.readLong();
            l.mLatitude = in.readDouble();
            l.mLongitude = in.readDouble();
            int fields = in.readInt() != 0 ? HAS_ALTITUDE_MASK : 0;
            l.mAltitude = in.readDouble();
            if (in.readInt() != 0) fields |= HAS_SPEED_MASK;
            l.mSpeed = in.readFloat();
            if (in.readInt() != 0) fields |= HAS_BEARING_MASK;
            l.mBearing = in.readFloat();
            if (in.readInt() != 0) fields |= HAS_HORIZONTAL_ACCURACY_MASK;
            l.mHorizontalAccuracyMeters = in.readFloat();
            l.mExtras = Bundle.setDefusable(in.readBundle(), true);
            if (in.readInt() != 0) fields |= HAS_MOCK_PROVIDER_MASK;
            l.mFieldsMask = fields;
            return l;''')
sub(L + 'LocationRequest.java',
    ('                    request.setLowPowerMode(in.readInt() != 0);\n', ''),
    ('                    request.setLocationSettingsIgnored(in.readInt() != 0);\n', ''),
    ('        parcel.writeInt(mLowPowerMode ? 1 : 0);\n', ''),
    ('        parcel.writeInt(mLocationSettingsIgnored ? 1 : 0);\n', ''))
# android.net
N = J + 'net/'
sub(N + 'NetworkInfo.java',
    ('        if (!ConnectivityManager.isNetworkTypeValid(type)',
     '        if (type < 0  // compat10: MTK has more types; KkConnectivity hides them\n'),
    ('            dest.writeInt(mIsRoaming ? 1 : 0);\n',
     '            dest.writeInt(mIsRoaming ? 1 : 0);\n            dest.writeInt(0);  // compat10: provisioning network\n'),
    ('            dest.writeString(mExtraInfo);\n',
     '            dest.writeString(mExtraInfo);\n            dest.writeInt(-1);  // compat10: MTK SIM\n'),
    ('            netInfo.mIsRoaming = in.readInt() != 0;\n',
     '            netInfo.mIsRoaming = in.readInt() != 0;\n            in.readInt();  // compat10\n'),
    ('            netInfo.mExtraInfo = in.readString();\n',
     '            netInfo.mExtraInfo = in.readString();\n            in.readInt();  // compat10\n'))
body(N + 'LinkAddress.java', 'public void writeToParcel(Parcel dest, int flags)', '''
        dest.writeByte((byte) 1);
        dest.writeByteArray(address.getAddress());
        dest.writeInt(prefixLength);
''')
body(N + 'LinkAddress.java', 'public LinkAddress createFromParcel(Parcel in)', '''
                InetAddress address = null;
                int prefixLength = 0;
                if (in.readByte() == 1) {
                    try {
                        address = InetAddress.getByAddress(in.createByteArray());
                    } catch (UnknownHostException e) { }
                    prefixLength = in.readInt();
                }
                return address != null ? new LinkAddress(address, prefixLength) : null;
''')
body(N + 'RouteInfo.java', 'public void writeToParcel(Parcel dest, int flags)', '''
        dest.writeByte((byte) (mDestination != null ? 1 : 0));
        if (mDestination != null) {
            dest.writeByteArray(mDestination.getAddress().getAddress());
            dest.writeInt(mDestination.getPrefixLength());
        }
        dest.writeByte((byte) (mGateway != null ? 1 : 0));
        if (mGateway != null) dest.writeByteArray(mGateway.getAddress());
        dest.writeString(mInterface);
''')
body(N + 'RouteInfo.java', 'public RouteInfo createFromParcel(Parcel in)', '''
            IpPrefix dest = null;
            InetAddress gateway = null;
            try {
                if (in.readByte() == 1) {
                    final InetAddress a = InetAddress.getByAddress(in.createByteArray());
                    dest = new IpPrefix(a, in.readInt());
                }
                if (in.readByte() == 1) gateway = InetAddress.getByAddress(in.createByteArray());
            } catch (UnknownHostException e) { }
            final String iface = in.readString();
            return dest != null || gateway != null ? new RouteInfo(dest, gateway, iface) : null;
''')
sub(N + 'ProxyInfo.java',
    ('            mPacFileUrl.writeToParcel(dest, 0);\n', '            dest.writeString(mPacFileUrl.toString());  // compat10\n'),
    ('                    Uri url = Uri.CREATOR.createFromParcel(in);\n',
     '                    Uri url = Uri.parse(in.readString());  // compat10\n'))
body(N + 'LinkProperties.java', 'public void writeToParcel(Parcel dest, int flags)', '''
        dest.writeString(getInterfaceName());
        dest.writeInt(mLinkAddresses.size());
        for (LinkAddress linkAddress : mLinkAddresses) dest.writeParcelable(linkAddress, flags);
        dest.writeInt(mDnses.size());
        for (InetAddress d : mDnses) dest.writeByteArray(d.getAddress());
        dest.writeString(mDomains);
        dest.writeInt(mMtu);
        dest.writeInt(mRoutes.size());
        for (RouteInfo route : mRoutes) dest.writeParcelable(route, flags);
        dest.writeByte((byte) (mHttpProxy != null ? 1 : 0));
        if (mHttpProxy != null) {
            dest.writeString("android.net.ProxyProperties");  // the class has another name on KitKat
            mHttpProxy.writeToParcel(dest, flags);
        }
        dest.writeList(new ArrayList<>(mStackedLinks.values()));
''')
body(N + 'LinkProperties.java', 'public LinkProperties createFromParcel(Parcel in)', '''
                final LinkProperties p = new LinkProperties();
                final String iface = in.readString();
                if (iface != null) p.setInterfaceName(iface);
                for (int n = in.readInt(); n > 0; n--) {
                    final LinkAddress a = in.readParcelable(null);
                    if (a != null) p.addLinkAddress(a);
                }
                for (int n = in.readInt(); n > 0; n--) {
                    try {
                        p.addDnsServer(InetAddress.getByAddress(in.createByteArray()));
                    } catch (UnknownHostException e) { }
                }
                p.setDomains(in.readString());
                p.setMtu(in.readInt());
                for (int n = in.readInt(); n > 0; n--) {
                    final RouteInfo r = in.readParcelable(null);
                    if (r != null) p.addRoute(r);
                }
                if (in.readByte() == 1 && in.readString() != null) {
                    p.setHttpProxy(ProxyInfo.CREATOR.createFromParcel(in));
                }
                final ArrayList<LinkProperties> stacked = new ArrayList<>();
                in.readList(stacked, LinkProperties.class.getClassLoader());
                for (LinkProperties l : stacked) p.addStackedLink(l);
                return p;
''')
# android.net.wifi
W = 'frameworks/base/wifi/java/android/net/wifi/'
sub(W + 'WifiSsid.java',
    ('        dest.writeByteArray(octets.toByteArray());\n',
     '        dest.writeByteArray(octets.toByteArray());\n        dest.writeString(toString());  // compat10\n'),
    ('                ssid.octets.write(b, 0, length);\n                return ssid;\n',
     '                ssid.octets.write(b, 0, length);\n                in.readString();  // compat10: the same as text\n'
     '                return ssid;\n'))
body(W + 'WifiInfo.java', 'public void writeToParcel(Parcel dest, int flags)', '''
        dest.writeInt(mNetworkId);
        dest.writeInt(mRssi);
        dest.writeInt(mLinkSpeed);
        dest.writeByte((byte) (mIpAddress != null ? 1 : 0));
        if (mIpAddress != null) dest.writeByteArray(mIpAddress.getAddress());
        dest.writeInt(mWifiSsid != null ? 1 : 0);
        if (mWifiSsid != null) mWifiSsid.writeToParcel(dest, flags);
        dest.writeString(mBSSID);
        dest.writeString(mMacAddress);
        dest.writeInt(mMeteredHint ? 1 : 0);
        mSupplicantState.writeToParcel(dest, flags);
''')
body(W + 'WifiInfo.java', 'public WifiInfo createFromParcel(Parcel in)', '''
                final WifiInfo info = new WifiInfo();
                info.setNetworkId(in.readInt());
                info.setRssi(in.readInt());
                info.setLinkSpeed(in.readInt());
                if (in.readByte() == 1) {
                    try {
                        info.setInetAddress(InetAddress.getByAddress(in.createByteArray()));
                    } catch (UnknownHostException e) { }
                }
                if (in.readInt() == 1) info.mWifiSsid = WifiSsid.CREATOR.createFromParcel(in);
                info.mBSSID = in.readString();
                info.mMacAddress = in.readString();
                info.mMeteredHint = in.readInt() != 0;
                info.mSupplicantState = SupplicantState.CREATOR.createFromParcel(in);
                return info;
''')
body(W + 'ScanResult.java', 'public void writeToParcel(Parcel dest, int flags)', '''
        dest.writeInt(wifiSsid != null ? 1 : 0);
        if (wifiSsid != null) wifiSsid.writeToParcel(dest, flags);
        dest.writeString(BSSID);
        dest.writeString(capabilities);
        dest.writeInt(level);
        dest.writeInt(frequency);
        dest.writeLong(timestamp);
        dest.writeInt(distanceCm);
        dest.writeInt(distanceSdCm);
''')
body(W + 'ScanResult.java', 'public ScanResult createFromParcel(Parcel in)', '''
                final WifiSsid ssid = in.readInt() == 1 ? WifiSsid.CREATOR.createFromParcel(in) : null;
                return new ScanResult(ssid, ssid != null ? ssid.toString() : "", in.readString(), 0, -1,
                        in.readString(), in.readInt(), in.readInt(), in.readLong(), in.readInt(), in.readInt(),
                        CHANNEL_WIDTH_20MHZ, 0, 0, false);
''')
for e in errors:
    print('NO MATCH %s (%d):\n%s' % e)
assert not errors
print('wire formats patched')
