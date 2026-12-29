// compat10_gltest load | init | draw
// load: only link the driver files, as libEGL would       (no GPU access expected)
// init: eglInitialize through Android 10's libEGL          (G1)
// draw: render to a pbuffer, read it back and time it      (G2)
// yuv: YV12 pictures written by the CPU, one flat colour, drawn as video textures: every pixel must be the same
// red: one-channel textures, filled and read in every way
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <EGL/eglext.h>
#include <GLES2/gl2ext.h>
#include <dlfcn.h>
#include <initializer_list>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <ui/GraphicBuffer.h>
#include <vndksupport/linker.h>

static const int W = 512, H = 512;
static double now() { timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }
static void step(const char* s) { printf("step: %s\n", s); fflush(stdout); }
[[noreturn]] static void fail(const char* what) {
    printf("FAIL: %s egl=0x%x\nGLTEST_FAILED\n", what, eglGetError());
    exit(1);
}
#define CHECK(x) do { if (!(x)) fail(#x); } while (0)
#define CHECK_GL() do { GLenum e = glGetError(); if (e) { printf("line %d: GL error 0x%x\n", __LINE__, e); fail("GL error"); } } while (0)

static int load() {
    static const char* const files[] = {"/vendor/lib/libsrv_um.so", "/vendor/lib/libusc.so", "/vendor/lib/libIMGegl.so",
            "/vendor/lib/libglslcompiler.so", "/vendor/lib/hw/gralloc.mt6595.so", "/vendor/lib/libpvrANDROID_WSEGL.so",
            "/vendor/lib/egl/libEGL_mtk.so", "/vendor/lib/egl/libGLESv1_CM_mtk.so", "/vendor/lib/egl/libGLESv2_mtk.so"};
    int bad = 0;
    for (const char* f : files) {
        void* h = android_load_sphal_library(f, RTLD_NOW | RTLD_LOCAL);
        printf("%s %s %s\n", h ? "ok  " : "FAIL", f, h ? "" : dlerror());
        fflush(stdout);
        if (!h) bad++;
    }
    return bad;
}

static GLuint shader(GLenum type, const char* src) {
    GLuint s = glCreateShader(type);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) { char log[1024] = ""; glGetShaderInfoLog(s, sizeof(log), nullptr, log); printf("%s\n", log); fail("shader"); }
    return s;
}

static bool near(const unsigned char* p, int r, int g, int b) {
    return abs(p[0] - r) <= 3 && abs(p[1] - g) <= 3 && abs(p[2] - b) <= 3 && p[3] == 255;
}

static void draw(EGLDisplay d) {
    const EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    const EGLint sa[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE}, xa[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLConfig c; EGLint n = 0;
    step("choose config"); CHECK(eglChooseConfig(d, ca, &c, 1, &n) && n > 0);
    step("create pbuffer"); EGLSurface s = eglCreatePbufferSurface(d, c, sa); CHECK(s != EGL_NO_SURFACE);
    step("create ES 3 context"); EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa); CHECK(x != EGL_NO_CONTEXT);
    step("make current"); CHECK(eglMakeCurrent(d, s, s, x));
    printf("vendor   %s\nrenderer %s\nversion  %s\nglsl     %s\n", glGetString(GL_VENDOR), glGetString(GL_RENDERER),
            glGetString(GL_VERSION), glGetString(GL_SHADING_LANGUAGE_VERSION));
    unsigned char* px = static_cast<unsigned char*>(malloc(W * H * 4));

    step("clear and read back");
    glViewport(0, 0, W, H); glClearColor(1, 0.5f, 0, 1); glClear(GL_COLOR_BUFFER_BIT);
    glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px); CHECK_GL();
    int bad = 0;
    for (int i = 0; i < W * H; i++) bad += !near(px + i * 4, 255, 128, 0);
    printf("clear: %d wrong pixels\n", bad); if (bad) fail("clear colour");

    step("compile shaders");
    GLuint p = glCreateProgram();
    glAttachShader(p, shader(GL_VERTEX_SHADER, "#version 300 es\nlayout(location=0) in vec2 a; out vec2 v;\n"
            "void main(){ v=a*0.5+0.5; gl_Position=vec4(a,0.0,1.0); }"));
    glAttachShader(p, shader(GL_FRAGMENT_SHADER, "#version 300 es\nprecision highp float; in vec2 v; out vec4 o; uniform float k;\n"
            "void main(){ vec2 z=v; for(int i=0;i<8;i++) z=fract(z*1.5+k); o=vec4(v, k==0.0?0.25:z.x, 1.0); }"));
    glLinkProgram(p); GLint ok = 0; glGetProgramiv(p, GL_LINK_STATUS, &ok); CHECK(ok);

    step("draw gradient and read back");
    const float q[] = {-1, -1, 1, -1, -1, 1, 1, 1};
    GLuint b; glGenBuffers(1, &b); glBindBuffer(GL_ARRAY_BUFFER, b); glBufferData(GL_ARRAY_BUFFER, sizeof(q), q, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0); glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
    glUseProgram(p); GLint k = glGetUniformLocation(p, "k"); glUniform1f(k, 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px); CHECK_GL();
    bad = 0;
    for (int y = 0; y < H; y++) for (int i = 0; i < W; i++)
        bad += !near(px + (y * W + i) * 4, int((i + 0.5) / W * 255 + 0.5), int((y + 0.5) / H * 255 + 0.5), 64);
    printf("gradient: %d wrong pixels\n", bad); if (bad) fail("gradient");

    step("timing: 60 frames of 20 full-surface draws");
    for (int round = 0; round < 3; round++) {
        double t = now();
        for (int f = 1; f <= 60; f++) {
            glClear(GL_COLOR_BUFFER_BIT);
            for (int i = 0; i < 20; i++) { glUniform1f(k, f * 0.01f + i); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4); }
            glFlush();
        }
        glFinish(); glReadPixels(0, 0, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px);
        t = now() - t;
        // PowerVR skip hidden pixel. so this is submitted fill rate, not shaded
        printf("round %d: %.1f ms, %.2f ms per frame, %.0f Mpixel/s submitted\n", round, t, t / 60, 60.0 * 20 * W * H / t / 1e3);
    }
    CHECK_GL();
    step("clean up");
    free(px);
    CHECK(eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT));
    CHECK(eglDestroyContext(d, x)); CHECK(eglDestroySurface(d, s));
}

