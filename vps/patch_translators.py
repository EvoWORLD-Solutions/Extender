#!/usr/bin/env python3
"""compat10: connect KitKat translators (com.android.internal.compat10) to Android 10 framework
reapply_zygote.sh run this in ~/aosp10 after patch_zygote.py and patch_wire.py"""

B = 'frameworks/base/core/'


def read(path):
    return open(path, encoding='utf-8').read()


def write(path, s):
    open(path, 'w', encoding='utf-8').write(s)


def sub(path, *pairs):
    s = read(path)
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    write(path, s)


def function(path, start, end, new):
    """replace everything from start to end, end is not included"""
    s = read(path)
    assert s.count(start) == 1, (path, start)
    i = s.index(start)
    write(path, s[:i] + new + s[s.index(end, i):])


# KitKat service behind Android 10 name, with its translator
sub(B + 'java/android/os/ServiceManager.java',
    ('''    // compat10: services with a translator to KitKat's version
    private static final ArraySet<String> sTranslated = new ArraySet<>();
''', ''),
    ('''    private static boolean isTranslated(String name) {
        if (sTranslated.contains(name) || (name != null && name.startsWith("compat10."))) return true;
        synchronized (sReported) {
            if (sReported.add(name)) Log.w(TAG, "compat10: no translator for service " + name);
        }
        return false;
    }
''', '''    /** compat10: KitKat's service with its translator, or null if it has none. */
    private static IBinder translated(String name, boolean wait) throws RemoteException {
        final boolean own = name != null && name.startsWith("compat10.");
        final String source = own ? name : com.android.internal.compat10.KkServices.source(name);
        if (source == null) {
            synchronized (sReported) {
                if (sReported.add(name)) Log.w(TAG, "compat10: no translator for service " + name);
            }
            return null;
        }
        final IBinder b = wait ? rawGetService(source) : getIServiceManager().checkService(source);
        return own ? Binder.allowBlocking(b) : com.android.internal.compat10.KkServices.wrap(name, b);
    }
'''),
    ('''                if (!isTranslated(name)) return null;
                return Binder.allowBlocking(rawGetService(name));
''', '''                return translated(name, true);
'''),
    ('''                if (!isTranslated(name)) return null;
                return Binder.allowBlocking(getIServiceManager().checkService(name));
''', '''                return translated(name, false);
'''))

# window surface: KitKat return buffer queue itself
sub(B + 'java/android/view/SurfaceControl.java',
    ('    private static native long nativeReadFromParcel(Parcel in);\n',
     '    private static native long nativeReadFromParcel(Parcel in);\n'
     '    private static native long nativeReadFromKitKat(Parcel in);  // compat10\n'),
    ('''    public void readFromParcel(Parcel in) {
        if (in == null) {
''', '''    /** compat10: takes over a KitKat Surface (name and buffer queue). Not valid if KitKat sent no queue. */
    public void readFromKitKat(Parcel in, int width, int height) {
        mName = in.readString();
        mWidth = width;
        mHeight = height;
        assignNativeObject(nativeReadFromKitKat(in));
    }

    public void readFromParcel(Parcel in) {
        if (in == null) {
'''))
sub(B + 'jni/android_view_SurfaceControl.cpp',
    ('static jlong nativeCopyFromSurfaceControl(JNIEnv* env, jclass clazz, jlong surfaceControlNativeObj) {\n',
     '''// compat10: KitKat's window manager sends the buffer queue and keeps the layer to itself
static jlong nativeReadFromKitKat(JNIEnv* env, jclass clazz, jobject parcelObj) {
    Parcel* parcel = parcelForJavaObject(env, parcelObj);
    if (parcel == NULL) {
        doThrowNPE(env);
        return 0;
    }
    sp<IGraphicBufferProducer> producer = interface_cast<IGraphicBufferProducer>(parcel->readStrongBinder());
    if (producer == nullptr) return 0;
    sp<SurfaceControl> surface = new SurfaceControl(nullptr, nullptr, producer, false /* owned */);
    surface->incStrong((void *)nativeCreate);
    return reinterpret_cast<jlong>(surface.get());
}

static jlong nativeCopyFromSurfaceControl(JNIEnv* env, jclass clazz, jlong surfaceControlNativeObj) {
'''),
    ('    {"nativeCopyFromSurfaceControl", "(J)J" ,\n',
     '''    {"nativeReadFromKitKat", "(Landroid/os/Parcel;)J",
            (void*)nativeReadFromKitKat },
    {"nativeCopyFromSurfaceControl", "(J)J" ,
'''))

