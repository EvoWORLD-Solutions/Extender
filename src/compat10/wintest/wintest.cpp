// compat10_wintest buffer | connect | window | vsync [uid] | client
// buffer:  get graphics memory from KitKat gralloc, write and read it by CPU (no window)
// connect: talk to KitKat SurfaceFlinger: display size, create and destroy hidden window
// window:  animated window by Android 10 EGL and Surface (G3)
// vsync:   Android 10 display info and vsync receiver, same as Choreographer. with uid: as that user
// client:  window made and moved by Android 10 SurfaceComposerClient and Transaction (G4)
// in "window" we create the window by hand here. for real app KitKat window manager do that
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <binder/IServiceManager.h>
#include <binder/Parcel.h>
#include <binder/ProcessState.h>
#include <gui/DisplayEventReceiver.h>
#include <gui/IGraphicBufferProducer.h>
#include <gui/Surface.h>
#include <gui/SurfaceComposerClient.h>
#include <hardware/gralloc.h>
#include <math.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <ui/DisplayInfo.h>
#include <ui/GraphicBuffer.h>
#include <unistd.h>

#include <algorithm>

using namespace android;

static double now() { timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }
static void step(const char* s) { printf("step: %s\n", s); fflush(stdout); }
[[noreturn]] static void fail(const char* what, int err = 0) {
    printf("FAIL: %s err=%d\nWINTEST_FAILED\n", what, err);
    fflush(stdout);
    _exit(1);  // KitKat remove our window when this process end
}
#define CHECK(x) do { if (!(x)) fail(#x, eglGetError()); } while (0)

static const String16 SF("android.ui.ISurfaceComposer"), CLIENT("android.ui.ISurfaceComposerClient");
static sp<IBinder> gFlinger, gClient, gLayer, gProducer;

static void buffer() {
    step("allocate 300x200");
    sp<GraphicBuffer> b = new GraphicBuffer(300, 200, PIXEL_FORMAT_RGBA_8888, 1,
            uint64_t(GRALLOC_USAGE_SW_READ_OFTEN | GRALLOC_USAGE_SW_WRITE_OFTEN | GRALLOC_USAGE_HW_TEXTURE), "wintest");
    if (b->initCheck() != NO_ERROR) fail("allocate", b->initCheck());
    printf("stride %u, %d fds, %d ints\n", b->getStride(), b->handle->numFds, b->handle->numInts);
    uint32_t* p = nullptr;
    step("write");
    status_t err = b->lock(GRALLOC_USAGE_SW_WRITE_OFTEN, reinterpret_cast<void**>(&p));
    if (err != NO_ERROR || !p) fail("lock for writing", err);
    for (uint32_t y = 0; y < 200; y++) for (uint32_t x = 0; x < 300; x++) p[y * b->getStride() + x] = y << 16 | x;
    b->unlock();
    step("read");
    err = b->lock(GRALLOC_USAGE_SW_READ_OFTEN, reinterpret_cast<void**>(&p));
    if (err != NO_ERROR || !p) fail("lock for reading", err);
    int bad = 0;
    for (uint32_t y = 0; y < 200; y++) for (uint32_t x = 0; x < 300; x++) bad += p[y * b->getStride() + x] != (y << 16 | x);
    b->unlock();
    printf("%d wrong values\n", bad);
    if (bad) fail("memory contents");
}

static void call(const sp<IBinder>& b, uint32_t code, const Parcel& data, Parcel* reply, const char* what) {
    const status_t err = b->transact(code, data, reply);
    if (err != NO_ERROR) fail(what, err);
}