// one-channel texture: every way to create and fill x every way to read
static void ext(EGLDisplay d, int version) {
    const EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    const EGLint sa[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE}, xa[] = {EGL_CONTEXT_CLIENT_VERSION, version, EGL_NONE};
    EGLConfig c; EGLint n = 0;
    CHECK(eglChooseConfig(d, ca, &c, 1, &n) && n > 0);
    EGLSurface s = eglCreatePbufferSurface(d, c, sa); EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa);
    CHECK(eglMakeCurrent(d, s, s, x));
    static const struct { const char* name; GLenum pname; GLint value; } kParams[] = {
        {"MIN_FILTER", GL_TEXTURE_MIN_FILTER, GL_LINEAR}, {"MAG_FILTER", GL_TEXTURE_MAG_FILTER, GL_LINEAR},
        {"WRAP_S clamp", GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE}, {"WRAP_T clamp", GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE},
        {"WRAP_S repeat", GL_TEXTURE_WRAP_S, GL_REPEAT}, {"MIN_LOD", 0x813A, -1000}, {"MAX_LOD", 0x813B, 1000},
        {"BASE_LEVEL", 0x813C, 0}, {"MAX_LEVEL", 0x813D, 0}, {"SWIZZLE_R", 0x8E42, GL_RED}, {"SWIZZLE_G", 0x8E43, GL_GREEN},
        {"SWIZZLE_B", 0x8E44, GL_BLUE}, {"SWIZZLE_A", 0x8E45, GL_ALPHA}, {"COMPARE_MODE", 0x884C, GL_NONE}};
    for (GLenum target : {(GLenum)GL_TEXTURE_2D, (GLenum)0x8D65 /* EXTERNAL_OES */}) {
        GLuint t;
        glGenTextures(1, &t);
        glBindTexture(target, t);
        printf("ES %d, target %#x: bind %#x\n", version, target, glGetError());
        for (const auto& p : kParams) {
            glTexParameteri(target, p.pname, p.value);
            const GLenum e = glGetError();
            printf("  %-14s %s %#x\n", p.name, e == GL_NO_ERROR ? "ok" : "REFUSED", e);
        }
        glDeleteTextures(1, &t);
    }
}