# SurfaceView: on KitKat only window manager can create layer for app
import os
sub(B + 'java/android/view/SurfaceView.java',
    ('''    /** @hide */
    protected void updateSurface() {
''', read(os.path.expanduser('~/SurfaceView_kitkat.java')) + '''    /** @hide */
    protected void updateSurface() {
        if (KITKAT) {  // compat10
            updateKitKatSurface(false, false);
            return;
        }
'''),
    ('    private static final boolean DEBUG = false;\n', '''    private static final boolean DEBUG = false;
    private static final boolean KITKAT = true;  // compat10
'''),
    ('''        if (mSurfaceControl != null) {
            mSurfaceControl.remove();
        }
        mSurfaceControl = null;

        mHaveFrame = false;
''', '''        if (mSurfaceControl != null) {
            mSurfaceControl.remove();
        }
        mSurfaceControl = null;
        if (mKitKatWindow != null) {  // compat10
            mKitKatWindow.remove();
            mKitKatWindow = null;
        }

        mHaveFrame = false;
'''),
    ('''            if (mSurfaceControl != null) {
                updateSurface();
            }
''', '''            if (mSurfaceControl != null || mKitKatWindow != null) {
                updateSurface();
            }
'''))

# layer made by app (ASurfaceControl): app process draw it, see kk_surface_control.cpp
sub('frameworks/base/native/android/Android.bp',
    ('        "surface_control.cpp",\n', '        "kk_surface_control.cpp",  // compat10\n'),
    ('        "libhwui",\n', '        "libhwui",\n        "libEGL",\n        "libGLESv2",\n'))

# region: Skia still has the format that KitKat send
sub(B + 'jni/android/graphics/Region.cpp',
    ('''    std::vector<int32_t> rects;
    p->readInt32Vector(&rects);

    if ((rects.size() % 4) != 0) {
        return 0;
    }

    SkRegion* region = new SkRegion;
    for (size_t x = 0; x + 4 <= rects.size(); x += 4) {
        region->op(rects[x], rects[x+1], rects[x+2], rects[x+3], SkRegion::kUnion_Op);
    }
''', '''    // compat10: KitKat format
    const int32_t size = p->readInt32();
    const void* data = size > 0 ? p->readInplace(size) : nullptr;
    SkRegion* region = new SkRegion;
    if (data != nullptr) region->readFromMemory(data, size);
'''),
    ('''    std::vector<int32_t> rects;
    SkRegion::Iterator it(*region);
    while (!it.done()) {
        const SkIRect& r = it.rect();
        rects.push_back(r.fLeft);
        rects.push_back(r.fTop);
        rects.push_back(r.fRight);
        rects.push_back(r.fBottom);
        it.next();
    }

    p->writeInt32Vector(rects);
    return JNI_TRUE;
''', '''    // compat10: KitKat format
    const size_t size = region->writeToMemory(nullptr);
    p->writeInt32(size);
    void* data = p->writeInplace(size);
    if (data == nullptr) return JNI_FALSE;
    region->writeToMemory(data);
    return JNI_TRUE;
'''))

# bitmap
BM = B + 'jni/android/graphics/Bitmap.cpp'
sub(BM,
    ('static jobject Bitmap_createFromParcel(JNIEnv* env, jobject, jobject parcel) {\n', '''// compat10: KitKat's numbers for pixel formats
enum { kKitKatA8 = 2, kKitKatIndex8 = 3, kKitKat565 = 4, kKitKat4444 = 5, kKitKat8888 = 6 };

// KitKat also has bitmaps with a colour table. Android 10 has not, so they become 8888.
static jobject createFromIndex8(JNIEnv* env, android::Parcel* p, bool isMutable, int width, int height,
                                int rowBytes, int density) {
    const int32_t count = p->readInt32();
    if (count < 0 || count > 256) return NULL;
    uint32_t colors[256] = {};
    if (count > 0 && p->read(colors, count * sizeof(uint32_t)) != android::OK) return NULL;
    if (width <= 0 || height <= 0 || rowBytes < width) return NULL;
    SkBitmap bitmap;
    if (!bitmap.setInfo(SkImageInfo::MakeN32Premul(width, height, SkColorSpace::MakeSRGB()))) return NULL;
    android::Parcel::ReadableBlob blob;
    if (p->readBlob((size_t)height * rowBytes, &blob) != android::OK) {
        doThrowRE(env, "Could not read bitmap blob.");
        return NULL;
    }
    sk_sp<Bitmap> nativeBitmap = Bitmap::allocateHeapBitmap(&bitmap);
    if (!nativeBitmap) {
        blob.release();
        doThrowRE(env, "Could not allocate java pixel ref.");
        return NULL;
    }
    for (int y = 0; y < height; y++) {
        const uint8_t* src = static_cast<const uint8_t*>(blob.data()) + (size_t)y * rowBytes;
        uint32_t* dst = bitmap.getAddr32(0, y);
        for (int x = 0; x < width; x++) dst[x] = colors[src[x]];
    }
    blob.release();
    return createBitmap(env, nativeBitmap.release(), getPremulBitmapCreateFlags(isMutable), NULL, NULL, density);
}

static jobject Bitmap_createFromParcel(JNIEnv* env, jobject, jobject parcel) {
'''),
    ('    // Transfer the underlying ashmem region if we have one and it\'s immutable.\n    android::status_t status;\n    int fd = bitmapWrapper->bitmap().getAshmemFd();\n',
     '    // Transfer the underlying ashmem region if we have one and it\'s immutable.\n    android::status_t status;\n    int fd = converted ? -1 : bitmapWrapper->bitmap().getAshmemFd();\n'))