static void createWindow(uint32_t w, uint32_t h, uint32_t* screenW, uint32_t* screenH) {
    step("find SurfaceFlinger");
    gFlinger = defaultServiceManager()->checkService(String16("SurfaceFlinger"));
    if (gFlinger == nullptr) fail("checkService");
    const String16 name = gFlinger->getInterfaceDescriptor();
    printf("interface %s\n", String8(name).string());
    if (name != SF) fail("interface name");
    {
        step("display size");
        Parcel d, r; d.writeInterfaceToken(SF); d.writeInt32(0);
        call(gFlinger, 7, d, &r, "getBuiltInDisplay");
        sp<IBinder> display = r.readStrongBinder();
        if (display == nullptr) fail("display token");
        Parcel d2, r2; d2.writeInterfaceToken(SF); d2.writeStrongBinder(display);
        call(gFlinger, 12, d2, &r2, "getDisplayInfo");
        struct { uint32_t w, h; float xdpi, ydpi, fps, density; uint8_t rest[4]; } info;
        if (r2.read(&info, sizeof(info)) != NO_ERROR) fail("display info");
        printf("display %ux%u, %.2f fps\n", info.w, info.h, info.fps);
        if (info.w < 240 || info.w > 4096 || info.h < 240 || info.h > 4096) fail("display size");
        *screenW = info.w; *screenH = info.h;
    }
    {
        step("createConnection");
        Parcel d, r; d.writeInterfaceToken(SF);
        call(gFlinger, 2, d, &r, "createConnection");
        gClient = r.readStrongBinder();
        if (gClient == nullptr) fail("client");
    }
    step("createSurface (hidden)");
    Parcel d, r; d.writeInterfaceToken(CLIENT);
    d.writeString8(String8("compat10")); d.writeInt32(w); d.writeInt32(h);
    d.writeInt32(PIXEL_FORMAT_RGBA_8888); d.writeInt32(0x4 /* eHidden */ | 0x400 /* eOpaque */);
    call(gClient, 1, d, &r, "createSurface");
    gLayer = r.readStrongBinder();
    gProducer = r.readStrongBinder();
    const int32_t err = r.readInt32();
    if (err || gLayer == nullptr || gProducer == nullptr) fail("createSurface result", err);
}

static void showWindow(float x, float y) {
    step("position and show");
    Parcel d, r; d.writeInterfaceToken(SF);
    d.writeInt32(1);                     // one ComposerState
    d.writeStrongBinder(gClient);
    d.writeStrongBinder(gLayer);
    d.writeInt32(0x1 | 0x2 | 0x40);      // position, z order, visibility
    d.writeFloat(x); d.writeFloat(y);
    d.writeInt32(2000000);               // above everything
    d.writeInt32(0); d.writeInt32(0); d.writeInt32(0);  // w, h, layerStack: not used
    d.writeFloat(1.0f);
    d.writeInt32(0); d.writeInt32(0x1);  // flags, mask: clear "hidden"
    const float matrix[4] = {1, 0, 0, 1}; d.write(matrix, sizeof(matrix));
    const int32_t rect[4] = {0, 0, 0, 0}; d.write(rect, sizeof(rect));   // crop: not used
    d.writeInt32(sizeof(rect)); d.write(rect, sizeof(rect));             // transparent region: empty
    d.writeInt32(0);                     // no DisplayState
    d.writeInt32(0);                     // flags
    call(gFlinger, 8, d, &r, "setTransactionState");
}

static void destroyWindow() {
    step("destroySurface");
    Parcel d, r; d.writeInterfaceToken(CLIENT); d.writeStrongBinder(gLayer);
    call(gClient, 2, d, &r, "destroySurface");
    const int32_t err = r.readInt32();
    if (err) fail("destroySurface result", err);
}

static GLuint shader(GLenum type, const char* src) {
    GLuint s = glCreateShader(type); glShaderSource(s, 1, &src, nullptr); glCompileShader(s);
    GLint ok = 0; glGetShaderiv(s, GL_COMPILE_STATUS, &ok); CHECK(ok);
    return s;
}

static void frames(EGLDisplay d, EGLSurface s, GLint t, int count, int interval) {
    CHECK(eglSwapInterval(d, interval));
    double start = now(), last = start, worst = 0;
    int late = 0;
    for (int i = 0; i < count; i++) {
        glUniform1f(t, i / 60.0f);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        if (!eglSwapBuffers(d, s)) fail("eglSwapBuffers", eglGetError());
        const double n = now();
        if (i > 4) { if (n - last > worst) worst = n - last; if (n - last > 25) late++; }
        last = n;
    }
    const double ms = now() - start;
    printf("interval %d: %d frames in %.0f ms = %.1f fps, slowest %.1f ms, %d late\n", interval, count, ms,
            count * 1000 / ms, worst, late);
    if (GLenum e = glGetError()) fail("GL error", e);
}