static void red(EGLDisplay d, int version) {
    const EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    const EGLint sa[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE}, xa[] = {EGL_CONTEXT_CLIENT_VERSION, version, EGL_NONE};
    EGLConfig c; EGLint n = 0;
    CHECK(eglChooseConfig(d, ca, &c, 1, &n) && n > 0);
    EGLSurface s = eglCreatePbufferSurface(d, c, sa); EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa);
    CHECK(eglMakeCurrent(d, s, s, x));
    printf("context asked %d: %s\n", version, glGetString(GL_VERSION));
    const int T = 64;
    unsigned char tex[T * T], wide[T * 2 * T], px[4 * T * T];
    for (int y = 0; y < T; y++) for (int i = 0; i < T; i++) tex[y * T + i] = wide[y * T * 2 + i] = 20 + i * 3 + (y & 15);
    static const char* const reads[] = {"vec4(c.r,0.0,0.0,1.0)", "c.rrrr", "c.xxxx", "c.aaaa", "vec4(1.0)*c.r", "c"};
    GLuint prog[6];
    const float q[] = {-1, -1, 1, -1, -1, 1, 1, 1};
    for (int r = 0; r < 6; r++) {
        char f[400]; snprintf(f, sizeof(f), "precision mediump float; varying vec2 v; uniform sampler2D t;\n"
                "void main(){ vec4 c=texture2D(t,v); gl_FragColor=%s; }", reads[r]);
        prog[r] = glCreateProgram();
        glAttachShader(prog[r], shader(GL_VERTEX_SHADER, "attribute vec2 a; varying vec2 v; void main(){ v=a*0.5+0.5; gl_Position=vec4(a,0.0,1.0); }"));
        glAttachShader(prog[r], shader(GL_FRAGMENT_SHADER, f)); glBindAttribLocation(prog[r], 0, "a"); glLinkProgram(prog[r]);
    }
    glEnableVertexAttribArray(0); glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, q);
    glViewport(0, 0, T, T); glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    static const char* const makes[] = {"image R8", "image RED", "storage R8", "image RED null, sub", "image R8 null, sub",
            "image RED null, sub in parts", "image RED null, sub with row length", "storage, sub after use", "R8 cleared as target, sub",
            "image RED null, linear", "image ALPHA null, sub", "image LUMINANCE"};
    for (int m = 0; m < 12; m++) {
        GLuint t; glGenTextures(1, &t); glBindTexture(GL_TEXTURE_2D, t);
        const GLenum filter = m == 9 ? GL_LINEAR : GL_NEAREST;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        GLenum fmt = m == 10 ? GL_ALPHA : m == 11 ? GL_LUMINANCE : GL_RED, in = (m == 0 || m == 4 || m == 8) ? GL_R8 : fmt;
        if (m == 2 || m == 7) glTexStorage2D(GL_TEXTURE_2D, 1, GL_R8, T, T);
        else glTexImage2D(GL_TEXTURE_2D, 0, in, T, T, 0, fmt, GL_UNSIGNED_BYTE, (m < 2 || m == 11) ? tex : nullptr);
        GLenum e = glGetError();
        if (m == 7) { glUseProgram(prog[0]); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4); glFlush(); }
        if (m == 8) {
            GLuint b; glGenFramebuffers(1, &b); glBindFramebuffer(GL_FRAMEBUFFER, b);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, t, 0);
            printf("target %s; ", glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE ? "complete" : "NOT complete");
            glClearColor(0, 0, 0, 0); glClear(GL_COLOR_BUFFER_BIT); glBindFramebuffer(GL_FRAMEBUFFER, 0); glDeleteFramebuffers(1, &b);
        }
        if (m == 5) { for (int y = 0; y < T; y += 16) glTexSubImage2D(GL_TEXTURE_2D, 0, 0, y, T, 16, fmt, GL_UNSIGNED_BYTE, tex + y * T); }
        else if (m == 6) {
            glPixelStorei(GL_UNPACK_ROW_LENGTH, T * 2); glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, T, T, fmt, GL_UNSIGNED_BYTE, wide);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        } else if (m >= 2 && m != 11) glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, T, T, fmt, GL_UNSIGNED_BYTE, tex);
        if (!e) e = glGetError();
        printf("%-36s error %4x |", makes[m], e);
        for (int r = 0; r < 6; r++) {
            glUseProgram(prog[r]); glClearColor(0.2f, 0.2f, 0.2f, 0.2f); glClear(GL_COLOR_BUFFER_BIT); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glReadPixels(0, 0, T, T, GL_RGBA, GL_UNSIGNED_BYTE, px);
            int good[4] = {}; for (int i = 0; i < T * T; i++) for (int k = 0; k < 4; k++) good[k] += abs(px[4 * i + k] - tex[i]) <= 2;
            char o[5] = "----"; for (int k = 0; k < 4; k++) if (good[k] == T * T) o[k] = "rgba"[k];
            printf(" %s(%d,%d,%d,%d)", o, px[4 * 70], px[4 * 70 + 1], px[4 * 70 + 2], px[4 * 70 + 3]);
        }
        printf("\n"); fflush(stdout); glDeleteTextures(1, &t);
    }
    printf("expected value there: %d. Columns read: .r, .rrrr, .xxxx, .aaaa, 1*.r, all. Letters = channels that are right\n", tex[70]);
    CHECK(eglMakeCurrent(d, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)); eglDestroyContext(d, x); eglDestroySurface(d, s);
}

