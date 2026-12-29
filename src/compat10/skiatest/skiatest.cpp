// compat10_skiatest [source]: Android's Skia draw flat YV12 picture (like video) with different clips
// every pixel inside must be same colour. "source" print the programs Skia make
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <GrBackendSurface.h>
#include <GrContext.h>
#include <SkCanvas.h>
#include <SkGradientShader.h>
#include <SkImage.h>
#include <SkRRect.h>
#include <SkSurface.h>
#include <gl/GrGLInterface.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <string>
#include <ui/GraphicBuffer.h>

static const int W = 540, H = 924;
static bool gPrint, gOpaque;
static std::string gLast;
static void GL_APIENTRY source(GLuint s, GLsizei n, const char* const* text, const GLint* length) {
    gLast.clear();
    for (int i = 0; i < n; i++) gLast += length ? std::string(text[i], length[i]) : text[i];
    if (gPrint) printf("---- program part\n%s\n----\n", gLast.c_str());
    glShaderSource(s, n, text, length);
}

int main(int argc, char** argv) {
    gPrint = argc > 1 && !strcmp(argv[1], "source");
    EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY); eglInitialize(d, nullptr, nullptr);
    const EGLint ca[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_STENCIL_SIZE, 8, EGL_NONE};
    const EGLint sa[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE}, xa[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLConfig c; EGLint n = 0; eglChooseConfig(d, ca, &c, 1, &n);
    EGLSurface s = eglCreatePbufferSurface(d, c, sa); EGLContext x = eglCreateContext(d, c, EGL_NO_CONTEXT, xa);
    if (!eglMakeCurrent(d, s, s, x)) { printf("no context\nSKIATEST_FAILED\n"); return 1; }

    android::sp<android::GraphicBuffer> b = new android::GraphicBuffer(576, 1024, 842094169, 1, 0x133, "skiatest");
    uint8_t* p = nullptr; b->lock(0x33, reinterpret_cast<void**>(&p));
    if (p == nullptr) { printf("no picture\nSKIATEST_FAILED\n"); return 1; }
    memset(p, 120, 576 * 1024); memset(p + 576 * 1024, 90, 288 * 512); memset(p + 576 * 1024 + 288 * 512, 160, 288 * 512); b->unlock();
    const EGLint ia[] = {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE};
    EGLImageKHR im = eglCreateImageKHR(d, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, static_cast<EGLClientBuffer>(b->getNativeBuffer()), ia);
    GLuint t; glGenTextures(1, &t); glBindTexture(GL_TEXTURE_EXTERNAL_OES, t); glEGLImageTargetTexture2DOES(GL_TEXTURE_EXTERNAL_OES, im);

    sk_sp<const GrGLInterface> gl(GrGLCreateNativeInterface());
    const_cast<GrGLInterface*>(gl.get())->fFunctions.fShaderSource = source;
    GrContextOptions options; options.fPreferExternalImagesOverES3 = true; options.fDisableDistanceFieldPaths = true;  // same as hwui
    sk_sp<GrContext> gr = GrContext::MakeGL(gl, options);
    GrGLFramebufferInfo fb; fb.fFBOID = 0; fb.fFormat = GL_RGBA8;
    sk_sp<SkSurface> out = SkSurface::MakeFromBackendRenderTarget(gr.get(), GrBackendRenderTarget(W, H, 0, 8, fb), kBottomLeft_GrSurfaceOrigin,
            kRGBA_8888_SkColorType, nullptr, nullptr);
    GrGLTextureInfo ti; ti.fTarget = GL_TEXTURE_EXTERNAL_OES; ti.fID = t; ti.fFormat = GL_RGBA8;
    sk_sp<SkImage> image = SkImage::MakeFromTexture(gr.get(), GrBackendTexture(576, 1024, GrMipMapped::kNo, ti), kTopLeft_GrSurfaceOrigin,
            kRGBA_8888_SkColorType, kPremul_SkAlphaType, nullptr);
    if (!out || !image) { printf("no surface or image\nSKIATEST_FAILED\n"); return 1; }

    static const struct { const char* name; float r[4]; float inset; bool aa; } kClips[] = {
        {"no clip", {0, 0, 0, 0}, 0, false}, {"all corners", {16, 16, 16, 16}, 0, true}, {"all corners, inside", {16, 16, 16, 16}, 4.5f, true},
        {"top corners", {16, 16, 0, 0}, 0, true}, {"bottom corners", {0, 0, 16, 16}, 0, true}, {"left corners", {16, 0, 0, 16}, 0, true},
        {"right corners", {0, 16, 16, 0}, 0, true}, {"top left", {16, 0, 0, 0}, 0, true}, {"top right", {0, 16, 0, 0}, 0, true},
        {"bottom right", {0, 0, 16, 0}, 0, true}, {"bottom left", {0, 0, 0, 16}, 0, true}, {"rectangle, inside", {0, 0, 0, 0}, 4.5f, true},
        {"all corners, hard edge", {16, 16, 16, 16}, 0, false}};
    unsigned char* px = static_cast<unsigned char*>(malloc(W * H * 4));
    int all = 0;
  for (int opaque = 1; opaque >= 0; opaque--) { gOpaque = opaque; printf("%s\n", opaque ? "OPAQUE VIEW (Src)" : "ORDINARY (SrcOver)");
    for (const auto& k : kClips) for (int half = 0; half < 2; half++) {
        if (gPrint) printf("==== %s%s\n", k.name, half ? ", half transparent" : "");
        SkCanvas* q = out->getCanvas(); int bad = 0; const unsigned char* m = px + 4 * (W * H / 2 + W / 2);
        for (int round = 0; round < 3; round++) {
            q->clear(SK_ColorBLACK);
            for (int i = 0; i < 300; i++) {  // other things below, so GPU register is not empty
                SkPaint o; o.setColor(SkColorSetARGB(120, i * 37, i * 91, i * 13)); o.setAntiAlias(true);
                q->drawCircle((i * 83) % W, (i * 131) % H, 40 + i % 30, o);
            }
            if (half) q->clear(SK_ColorBLACK);
            q->save();
            const float i = k.inset; const SkRect r = SkRect::MakeLTRB(i, i, W - i, H - i);
            const SkVector radii[4] = {{k.r[0], k.r[0]}, {k.r[1], k.r[1]}, {k.r[2], k.r[2]}, {k.r[3], k.r[3]}};
            SkRRect rr; rr.setRectRadii(r, radii);
            if (half || strcmp(k.name, "no clip")) q->clipRRect(rr, SkClipOp::kIntersect, k.aa);
            q->scale(W / 576.f, H / 1024.f);
            SkPaint paint; paint.setFilterQuality(kLow_SkFilterQuality); if (half) paint.setAlpha(128); if (gOpaque) paint.setBlendMode(SkBlendMode::kSrc);
            q->drawImage(image.get(), 0, 0, &paint);
            q->restore(); out->flush();
            glPixelStorei(GL_PACK_ALIGNMENT, 4); glPixelStorei(GL_PACK_ROW_LENGTH, 0);
            glBindFramebuffer(GL_FRAMEBUFFER, 0); glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, px); gr->resetContext();
            for (int y = 24; y < H - 24; y++) for (int j = 24; j < W - 24; j++) for (int l = 0; l < 3; l++) {
                static const int kWant[2][3] = {{60, 139, 185}, {30, 70, 93}};
                if (abs(px[4 * (y * W + j) + l] - kWant[half][l]) > 4) { bad++; break; }
            }
        }
        all += bad;
        printf("%-24s %-16s %7d bad pixels, middle (%d,%d,%d)\n", k.name, half ? "half transparent" : "", bad, m[0], m[1], m[2]); fflush(stdout);
    }
  }
    printf("GL error %#x, all %d\n%s\n", glGetError(), all, all ? "SKIATEST_NOISE" : "SKIATEST_OK");
    fflush(stdout); _exit(0);
}