// wait one vsync same as Choreographer: ask for it, then read socket
static nsecs_t waitVsync(DisplayEventReceiver& r, uint32_t* count) {
    r.requestNextVsync();
    pollfd p = {r.getFd(), POLLIN, 0};
    if (poll(&p, 1, 1000) != 1) fail("no vsync within a second");
    DisplayEventReceiver::Event e[8];
    nsecs_t t = 0;
    for (ssize_t n; (n = r.getEvents(e, 8)) != 0;) {
        if (n < 0) fail("getEvents", n);
        for (ssize_t i = 0; i < n; i++) {
            if (e[i].header.type != DisplayEventReceiver::DISPLAY_EVENT_VSYNC) continue;
            t = e[i].header.timestamp;
            *count = e[i].vsync.count;
        }
    }
    if (!t) fail("no vsync event in the data");
    return t;
}

static void vsync(int uid) {
    if (uid) {
        step("become an ordinary user");
        if (setgid(uid) || setuid(uid)) fail("setuid");
        printf("uid %d\n", getuid());
    }
    step("display info");
    sp<IBinder> token = SurfaceComposerClient::getInternalDisplayToken();
    if (token == nullptr) fail("display token");
    DisplayInfo info;
    status_t err = SurfaceComposerClient::getDisplayInfo(token, &info);
    if (err) fail("getDisplayInfo", err);
    printf("%ux%u %.1fx%.1f dpi, density %.2f, %.2f fps, deadline %.2f ms, orientation %u\n", info.w, info.h,
            info.xdpi, info.ydpi, info.density, info.fps, info.presentationDeadline / 1e6, info.orientation);
    ui::Dataspace a, b; ui::PixelFormat f, g;
    err = SurfaceComposerClient::getCompositionPreference(&a, &f, &b, &g);
    if (err) fail("getCompositionPreference", err);
    step("vsync receiver");
    DisplayEventReceiver r;
    if (r.initCheck() != NO_ERROR || r.getFd() < 0) fail("receiver", r.initCheck());
    const int N = 300;
    uint32_t firstCount = 0, count = 0;
    const nsecs_t first = waitVsync(r, &firstCount);
    nsecs_t last = first, worst = 0, delay = 0, worstDelay = 0;
    for (int i = 0; i < N; i++) {
        const nsecs_t t = waitVsync(r, &count), d = systemTime(SYSTEM_TIME_MONOTONIC) - t;
        if (t <= last) fail("vsync time did not advance");
        worst = std::max(worst, t - last);
        delay += d;
        worstDelay = std::max(worstDelay, d);
        last = t;
    }
    printf("%d vsyncs, average %.3f ms (%.2f per second), longest %.2f ms, KitKat counted %u\n", N,
            (last - first) / 1e6 / N, N * 1e9 / (last - first), worst / 1e6, count - firstCount);
    printf("delivery delay average %.2f ms, longest %.2f ms\n", delay / 1e6 / N, worstDelay / 1e6);
    if (fabs((last - first) / 1e9 / N * info.fps - 1) > 0.1) fail("vsync rate does not match the display");
}

static void window(uint32_t w, uint32_t h, const sp<SurfaceControl>& control = nullptr);

static void client(uint32_t w, uint32_t h) {
    step("SurfaceComposerClient");
    sp<SurfaceComposerClient> c = new SurfaceComposerClient;
    if (c->initCheck() != NO_ERROR) fail("client", c->initCheck());
    sp<SurfaceControl> s = c->createSurface(String8("compat10 client"), w, h, PIXEL_FORMAT_RGBA_8888,
            ISurfaceComposerClient::eHidden | ISurfaceComposerClient::eOpaque);
    if (s == nullptr || !s->isValid()) fail("createSurface");
    window(w, h, s);
    step("remove");
    SurfaceComposerClient::Transaction().reparent(s, nullptr).apply();
    s.clear();
    c->dispose();
}

// 5 seconds: slide right and back, fade from the middle, only top half at end
static void moveWindow(EGLDisplay d, EGLSurface e, GLint t, const sp<SurfaceControl>& control, uint32_t w, uint32_t h) {
    step("show and move with Transaction");
    SurfaceComposerClient::Transaction().setLayer(control, 2000000).setPosition(control, 0, 300).show(control).apply();
    DisplayEventReceiver r;
    uint32_t count = 0;
    const double start = now();
    for (int i = 0; i < 300; i++) {
        waitVsync(r, &count);
        SurfaceComposerClient::Transaction tr;
        tr.setPosition(control, 180 * (1 - cosf(i * 0.0419f)), 300);
        tr.setAlpha(control, i < 150 ? 1 : 0.75f + 0.25f * cosf((i - 150) * 0.0419f));
        if (i == 225) tr.setCrop_legacy(control, Rect(0, 0, w, h / 2));
        tr.apply();
        glUniform1f(t, i / 60.0f);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        CHECK(eglSwapBuffers(d, e));
    }
    const double ms = now() - start;
    printf("300 moves in %.0f ms = %.1f fps\n", ms, 300000 / ms);
}