// same as TikTok's own decoder (ANativeWindow_lock with YV12), drawn same as hwui
static void yuv(EGLDisplay d) {
    const EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    const EGLint sa[] = {EGL_WIDTH, 1080, EGL_HEIGHT, 1848, EGL_NONE}, xa[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLConfig c; EGLint n = 0;
    CHECK(eglChooseConfig(d, ca, &c, 1, &n) && n > 0);
    EGLSurface s = eglCreatePbufferSurface(d, c, sa); EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa);
    CHECK(eglMakeCurrent(d, s, s, x));
    static const char* const kNames[] = {"ES2 mediump", "ES2 highp", "ES3 mediump", "ES3 highp", "ES3 like Skia"};
    static const char* const kFrag[] = {
        "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 v; uniform samplerExternalOES t;\nvoid main(){ gl_FragColor=texture2D(t,v); }",
        "#extension GL_OES_EGL_image_external : require\nprecision highp float; varying vec2 v; uniform samplerExternalOES t;\nvoid main(){ gl_FragColor=texture2D(t,v); }",
        "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\nprecision mediump float; in vec2 v; out vec4 o; uniform samplerExternalOES t;\nvoid main(){ o=texture(t,v); }",
        "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\nprecision highp float; in vec2 v; out vec4 o; uniform samplerExternalOES t;\nvoid main(){ o=texture(t,v); }",
        "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\nprecision mediump float; precision mediump sampler2D; uniform samplerExternalOES t; in highp vec2 v; out mediump vec4 o;\n"
        "void main(){ mediump vec4 c; { c=texture(t,v).xyzw; } mediump vec4 r; { r=c*vec4(1.0); r=clamp(r,0.0,1.0); } { o=r; } }"};
    GLuint prog[5] = {};
    const float q[] = {-1, -1, 1, -1, -1, 1, 1, 1};
    for (int i = 0; i < 2; i++) {
        const char* vs = i < 2 ? "attribute vec2 a; varying vec2 v; void main(){ v=a*0.5+0.5; gl_Position=vec4(a,0.0,1.0); }"
                : "#version 300 es\nin vec2 a; out highp vec2 v; void main(){ v=a*0.5+0.5; gl_Position=vec4(a,0.0,1.0); }";
        GLuint f = glCreateShader(GL_FRAGMENT_SHADER); GLint ok = 0;
        glShaderSource(f, 1, &kFrag[i], nullptr); glCompileShader(f); glGetShaderiv(f, GL_COMPILE_STATUS, &ok);
        if (!ok) { char log[512] = ""; glGetShaderInfoLog(f, sizeof(log), nullptr, log); printf("%s: %s\n", kNames[i], log); continue; }
        prog[i] = glCreateProgram(); glAttachShader(prog[i], shader(GL_VERTEX_SHADER, vs)); glAttachShader(prog[i], f);
        glBindAttribLocation(prog[i], 0, "a"); glLinkProgram(prog[i]);
    }
    // same program, saved and loaded again like Skia shader cache
    for (int i = 0; i < 2; i++) {
        static unsigned char bin[200000]; GLsizei len = 0; GLenum fmt = 0; GLint ok = 0;
        glGetProgramBinary(prog[i], sizeof(bin), &len, &fmt, bin);
        prog[2 + i] = glCreateProgram(); glProgramBinary(prog[2 + i], fmt, bin, len); glGetProgramiv(prog[2 + i], GL_LINK_STATUS, &ok);
        printf("saved %s: %d bytes, format %#x, loads %d, error %#x\n", kNames[i], len, fmt, ok, glGetError());
        if (!ok) prog[2 + i] = 0;
        else printf("  attribute a at %d (was %d)\n", glGetAttribLocation(prog[2 + i], "a"), glGetAttribLocation(prog[i], "a"));
    }
    glEnableVertexAttribArray(0); glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, q);
    glViewport(0, 0, 1080, 1848);
    unsigned char* px = static_cast<unsigned char*>(malloc(1080 * 1848 * 4));
    static const int kSizes[][2] = {{576, 1024}, {720, 1280}};
    int all = 0;
    for (const auto& z : kSizes) for (uint32_t usage : {0x133u, 0x933u}) {
        android::sp<android::GraphicBuffer> b = new android::GraphicBuffer(z[0], z[1], 842094169, 1, usage, "yuv");
        if (b->initCheck() != 0) { printf("%dx%d usage %#x: no buffer\n", z[0], z[1], usage); continue; }
        uint8_t* p = nullptr;
        if (b->lock(0x33, reinterpret_cast<void**>(&p)) != 0 || p == nullptr) { printf("no lock\n"); continue; }
        const int st = b->getStride(), uv = (st / 2 + 15) & ~15;
        memset(p, 120, st * z[1]); memset(p + st * z[1], 90, uv * z[1] / 2); memset(p + st * z[1] + uv * z[1] / 2, 160, uv * z[1] / 2);
        b->unlock();
        const EGLint ia[] = {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE};
        EGLImageKHR im = eglCreateImageKHR(d, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, static_cast<EGLClientBuffer>(b->getNativeBuffer()), ia);
        CHECK(im != EGL_NO_IMAGE_KHR);
        GLuint t; glGenTextures(1, &t); glBindTexture(GL_TEXTURE_EXTERNAL_OES, t);
        glEGLImageTargetTexture2DOES(GL_TEXTURE_EXTERNAL_OES, im); CHECK_GL();
        for (GLint filter : {GL_LINEAR, GL_NEAREST}) {
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, filter); glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, filter);
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            printf("%4dx%-4d stride %4d usage %#5x %-7s", z[0], z[1], st, usage, filter == GL_LINEAR ? "linear" : "nearest");
            for (int i = 0; i < 5; i++) {
                if (!prog[i]) { printf(" | -"); continue; }
                glUseProgram(prog[i]); int bad = 0;
                for (int round = 0; round < 2; round++) {
                    glClear(GL_COLOR_BUFFER_BIT); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                    glReadPixels(0, 0, 1080, 1848, GL_RGBA, GL_UNSIGNED_BYTE, px);
                    for (int k = 0; k < 1080 * 1848; k++) bad += !near(px + 4 * k, px[4 * 1000000], px[4 * 1000000 + 1], px[4 * 1000000 + 2]);
                }
                all += bad;
                printf(" | %d (%d,%d,%d)", bad, px[4000000], px[4000001], px[4000002]);
            }
            printf("\n"); fflush(stdout);
        }
        CHECK_GL(); glDeleteTextures(1, &t); eglDestroyImageKHR(d, im);
    }
    printf("columns: pixels unlike the middle one, colour there, for ES2 mediump, highp, the same two from saved binaries; right is about (59,143,185). all %d\n", all);
    free(px);
}