s = read(BM)
import re
s, n = re.subn(r'(static )?constexpr uint32_t kMaxColorSpaceSerializedBytes', r'[[maybe_unused]] \g<0>', s)
assert n == 1
i = s.index('    const SkColorType colorType = (SkColorType)p->readInt32();\n')
j = s.index('    std::unique_ptr<SkBitmap> bitmap(new SkBitmap);\n', i)
s = s[:i] + '''    // compat10: KitKat format
    const int         config = p->readInt32();
    const int         width = p->readInt32();
    const int         height = p->readInt32();
    const int         rowBytes = p->readInt32();
    const int         density = p->readInt32();
    SkColorType colorType;
    SkAlphaType alphaType = kPremul_SkAlphaType;
    sk_sp<SkColorSpace> colorSpace = SkColorSpace::MakeSRGB();
    switch (config) {
        case kKitKatA8: colorType = kAlpha_8_SkColorType; colorSpace = nullptr; break;
        case kKitKat565: colorType = kRGB_565_SkColorType; alphaType = kOpaque_SkAlphaType; break;
        case kKitKat4444: colorType = kARGB_4444_SkColorType; break;
        case kKitKat8888: colorType = kN32_SkColorType; break;
        case kKitKatIndex8:
            return createFromIndex8(env, p, isMutable, width, height, rowBytes, density);
        default:
            SkDebugf("Bitmap_createFromParcel unknown KitKat config: %d\\n", config);
            return NULL;
    }

''' + s[j:]
i = s.index('    p->writeInt32(isMutable);\n    p->writeInt32(bitmap.colorType());\n')
j = s.index('    p->writeInt32(bitmap.width());\n', i)
s = s[:i] + '''    // compat10: KitKat format. It has no wide colours, so those become 8888.
    int config;
    bool converted = false;
    switch (bitmap.colorType()) {
        case kAlpha_8_SkColorType: config = kKitKatA8; break;
        case kRGB_565_SkColorType: config = kKitKat565; break;
        case kARGB_4444_SkColorType: config = kKitKat4444; break;
        case kN32_SkColorType: config = kKitKat8888; break;
        default: {
            SkBitmap copy;
            if (!copy.tryAllocPixels(SkImageInfo::MakeN32Premul(bitmap.width(), bitmap.height(),
                                                               SkColorSpace::MakeSRGB())) ||
                !bitmap.readPixels(copy.pixmap())) {
                doThrowRE(env, "Could not convert bitmap for KitKat.");
                return JNI_FALSE;
            }
            bitmap = copy;
            config = kKitKat8888;
            converted = true;
        }
    }
    p->writeInt32(isMutable);
    p->writeInt32(config);
''' + s[j:]
write(BM, s)

# Settings.Config (Android 10 remote flags): KitKat provider think unknown call is a write and
# refuse it. there are no such flags, so all have default value
p = 'frameworks/base/core/java/android/provider/Settings.java'
s = open(p).read()
i = s.index('    public static final class Config extends NameValueTable {')
head, tail = s[:i], s[i:]
for sig, answer in (
        ('        static String getString(ContentResolver resolver, String name) {\n', 'if (KITKAT) return null;'),
        ("""                @Nullable String value, boolean makeDefault) {
            return sNameValueCache""", None),
        ("""                @Nullable String prefix) {
            try {
""", None)):
    assert tail.count(sig) >= 1, sig
    if answer:
        tail = tail.replace(sig, sig + '            ' + answer + '  // compat10\n', 1)
    else:
        first, rest = sig.split('\n', 1)
        tail = tail.replace(sig, first + '\n            if (KITKAT) return' + (' false' if 'value' in first else '')
                            + ';  // compat10\n' + rest, 1)
k = '        private static final ContentProviderHolder sProviderHolder =\n'
tail = tail.replace(k, """        /** compat10: KitKat's settings provider has no configuration table */
        private static final boolean KITKAT = Boolean.parseBoolean("true");

""" + k, 1)
open(p, 'w').write(head + tail)
print('translators connected')

# object of other app: which system does it run on (KkBinders), speech engine (KkTextToSpeech)
B = 'frameworks/base/core/java/android/'
sub(B + 'os/Binder.java', ('        if (code == INTERFACE_TRANSACTION) {\n            reply.writeString(getInterfaceDescriptor());\n',
                           '        if (code == com.android.internal.compat10.KkBinders.WHICH && reply != null) {\n'
                           '            reply.writeInt(code);\n            return true;\n        }\n'
                           '        if (code == INTERFACE_TRANSACTION) {\n            reply.writeString(getInterfaceDescriptor());\n'))
sub(B + 'speech/tts/TextToSpeech.java', ('ITextToSpeechService.Stub.asInterface(service);',
                                         'com.android.internal.compat10.KkTextToSpeech.of(service);'))
print('speech connected')