static void window(uint32_t w, uint32_t h, const sp<SurfaceControl>& control) {
    step("Android 10 Surface");
    sp<IGraphicBufferProducer> gbp = control != nullptr ? control->getSurface()->getIGraphicBufferProducer()
                                                        : IGraphicBufferProducer::asInterface(gProducer);
    printf("producer: %s\n", gbp->getConsumerName().string());
    if (gbp->getConsumerName() != String8("KitKat")) fail("KitKat queue not recognised");
    sp<Surface> surface = new Surface(gbp);

    step("EGL");
    EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY); CHECK(eglInitialize(d, nullptr, nullptr));
    const EGLint ca[] = {EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    const EGLint xa[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    EGLConfig c; EGLint n = 0; CHECK(eglChooseConfig(d, ca, &c, 1, &n) && n > 0);
    step("eglCreateWindowSurface");
    EGLSurface s = eglCreateWindowSurface(d, c, surface.get(), nullptr); CHECK(s != EGL_NO_SURFACE);
    EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa); CHECK(x != EGL_NO_CONTEXT);
    step("make current"); CHECK(eglMakeCurrent(d, s, s, x));
    EGLint ew = 0, eh = 0; eglQuerySurface(d, s, EGL_WIDTH, &ew); eglQuerySurface(d, s, EGL_HEIGHT, &eh);
    printf("surface %dx%d\n", ew, eh); CHECK(uint32_t(ew) == w && uint32_t(eh) == h);

    GLuint p = glCreateProgram();
    glAttachShader(p, shader(GL_VERTEX_SHADER, "attribute vec2 a; varying vec2 v; void main(){ v=a; gl_Position=vec4(a,0.0,1.0); }"));
    // red corner top left, green top right. so screenshot show if direction and colour order are right
    glAttachShader(p, shader(GL_FRAGMENT_SHADER, "precision highp float; varying vec2 v; uniform float t; void main(){"
            " float r=length(v-0.55*vec2(cos(t*2.0),sin(t*2.0)));"
            " vec3 c=mix(vec3(0.1,0.2,0.5),vec3(0.24,0.86,0.52),smoothstep(0.31,0.29,r));"
            " if(v.y>0.8&&v.x<-0.8)c=vec3(1.0,0.0,0.0); if(v.y>0.8&&v.x>0.8)c=vec3(0.0,1.0,0.0);"
            " gl_FragColor=vec4(c,1.0); }"));
    glBindAttribLocation(p, 0, "a"); glLinkProgram(p); GLint ok = 0; glGetProgramiv(p, GL_LINK_STATUS, &ok); CHECK(ok);
    glUseProgram(p); const GLint t = glGetUniformLocation(p, "t");
    static const float q[] = {-1, -1, 1, -1, -1, 1, 1, 1};
    glEnableVertexAttribArray(0); glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, q);
    glViewport(0, 0, ew, eh);

    step("first frame"); frames(d, s, t, 1, 1);
    if (control != nullptr) {
        moveWindow(d, s, t, control, w, h);
    } else {
        showWindow(0, 300);
        step("animate with vsync"); frames(d, s, t, 480, 1);
        step("animate without vsync"); frames(d, s, t, 240, 0);
    }
    step("clean up");
    CHECK(eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT));
    CHECK(eglDestroySurface(d, s)); CHECK(eglDestroyContext(d, x)); CHECK(eglTerminate(d));
}

int main(int argc, char** argv) {
    const char* mode = argc > 1 ? argv[1] : "buffer";
    alarm(40);
    if (!strcmp(mode, "buffer")) {
        buffer();
    } else if (!strcmp(mode, "vsync")) {
        ProcessState::self()->startThreadPool();
        vsync(argc > 2 ? atoi(argv[2]) : 0);
    } else if (!strcmp(mode, "client")) {
        ProcessState::self()->startThreadPool();
        client(720, 720);
    } else {
        uint32_t sw = 0, sh = 0;
        const uint32_t w = 720, h = 720;
        ProcessState::self()->startThreadPool();
        createWindow(w, h, &sw, &sh);
        if (!strcmp(mode, "window")) window(w, h);
        destroyWindow();
    }
    puts("WINTEST_OK");
    return 0;
}