// essl3: video texture in "#version 300 es" program. driver has no GL_OES_EGL_image_external_essl3, which other spelling is ok?
static void essl3(EGLDisplay d) {
    const EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    const EGLint sa[] = {EGL_WIDTH, 256, EGL_HEIGHT, 256, EGL_NONE}, xa[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLConfig c; EGLint n = 0;
    CHECK(eglChooseConfig(d, ca, &c, 1, &n) && n > 0);
    EGLSurface s = eglCreatePbufferSurface(d, c, sa); EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa);
    CHECK(eglMakeCurrent(d, s, s, x));
    printf("GL %s / %s\n", glGetString(GL_VERSION), glGetString(GL_SHADING_LANGUAGE_VERSION));
    static const char* const kNames[] = {"ES2 texture2D (reference)", "300 essl3 texture", "300 image_external texture",
            "300 image_external texture2D", "300 no directive texture", "300 both directives texture", "300 image_external textureLod",
            "300 image_external texelFetch"};
    static const char* const kHead[] = {"", "#extension GL_OES_EGL_image_external_essl3 : require\n",
            "#extension GL_OES_EGL_image_external : require\n", "#extension GL_OES_EGL_image_external : require\n", "",
            "#extension GL_OES_EGL_image_external : require\n#extension GL_OES_EGL_image_external_essl3 : enable\n",
            "#extension GL_OES_EGL_image_external : require\n", "#extension GL_OES_EGL_image_external : require\n"};
    static const char* const kRead[] = {"", "texture(t,v)", "texture(t,v)", "texture2D(t,v)", "texture(t,v)", "texture(t,v)",
            "textureLod(t,v,0.0)", "texelFetch(t,ivec2(v*256.0),0)"};
    const int N = 8;
    GLuint prog[N] = {};
    for (int i = 0; i < N; i++) {
        char f[600], vs[300];
        if (i == 0) {
            snprintf(f, sizeof(f), "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 v; uniform samplerExternalOES t;\nvoid main(){ gl_FragColor=texture2D(t,v); }");
            snprintf(vs, sizeof(vs), "attribute vec2 a; varying vec2 v; void main(){ v=a*0.5+0.5; gl_Position=vec4(a,0.0,1.0); }");
        } else {
            snprintf(f, sizeof(f), "#version 300 es\n%sprecision mediump float; in vec2 v; out vec4 o; uniform samplerExternalOES t;\nvoid main(){ o=%s; }", kHead[i], kRead[i]);
            snprintf(vs, sizeof(vs), "#version 300 es\nin vec2 a; out vec2 v; void main(){ v=a*0.5+0.5; gl_Position=vec4(a,0.0,1.0); }");
        }
        const char* fp = f;
        GLuint fs = glCreateShader(GL_FRAGMENT_SHADER); GLint ok = 0;
        glShaderSource(fs, 1, &fp, nullptr); glCompileShader(fs); glGetShaderiv(fs, GL_COMPILE_STATUS, &ok);
        char log[600] = ""; glGetShaderInfoLog(fs, sizeof(log), nullptr, log);
        for (char* k = log; *k; k++) if (*k == '\n') *k = ' ';
        printf("%-30s compile %d %s\n", kNames[i], ok, log);
        if (!ok) continue;
        prog[i] = glCreateProgram(); glAttachShader(prog[i], shader(GL_VERTEX_SHADER, vs)); glAttachShader(prog[i], fs);
        glBindAttribLocation(prog[i], 0, "a"); glLinkProgram(prog[i]); glGetProgramiv(prog[i], GL_LINK_STATUS, &ok);
        if (!ok) { glGetProgramInfoLog(prog[i], sizeof(log), nullptr, log); printf("  link failed: %s\n", log); prog[i] = 0; }
    }
    android::sp<android::GraphicBuffer> b = new android::GraphicBuffer(256, 256, 842094169, 1, 0x133u, "yuv");
    CHECK(b->initCheck() == 0);
    uint8_t* p = nullptr;
    CHECK(b->lock(0x33, reinterpret_cast<void**>(&p)) == 0 && p);
    const int st = b->getStride(), uv = (st / 2 + 15) & ~15;
    for (int y = 0; y < 256; y++) memset(p + st * y, y < 128 ? 60 : 200, st);  // two bands, picture must not be flat
    memset(p + st * 256, 90, uv * 128); memset(p + st * 256 + uv * 128, 160, uv * 128);
    b->unlock();
    const EGLint ia[] = {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE};
    EGLImageKHR im = eglCreateImageKHR(d, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, static_cast<EGLClientBuffer>(b->getNativeBuffer()), ia);
    CHECK(im != EGL_NO_IMAGE_KHR);
    GLuint tex; glGenTextures(1, &tex); glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex);
    glEGLImageTargetTexture2DOES(GL_TEXTURE_EXTERNAL_OES, im); CHECK_GL();
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_NEAREST); glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    const float q[] = {-1, -1, 1, -1, -1, 1, 1, 1};
    glEnableVertexAttribArray(0); glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, q);
    glViewport(0, 0, 256, 256);
    static unsigned char px[256 * 256 * 4], ref[256 * 256 * 4];
    for (int i = 0; i < N; i++) {
        if (!prog[i]) continue;
        glUseProgram(prog[i]); glClearColor(1, 0, 1, 1); glClear(GL_COLOR_BUFFER_BIT); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glReadPixels(0, 0, 256, 256, GL_RGBA, GL_UNSIGNED_BYTE, px);
        if (i == 0) memcpy(ref, px, sizeof(px));
        int bad = 0;
        for (int k = 0; k < 256 * 256; k++) bad += !near(px + 4 * k, ref[4 * k], ref[4 * k + 1], ref[4 * k + 2]);
        printf("%-30s draws: %d pixels unlike the reference, low (%d,%d,%d) high (%d,%d,%d), GL error %#x\n", kNames[i], bad,
                px[4 * 256 * 10], px[4 * 256 * 10 + 1], px[4 * 256 * 10 + 2], px[4 * 256 * 240], px[4 * 256 * 240 + 1], px[4 * 256 * 240 + 2], glGetError());
    }
    glDeleteTextures(1, &tex); eglDestroyImageKHR(d, im);
}

// program from app's Skia cache (file: number, length, binary; ...). only ones that draw video texture, on flat YV12 picture
static void progs(EGLDisplay d, const char* file) {
    const EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
    const int PW = 540, PH = 924;
    const EGLint sa[] = {EGL_WIDTH, PW, EGL_HEIGHT, PH, EGL_NONE}, xa[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLConfig c; EGLint n = 0;
    CHECK(eglChooseConfig(d, ca, &c, 1, &n) && n > 0);
    EGLSurface s = eglCreatePbufferSurface(d, c, sa); EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa);
    CHECK(eglMakeCurrent(d, s, s, x)); glViewport(0, 0, PW, PH);
    const EGLint ia[] = {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE};
    GLuint tex[2]; glGenTextures(2, tex);
    for (int i = 0; i < 2; i++) {  // 0 = YV12, 1 = RGBA
        auto* b = new android::GraphicBuffer(576, 1024, i ? 1 : 842094169, 1, 0x133, "progs"); b->incStrong(b);
        uint8_t* p = nullptr; CHECK(b->lock(0x33, reinterpret_cast<void**>(&p)) == 0);
        if (i) memset(p, 200, 4 * b->getStride() * 1024);
        else { memset(p, 120, 576 * 1024); memset(p + 576 * 1024, 90, 288 * 512); memset(p + 576 * 1024 + 288 * 512, 160, 288 * 512); }
        b->unlock();
        EGLImageKHR im = eglCreateImageKHR(d, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, static_cast<EGLClientBuffer>(b->getNativeBuffer()), ia);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex[i]); glEGLImageTargetTexture2DOES(GL_TEXTURE_EXTERNAL_OES, im);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR); glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE); glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }
    GLuint noise = glCreateProgram();
    glAttachShader(noise, shader(GL_VERTEX_SHADER, "attribute vec2 a; varying highp vec2 v; void main(){ v=a; gl_Position=vec4(a,0.0,1.0); }"));
    glAttachShader(noise, shader(GL_FRAGMENT_SHADER, "precision highp float; varying highp vec2 v;\n"
            "void main(){ vec4 z=vec4(v,v.yx); for(int i=0;i<12;i++) z=fract(z*7.31+z.wxyz*3.7+0.13); gl_FragColor=z; }"));
    glBindAttribLocation(noise, 0, "a"); glLinkProgram(noise);
    unsigned char* px = static_cast<unsigned char*>(malloc(PW * PH * 4));
    const float unit[] = {-1, -1, 1, -1, -1, 1, 1, 1}, pos[] = {0, 0, PW, 0, 0, PH, PW, PH}, uv[] = {0, 0, 1, 0, 0, 1, 1, 1};
    static const char* const kVs = "#version 100\nprecision mediump float;\nuniform highp vec4 sk_RTAdjust;\nuniform highp mat3 uCoordTransformMatrix_0_Stage0;\n"
            "attribute highp vec2 position;\nattribute highp vec2 localCoord;\nvarying highp vec2 vT;\nvoid main() {\n"
            "highp vec2 _tmp_0_position = position; { vT = (uCoordTransformMatrix_0_Stage0 * vec3(localCoord, 1.0)).xy; }\n"
            "gl_Position = vec4(_tmp_0_position.x, _tmp_0_position.y, 0.0, 1.0);\n%s"
            "gl_Position = vec4(gl_Position.xy * sk_RTAdjust.xz + gl_Position.ww * sk_RTAdjust.yw, 0.0, gl_Position.w);\n}";
    static const char* const kStart = "#version 100\n#extension GL_OES_EGL_image_external : require\nprecision mediump float;\nuniform highp float u_skRTHeight;\n"
            "uniform highp vec4 uinnerRect_Stage2; uniform mediump vec2 uradiusPlusHalf_Stage2; uniform samplerExternalOES uTextureSampler_0_Stage1; varying highp vec2 vT;\n"
            "void main() {\nhighp vec4 sk_FragCoord = vec4(gl_FragCoord.x, u_skRTHeight - gl_FragCoord.y, gl_FragCoord.z, gl_FragCoord.w);\n"
            "mediump vec4 output_Stage1; { output_Stage1 = texture2D(uTextureSampler_0_Stage1, vT); }\n"
            "mediump vec4 output_Stage2; { %soutput_Stage2 = vec4(alpha); }\n{ gl_FragColor = output_Stage1 * output_Stage2; }\n}";
    static const struct { const char* name; const char* body; } kOwn[] = {
        {"all corners", "highp vec2 dxy0 = uinnerRect_Stage2.xy - sk_FragCoord.xy; highp vec2 dxy1 = sk_FragCoord.xy - uinnerRect_Stage2.zw; highp vec2 dxy = max(max(dxy0, dxy1), 0.0); mediump float alpha = clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"top left", "highp vec2 dxy = max(uinnerRect_Stage2.xy - sk_FragCoord.xy, 0.0); mediump float rightAlpha = clamp(uinnerRect_Stage2.z - sk_FragCoord.x, 0.0, 1.0); mediump float bottomAlpha = clamp(uinnerRect_Stage2.w - sk_FragCoord.y, 0.0, 1.0); mediump float alpha = (bottomAlpha * rightAlpha) * clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"top right", "highp vec2 dxy = max(vec2(sk_FragCoord.x - uinnerRect_Stage2.z, uinnerRect_Stage2.y - sk_FragCoord.y), 0.0); mediump float leftAlpha = clamp(sk_FragCoord.x - uinnerRect_Stage2.x, 0.0, 1.0); mediump float bottomAlpha = clamp(uinnerRect_Stage2.w - sk_FragCoord.y, 0.0, 1.0); mediump float alpha = (bottomAlpha * leftAlpha) * clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"bottom right", "highp vec2 dxy = max(sk_FragCoord.xy - uinnerRect_Stage2.zw, 0.0); mediump float leftAlpha = clamp(sk_FragCoord.x - uinnerRect_Stage2.x, 0.0, 1.0); mediump float topAlpha = clamp(sk_FragCoord.y - uinnerRect_Stage2.y, 0.0, 1.0); mediump float alpha = (topAlpha * leftAlpha) * clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"bottom left", "highp vec2 dxy = max(vec2(uinnerRect_Stage2.x - sk_FragCoord.x, sk_FragCoord.y - uinnerRect_Stage2.w), 0.0); mediump float rightAlpha = clamp(uinnerRect_Stage2.z - sk_FragCoord.x, 0.0, 1.0); mediump float topAlpha = clamp(sk_FragCoord.y - uinnerRect_Stage2.y, 0.0, 1.0); mediump float alpha = (topAlpha * rightAlpha) * clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"left", "highp vec2 dxy0 = uinnerRect_Stage2.xy - sk_FragCoord.xy; highp float dy1 = sk_FragCoord.y - uinnerRect_Stage2.w; highp vec2 dxy = max(vec2(dxy0.x, max(dxy0.y, dy1)), 0.0); mediump float rightAlpha = clamp(uinnerRect_Stage2.z - sk_FragCoord.x, 0.0, 1.0); mediump float alpha = rightAlpha * clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"top", "highp vec2 dxy0 = uinnerRect_Stage2.xy - sk_FragCoord.xy; highp float dx1 = sk_FragCoord.x - uinnerRect_Stage2.z; highp vec2 dxy = max(vec2(max(dxy0.x, dx1), dxy0.y), 0.0); mediump float bottomAlpha = clamp(uinnerRect_Stage2.w - sk_FragCoord.y, 0.0, 1.0); mediump float alpha = bottomAlpha * clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"right", "highp float dy0 = uinnerRect_Stage2.y - sk_FragCoord.y; highp vec2 dxy1 = sk_FragCoord.xy - uinnerRect_Stage2.zw; highp vec2 dxy = max(vec2(dxy1.x, max(dy0, dxy1.y)), 0.0); mediump float leftAlpha = clamp(sk_FragCoord.x - uinnerRect_Stage2.x, 0.0, 1.0); mediump float alpha = leftAlpha * clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"bottom", "highp float dx0 = uinnerRect_Stage2.x - sk_FragCoord.x; highp vec2 dxy1 = sk_FragCoord.xy - uinnerRect_Stage2.zw; highp vec2 dxy = max(vec2(max(dx0, dxy1.x), dxy1.y), 0.0); mediump float topAlpha = clamp(sk_FragCoord.y - uinnerRect_Stage2.y, 0.0, 1.0); mediump float alpha = topAlpha * clamp(uradiusPlusHalf_Stage2.x * (1.0 - length(dxy * uradiusPlusHalf_Stage2.y)), 0.0, 1.0); "},
        {"straight edges only", "mediump float rightAlpha = clamp(uinnerRect_Stage2.z - sk_FragCoord.x, 0.0, 1.0); mediump float bottomAlpha = clamp(uinnerRect_Stage2.w - sk_FragCoord.y, 0.0, 1.0); mediump float alpha = rightAlpha * bottomAlpha; "},
    };
    constexpr int kOwnCount = sizeof(kOwn) / sizeof(kOwn[0]);
    int own = 0;
    for (GLenum type : {(GLenum)GL_MEDIUM_FLOAT, (GLenum)GL_HIGH_FLOAT}) {
        GLint range[2], bits; glGetShaderPrecisionFormat(GL_FRAGMENT_SHADER, type, range, &bits);
        printf("program precision %#x: range %d %d, %d bits\n", type, range[0], range[1], bits);
    }
    FILE* f = fopen(file, "rb"); CHECK(f != nullptr);
    int32_t head[2], loaded = 0, refused = 0;
    while (own < 2 * kOwnCount || fread(head, 4, 2, f) == 2) {
        GLuint p = glCreateProgram();
        if (own < 2 * kOwnCount) {
            char src[3000], vs[1500]; const int i = own / 2;
            snprintf(src, sizeof(src), kStart, kOwn[i].body); snprintf(vs, sizeof(vs), kVs, own & 1 ? "gl_PointSize = 1.0;\n" : "");
            glAttachShader(p, shader(GL_VERTEX_SHADER, vs)); glAttachShader(p, shader(GL_FRAGMENT_SHADER, src)); glLinkProgram(p);
            GLenum fmt; GLsizei length = 0; static uint8_t bytes[100000]; glGetProgramBinary(p, sizeof(bytes), &length, &fmt, bytes);
            printf("\nOWN %s%s; ", kOwn[i].name, own & 1 ? ", with point size" : ""); head[0] = -1; head[1] = length; own++;
        } else {
            void* bin = malloc(head[1]); CHECK(fread(bin, 1, head[1], f) == (size_t)head[1]);
            glProgramBinary(p, 0x9130, bin, head[1]); free(bin);
        }
        GLint ok = 0; glGetProgramiv(p, GL_LINK_STATUS, &ok); glGetError();
        if (!ok) { refused++; glDeleteProgram(p); continue; }
        loaded++;
        GLint count = 0, size; GLenum type; char name[128]; bool external = false;
        glUseProgram(p);
        for (int pass = 0; pass < 2; pass++) {
            glGetProgramiv(p, GL_ACTIVE_UNIFORMS, &count);
            for (int i = 0; i < count; i++) {
                glGetActiveUniform(p, i, sizeof(name), nullptr, &size, &type, name);
                const GLint l = glGetUniformLocation(p, name);
                if (type == GL_SAMPLER_EXTERNAL_OES) external = true;
                if (!pass) continue;
                printf(" %s:%x", name, type);
                if (!strcmp(name, "sk_RTAdjust")) glUniform4f(l, 2.f / PW, -1, 2.f / PH, -1);
                else if (type == GL_FLOAT_MAT3) { const float m[] = {1, 0, 0, 0, 1, 0, 0, 0, 1}; glUniformMatrix3fv(l, 1, GL_FALSE, m); }
                else if (strstr(name, "innerRect")) glUniform4f(l, 8, 8, PW - 8, PH - 8);
                else if (strstr(name, "radiusPlusHalf")) glUniform2f(l, 8.5f, 1 / 8.5f);
                else if (!strcmp(name, "u_skRTHeight")) glUniform1f(l, PH);
                else if (type == GL_FLOAT_VEC4) glUniform4f(l, 0, 0, 1, 1);
                else if (type == GL_FLOAT_VEC2) glUniform2f(l, 1, 1);
                else if (type == GL_FLOAT) glUniform1f(l, 1);
                else if (type == GL_FLOAT_MAT4) { const float m[] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1}; glUniformMatrix4fv(l, 1, GL_FALSE, m); }
            }
            if (!external) break;
            if (!pass) printf("program %d (%d bytes):", head[0], head[1]);
        }
        if (!external) { glDeleteProgram(p); continue; }
        glGetProgramiv(p, GL_ACTIVE_ATTRIBUTES, &count);
        for (int i = 0; i < 8; i++) glDisableVertexAttribArray(i);
        GLint where = -1;
        for (int i = 0; i < count; i++) {
            glGetActiveAttrib(p, i, sizeof(name), nullptr, &size, &type, name);
            const GLint l = glGetAttribLocation(p, name);
            printf(" [%s:%x]", name, type);
            if (l < 0) continue;
            if (strstr(name, "osition")) { where = l; glEnableVertexAttribArray(l); glVertexAttribPointer(l, 2, GL_FLOAT, GL_FALSE, 0, pos); }
            else if (strstr(name, "oord")) { glEnableVertexAttribArray(l); glVertexAttribPointer(l, 2, GL_FLOAT, GL_FALSE, 0, uv); }
            else if (strstr(name, "omain")) glVertexAttrib4f(l, 0, 0, 1, 1);
            else glVertexAttrib4f(l, 1, 1, 1, 1);
        }
        printf("\n   ");
        static const char* const kWays[] = {"alone", "after noise", "RGBA picture", "alone again", "after noise again"};
        for (int w = 0; w < 5; w++) {
            glClearColor(0, 0, 0, 1); glClear(GL_COLOR_BUFFER_BIT); glEnable(GL_BLEND); glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
            if (w == 1 || w == 4) {
                GLint on[8]; for (int i = 0; i < 8; i++) glGetVertexAttribiv(i, GL_VERTEX_ATTRIB_ARRAY_ENABLED, &on[i]);
                for (int i = 1; i < 8; i++) glDisableVertexAttribArray(i);
                glUseProgram(noise); glEnableVertexAttribArray(0); glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, unit); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                for (int i = 0; i < 8; i++) if (on[i]) { glEnableVertexAttribArray(i); glVertexAttribPointer(i, 2, GL_FLOAT, GL_FALSE, 0, i == where ? pos : uv); }
                glUseProgram(p);
            }
            glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex[w == 2]); glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glReadPixels(0, 0, PW, PH, GL_RGBA, GL_UNSIGNED_BYTE, px);
            const unsigned char* m = px + 4 * (PW * PH / 2 + PW / 2 + 5); int bad = 0;
            for (int k = 0; k < PW * PH; k++) bad += !near(px + 4 * k, m[0], m[1], m[2]);
            printf(" %s: %d bad (%d,%d,%d) |", kWays[w], bad, m[0], m[1], m[2]);
        }
        printf(" error %#x\n", glGetError()); fflush(stdout); glDeleteProgram(p);
    }
    printf("loaded %d, refused %d\n", loaded, refused);
}

int main(int argc, char** argv) {
    const char* mode = argc > 1 ? argv[1] : "load";
    if (!strcmp(mode, "load")) { int bad = load(); puts(bad ? "GLTEST_FAILED" : "GLTEST_OK"); return bad != 0; }
    step("eglGetDisplay"); EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY); CHECK(d != EGL_NO_DISPLAY);
    EGLint major = 0, minor = 0; double t = now();
    step("eglInitialize"); CHECK(eglInitialize(d, &major, &minor));
    printf("EGL %d.%d in %.1f ms\nvendor     %s\nversion    %s\nextensions %s\n", major, minor, now() - t,
            eglQueryString(d, EGL_VENDOR), eglQueryString(d, EGL_VERSION), eglQueryString(d, EGL_EXTENSIONS));
    EGLint n = 0; CHECK(eglGetConfigs(d, nullptr, 0, &n)); printf("configs    %d\n", n);
    if (!strcmp(mode, "draw")) draw(d);
    if (!strcmp(mode, "ext")) { ext(d, 3); printf("EXT_END\n"); return 0; }
    if (!strcmp(mode, "progs")) { progs(d, "/data/local/tmp/progs.bin"); printf("PROGS_END\n"); return 0; }
    if (!strcmp(mode, "essl3")) { essl3(d); printf("ESSL3_END\n"); return 0; }
    if (!strcmp(mode, "yuv")) { yuv(d); printf("YUV_END\n"); return 0; }
    if (!strcmp(mode, "red")) { red(d, 3); red(d, 2); }
    step("eglTerminate"); CHECK(eglTerminate(d));
    puts("GLTEST_OK");
    return 0;
}
