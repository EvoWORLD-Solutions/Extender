// compat10: ASurfaceControl on KitKat, instead of surface_control.cpp
//
// KitKat SurfaceFlinger allow layer only for system program and take no single buffer. so layers are in this
// process: one thread keep tree of each window, draw visible buffers by OpenGL into window, then report
// transaction as done. cost: one more full screen GPU pass, no CPU copy
//
// not possible: layer over window that app itself draw too (only one producer can connect to window)
// ignored: HDR metadata, data space, damage, TRANSFORM_INVERSE_DISPLAY
#define LOG_TAG "KkSurfaceControl"
#define EGL_EGLEXT_PROTOTYPES
#define GL_GLEXT_PROTOTYPES

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <android/native_window.h>
#include <android/surface_control.h>
#include <gui/Surface.h>
#include <log/log.h>
#include <ui/Fence.h>
#include <ui/GraphicBuffer.h>
#include <ui/PixelFormat.h>
#include <ui/Rect.h>
#include <utils/AndroidThreads.h>
#include <utils/RefBase.h>
#include <utils/Timers.h>

#include <algorithm>
#include <chrono>
#include <condition_variable>
#include <deque>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <thread>
#include <unordered_map>
#include <vector>

using namespace android;

#define CHECK_NOT_NULL(name) \
    LOG_ALWAYS_FATAL_IF(name == nullptr, "nullptr passed as " #name " argument");
#define CHECK_VALID_RECT(name)                                     \
    LOG_ALWAYS_FATAL_IF(!static_cast<const Rect&>(name).isValid(), \
                        "invalid arg passed as " #name " argument");

namespace {

// window that layers are drawn into. compositor thread only
struct Output : public LightRefBase<Output> {
    sp<Surface> window;
    EGLSurface surface = EGL_NO_SURFACE;
    sp<Fence> lastFrame;  // signal when GPU does not read buffer of last frame any more
    bool reported = false;
};

}  // namespace

// one layer. compositor thread only, except reference count
struct ASurfaceControl : public RefBase {
    ASurfaceControl* parent = nullptr;
    std::vector<sp<ASurfaceControl>> children;
    sp<Output> output;  // only for layer made from window

    bool visible = true;
    int32_t z = 0;
    sp<GraphicBuffer> buffer;
    bool drawn = false;  // buffer was in a frame
    Rect source = Rect::INVALID_RECT;
    Rect destination = Rect::INVALID_RECT;
    int32_t transform = 0;
    bool opaque = false;
    float alpha = 1;
    float color[4] = {0, 0, 0, 0};

    Output* getOutput() const {
        const ASurfaceControl* l = this;
        while (l->parent != nullptr) l = l->parent;
        return l->output.get();
    }

    void setParent(ASurfaceControl* to) {
        const sp<ASurfaceControl> self(this);  // old parent can have last reference
        if (parent != nullptr) {
            auto& c = parent->children;
            c.erase(std::remove(c.begin(), c.end(), self), c.end());
        }
        parent = to;
        if (to != nullptr) to->children.push_back(self);
    }

protected:
    ~ASurfaceControl() override;
};

struct ASurfaceTransactionStats {
    struct Layer {
        int64_t acquireTime = -1;
        sp<Fence> previousRelease;
    };
    std::unordered_map<ASurfaceControl*, Layer> layers;
    int64_t latchTime = -1;
    sp<Fence> present;
};

struct ASurfaceTransaction {
    static constexpr nsecs_t LEAD = 8000000;  // draw this much before the time app want to see it

    struct Buffer {
        sp<GraphicBuffer> buffer;
        sp<Fence> acquire;
    };
    std::vector<sp<ASurfaceControl>> touched;
    std::vector<std::function<void()>> changes;
    std::map<ASurfaceControl*, Buffer> buffers;
    std::vector<std::pair<void*, ASurfaceTransaction_OnComplete>> callbacks;
    nsecs_t presentTime = 0;
    ASurfaceTransactionStats stats;

    // keep layer alive until transaction is done
    ASurfaceControl* use(ASurfaceControl* layer) {
        for (const auto& t : touched) {
            if (t.get() == layer) return layer;
        }
        touched.emplace_back(layer);
        return layer;
    }

    bool isReady() const {
        for (const auto& b : buffers) {
            if (b.second.acquire != nullptr && b.second.acquire->wait(0) != NO_ERROR) return false;
        }
        return presentTime <= systemTime(SYSTEM_TIME_MONOTONIC) + LEAD;
    }
};

namespace {

class Compositor {
public:
    // never destroyed, thread run until process end
    static Compositor& get() {
        static Compositor* const instance = new Compositor();
        return *instance;
    }

    // run in order with transactions
    void post(std::function<void()> task) { add(Item{std::move(task), nullptr}); }

    void apply(std::shared_ptr<ASurfaceTransaction> transaction) { add(Item{nullptr, std::move(transaction)}); }

    // below here: compositor thread only

    // layers of same window share output
    sp<Output> outputFor(const sp<Surface>& window) {
        const sp<IBinder> queue = IInterface::asBinder(window->getIGraphicBufferProducer());
        for (const auto& r : mRoots) {
            if (IInterface::asBinder(r.first->window->getIGraphicBufferProducer()) == queue) return r.first;
        }
        const sp<Output> output = new Output();
        output->window = window;
        return output;
    }

    void addRoot(ASurfaceControl* root) { mRoots[root->output.get()].push_back(root); }

    void removeRoot(ASurfaceControl* root) {
        const auto it = mRoots.find(root->output.get());
        if (it == mRoots.end()) return;
        auto& roots = it->second;
        roots.erase(std::remove(roots.begin(), roots.end(), root), roots.end());
        if (!roots.empty()) return;
        mRoots.erase(it);
        mDirty.erase(root->output.get());
        disconnect(root->output.get());
    }

private:
    struct Item {
        std::function<void()> task;
        std::shared_ptr<ASurfaceTransaction> transaction;
    };
    struct Image {
        sp<GraphicBuffer> buffer;
        EGLImageKHR image = EGL_NO_IMAGE_KHR;
        GLuint texture = 0;
        uint32_t lastUsed = 0;
    };
    struct Program {
        GLuint id = 0;
        GLint alpha = -1, color = -1;
    };

    std::mutex mMutex;
    std::condition_variable mCondition;
    std::deque<Item> mQueue;

    // compositor thread only
    EGLDisplay mDisplay = EGL_NO_DISPLAY;
    EGLConfig mConfig = nullptr;
    EGLContext mContext = EGL_NO_CONTEXT;
    EGLSurface mPbuffer = EGL_NO_SURFACE;
    Program mTextured, mTexturedOpaque, mPlain;
    std::map<uint64_t, Image> mImages;
    std::map<Output*, std::vector<ASurfaceControl*>> mRoots;  // layers made from each window
    std::set<Output*> mDirty;
    uint32_t mFrame = 0;
    int mWidth = 0, mHeight = 0;

    Compositor() { std::thread([this] { run(); }).detach(); }

    void add(Item item) {
        {
            std::lock_guard<std::mutex> lock(mMutex);
            mQueue.push_back(std::move(item));
        }
        mCondition.notify_one();
    }

    bool next(Item* out, bool onlyReady) {
        std::unique_lock<std::mutex> lock(mMutex);
        if (mQueue.empty() && !onlyReady) {
            if (!mCondition.wait_for(lock, std::chrono::milliseconds(500), [this] { return !mQueue.empty(); })) {
                lock.unlock();
                dropImages(0);  // idle. free memory of old buffers
                lock.lock();
                mCondition.wait(lock, [this] { return !mQueue.empty(); });
            }
        }
        if (mQueue.empty()) return false;
        if (onlyReady && mQueue.front().transaction && !mQueue.front().transaction->isReady()) return false;
        *out = std::move(mQueue.front());
        mQueue.pop_front();
        return true;
    }

    void run() {
        pthread_setname_np(pthread_self(), "KkCompositor");
        androidSetThreadPriority(0, PRIORITY_URGENT_DISPLAY);
        const bool ok = init();
        ALOGE_IF(!ok, "no OpenGL, layers stay invisible: 0x%x", eglGetError());
        for (;;) {
            // everything ready goes in one frame, same as SurfaceFlinger at vsync
            std::vector<std::shared_ptr<ASurfaceTransaction>> done;
            bool first = true;
            for (Item item; next(&item, !first); first = false) {
                if (item.task) {
                    item.task();
                } else {
                    latch(*item.transaction);
                    done.push_back(std::move(item.transaction));
                }
                item = Item();  // can delete layer. must be here, on this thread
            }
            std::set<Output*> outputs;
            outputs.swap(mDirty);
            std::map<Output*, sp<Fence>> frames;
            for (Output* o : outputs) {
                if (ok && draw(o)) frames[o] = o->lastFrame;
            }
            if (!outputs.empty()) dropImages(30);
            for (const auto& t : done) {
                for (const auto& l : t->touched) {
                    const auto f = frames.find(l->getOutput());
                    if (f != frames.end()) t->stats.present = f->second;
                }
                for (const auto& c : t->callbacks) c.second(c.first, &t->stats);
            }
        }
    }

    void latch(ASurfaceTransaction& t) {
        const nsecs_t early = t.presentTime - ASurfaceTransaction::LEAD - systemTime(SYSTEM_TIME_MONOTONIC);
        if (t.presentTime > 0 && early > 0) {
            std::this_thread::sleep_for(std::chrono::nanoseconds(std::min<nsecs_t>(early, 1000000000)));
        }
        for (const auto& l : t.touched) t.stats.layers[l.get()];
        for (auto& b : t.buffers) {
            // wait on CPU. eglWaitSync made this driver stop the GPU
            if (b.second.acquire != nullptr) b.second.acquire->waitForever("KkSurfaceControl");
            t.stats.layers[b.first].acquireTime = systemTime(SYSTEM_TIME_MONOTONIC);
        }
        for (const auto& l : t.touched) markDirty(l.get());  // where layers were
        for (auto& b : t.buffers) {
            ASurfaceControl* const layer = b.first;
            Output* const output = layer->getOutput();
            if (layer->buffer != nullptr && layer->drawn && output != nullptr) {
                t.stats.layers[layer].previousRelease = output->lastFrame;
            }
            layer->buffer = b.second.buffer;
            layer->drawn = false;
        }
        for (const auto& change : t.changes) change();
        t.changes.clear();
        for (const auto& l : t.touched) markDirty(l.get());  // where they are now
        t.stats.latchTime = systemTime(SYSTEM_TIME_MONOTONIC);
    }

    void markDirty(ASurfaceControl* layer) {
        Output* const output = layer->getOutput();
        if (output != nullptr) mDirty.insert(output);
    }

    void disconnect(Output* output) {
        if (output->surface == EGL_NO_SURFACE) return;
        eglMakeCurrent(mDisplay, mPbuffer, mPbuffer, mContext);
        eglDestroySurface(mDisplay, output->surface);  // now others can use the window again
        output->surface = EGL_NO_SURFACE;
    }

    static GLuint shader(GLenum type, const char* source) {
        const GLuint s = glCreateShader(type);
        glShaderSource(s, 1, &source, nullptr);
        glCompileShader(s);
        GLint ok = 0;
        glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
        if (!ok) {
            char log[512] = "";
            glGetShaderInfoLog(s, sizeof(log), nullptr, log);
            ALOGE("shader: %s", log);
        }
        return s;
    }

    static Program program(const char* fragment) {
        static const char* const vertex =
                "attribute vec2 position; attribute vec2 coord; varying highp vec2 uv;"
                "void main() { gl_Position = vec4(position, 0.0, 1.0); uv = coord; }";
        Program p;
        p.id = glCreateProgram();
        glAttachShader(p.id, shader(GL_VERTEX_SHADER, vertex));
        glAttachShader(p.id, shader(GL_FRAGMENT_SHADER, fragment));
        glBindAttribLocation(p.id, 0, "position");
        glBindAttribLocation(p.id, 1, "coord");
        glLinkProgram(p.id);
        p.alpha = glGetUniformLocation(p.id, "alpha");
        p.color = glGetUniformLocation(p.id, "color");
        return p;
    }

    bool init() {
        mDisplay = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (!eglInitialize(mDisplay, nullptr, nullptr)) return false;
        const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 0, EGL_NONE};
        EGLint count = 0;
        if (!eglChooseConfig(mDisplay, want, &mConfig, 1, &count) || count < 1) return false;
        const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
        mContext = eglCreateContext(mDisplay, mConfig, EGL_NO_CONTEXT, version);
        const EGLint size[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
        mPbuffer = eglCreatePbufferSurface(mDisplay, mConfig, size);
        if (!eglMakeCurrent(mDisplay, mPbuffer, mPbuffer, mContext)) return false;
        mTextured = program("#extension GL_OES_EGL_image_external : require\n"
                "precision mediump float; varying highp vec2 uv; uniform samplerExternalOES image; uniform float alpha;"
                "void main() { gl_FragColor = texture2D(image, uv) * alpha; }");
        mTexturedOpaque = program("#extension GL_OES_EGL_image_external : require\n"
                "precision mediump float; varying highp vec2 uv; uniform samplerExternalOES image; uniform float alpha;"
                "void main() { gl_FragColor = vec4(texture2D(image, uv).rgb * alpha, alpha); }");
        mPlain = program("precision mediump float; uniform vec4 color; void main() { gl_FragColor = color; }");
        glEnableVertexAttribArray(0);
        glEnableVertexAttribArray(1);
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
        return true;
    }

    const Image* image(const sp<GraphicBuffer>& buffer) {
        Image& i = mImages[buffer->getId()];
        i.lastUsed = mFrame;
        if (i.texture != 0) return &i;
        i.buffer = buffer;
        const EGLint attributes[] = {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE};
        i.image = eglCreateImageKHR(mDisplay, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID,
                static_cast<EGLClientBuffer>(buffer->getNativeBuffer()), attributes);
        if (i.image == EGL_NO_IMAGE_KHR) {
            ALOGE("buffer %ux%u format %d cannot be drawn: 0x%x", buffer->getWidth(), buffer->getHeight(),
                    buffer->getPixelFormat(), eglGetError());
            mImages.erase(buffer->getId());
            return nullptr;
        }
        glGenTextures(1, &i.texture);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, i.texture);
        glEGLImageTargetTexture2DOES(GL_TEXTURE_EXTERNAL_OES, i.image);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        return &i;
    }

    // forget image that last frames did not use
    void dropImages(uint32_t age) {
        for (auto it = mImages.begin(); it != mImages.end();) {
            if (mFrame - it->second.lastUsed <= age) {
                ++it;
                continue;
            }
            glDeleteTextures(1, &it->second.texture);
            eglDestroyImageKHR(mDisplay, it->second.image);
            it = mImages.erase(it);
        }
    }

    bool draw(Output* output) {
        const auto it = mRoots.find(output);
        if (it == mRoots.end()) return false;
        if (output->surface == EGL_NO_SURFACE) {
            output->surface = eglCreateWindowSurface(mDisplay, mConfig, output->window.get(), nullptr);
            if (output->surface == EGL_NO_SURFACE) {
                ALOGE_IF(!output->reported, "window not available (already drawn into?): 0x%x", eglGetError());
                output->reported = true;
                return false;
            }
        }
        if (!eglMakeCurrent(mDisplay, output->surface, output->surface, mContext)) {
            ALOGE("eglMakeCurrent: 0x%x", eglGetError());
            disconnect(output);
            return false;
        }
        mFrame++;
        eglQuerySurface(mDisplay, output->surface, EGL_WIDTH, &mWidth);
        eglQuerySurface(mDisplay, output->surface, EGL_HEIGHT, &mHeight);
        glViewport(0, 0, mWidth, mHeight);
        glDisable(GL_SCISSOR_TEST);
        glClearColor(0, 0, 0, 0);
        glClear(GL_COLOR_BUFFER_BIT);
        glEnable(GL_SCISSOR_TEST);
        const Rect all(mWidth, mHeight);
        for (ASurfaceControl* root : it->second) {
            if (root->parent == nullptr) drawLayer(root, all, all, 1);
        }
        if (!eglSwapBuffers(mDisplay, output->surface)) {
            ALOGE("eglSwapBuffers: 0x%x", eglGetError());  // normally window is gone
            disconnect(output);
            return false;
        }
        output->lastFrame = fence();
        return true;
    }

    // signal when GPU finished everything until now. null = finished already
    sp<Fence> fence() {
        const EGLSyncKHR sync = eglCreateSyncKHR(mDisplay, EGL_SYNC_NATIVE_FENCE_ANDROID, nullptr);
        if (sync != EGL_NO_SYNC_KHR) {
            glFlush();
            const int fd = eglDupNativeFenceFDANDROID(mDisplay, sync);
            eglDestroySyncKHR(mDisplay, sync);
            if (fd >= 0) return new Fence(fd);
        }
        glFinish();
        return nullptr;
    }

    // area: place of parent in window, and of layer itself if no destination. clip: what can be drawn
    void drawLayer(ASurfaceControl* layer, const Rect& area, const Rect& clip, float alpha) {
        if (!layer->visible) return;
        Rect place = area;
        if (layer->destination.isValid()) {
            place = layer->destination;
            place.offsetBy(area.left, area.top);
        }
        Rect visible;
        if (!clip.intersect(place, &visible)) return;
        alpha *= layer->alpha;

        std::vector<ASurfaceControl*> children;
        for (const auto& c : layer->children) children.push_back(c.get());
        std::stable_sort(children.begin(), children.end(),
                [](const ASurfaceControl* a, const ASurfaceControl* b) { return a->z < b->z; });
        size_t i = 0;
        for (; i < children.size() && children[i]->z < 0; i++) drawLayer(children[i], place, visible, alpha);

        glScissor(visible.left, mHeight - visible.bottom, visible.getWidth(), visible.getHeight());
        if (layer->color[3] > 0) {
            const float a = layer->color[3] * alpha;
            glUseProgram(mPlain.id);
            glUniform4f(mPlain.color, layer->color[0] * a, layer->color[1] * a, layer->color[2] * a, a);
            quad(place, nullptr, a < 1);
        }
        if (layer->buffer != nullptr) {
            const Image* const img = image(layer->buffer);
            if (img != nullptr) {
                drawBuffer(layer, *img, place, alpha);
                layer->drawn = true;
            }
        }
        for (; i < children.size(); i++) drawLayer(children[i], place, visible, alpha);
    }

    void drawBuffer(const ASurfaceControl* layer, const Image& img, const Rect& place, float alpha) {
        const int w = img.buffer->getWidth(), h = img.buffer->getHeight();
        Rect src(w, h);
        if (layer->source.isValid() && !layer->source.isEmpty()) src = layer->source;

        // corner order same as quad(): top left, bottom left, top right, bottom right
        GLfloat coords[8];
        for (int i = 0; i < 4; i++) {
            float x = i / 2, y = i % 2;
            if (layer->transform & ANATIVEWINDOW_TRANSFORM_ROTATE_90) {  // undo rotation first, then mirror
                const float t = x;
                x = y;
                y = 1 - t;
            }
            if (layer->transform & ANATIVEWINDOW_TRANSFORM_MIRROR_HORIZONTAL) x = 1 - x;
            if (layer->transform & ANATIVEWINDOW_TRANSFORM_MIRROR_VERTICAL) y = 1 - y;
            coords[2 * i] = (src.left + x * src.getWidth()) / w;
            coords[2 * i + 1] = (src.top + y * src.getHeight()) / h;
        }
        const bool turned = (layer->transform & ANATIVEWINDOW_TRANSFORM_ROTATE_90) != 0;
        const bool scaled = (turned ? src.getHeight() : src.getWidth()) != place.getWidth()
                || (turned ? src.getWidth() : src.getHeight()) != place.getHeight();
        const bool opaque = layer->opaque || !hasAlpha(img.buffer->getPixelFormat());
        const Program& p = opaque ? mTexturedOpaque : mTextured;
        glUseProgram(p.id);
        glUniform1f(p.alpha, alpha);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, img.texture);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, scaled ? GL_LINEAR : GL_NEAREST);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, scaled ? GL_LINEAR : GL_NEAREST);
        quad(place, coords, !opaque || alpha < 1);
    }

    static bool hasAlpha(PixelFormat format) {
        return format == PIXEL_FORMAT_RGBA_8888 || format == PIXEL_FORMAT_BGRA_8888 || format == PIXEL_FORMAT_RGBA_FP16
                || format == PIXEL_FORMAT_RGBA_1010102 || format == PIXEL_FORMAT_RGBA_5551
                || format == PIXEL_FORMAT_RGBA_4444;
    }

    void quad(const Rect& r, const GLfloat* coords, bool blend) {
        const GLfloat left = 2.0f * r.left / mWidth - 1, right = 2.0f * r.right / mWidth - 1;
        const GLfloat top = 1 - 2.0f * r.top / mHeight, bottom = 1 - 2.0f * r.bottom / mHeight;
        const GLfloat corners[] = {left, top, left, bottom, right, top, right, bottom};
        if (blend) {
            glEnable(GL_BLEND);
        } else {
            glDisable(GL_BLEND);
        }
        glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, corners);
        glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 0, coords != nullptr ? coords : corners);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }
};

char sAppReference;  // its address mark reference given to app

ASurfaceControl* handOut(const sp<ASurfaceControl>& layer) {
    layer->incStrong(&sAppReference);
    return layer.get();
}

}  // namespace

ASurfaceControl::~ASurfaceControl() {
    for (const auto& c : children) c->parent = nullptr;
    if (output != nullptr) Compositor::get().removeRoot(this);
}

ASurfaceControl* ASurfaceControl_createFromWindow(ANativeWindow* window, const char* debug_name) {
    CHECK_NOT_NULL(window);
    CHECK_NOT_NULL(debug_name);
    ALOGI("layer for a window: %s", debug_name);
    ASurfaceControl* const out = handOut(new ASurfaceControl());
    const sp<Surface> surface = static_cast<Surface*>(window);
    Compositor::get().post([out, surface] {
        out->output = Compositor::get().outputFor(surface);
        Compositor::get().addRoot(out);
    });
    return out;
}

ASurfaceControl* ASurfaceControl_create(ASurfaceControl* parent, const char* debug_name) {
    CHECK_NOT_NULL(parent);
    CHECK_NOT_NULL(debug_name);
    const sp<ASurfaceControl> above(parent);
    ASurfaceControl* const out = handOut(new ASurfaceControl());
    Compositor::get().post([out, above] { out->setParent(above.get()); });
    return out;
}

void ASurfaceControl_release(ASurfaceControl* layer) {
    Compositor::get().post([layer] { layer->decStrong(&sAppReference); });  // layer is deleted on that thread
}

ASurfaceTransaction* ASurfaceTransaction_create() { return new ASurfaceTransaction(); }

void ASurfaceTransaction_delete(ASurfaceTransaction* t) {
    if (t == nullptr) return;
    if (t->touched.empty()) {
        delete t;
    } else {
        Compositor::get().post([t] { delete t; });  // can have last reference to layer
    }
}

void ASurfaceTransaction_apply(ASurfaceTransaction* t) {
    CHECK_NOT_NULL(t);
    auto out = std::make_shared<ASurfaceTransaction>(std::move(*t));
    *t = ASurfaceTransaction();
    Compositor::get().apply(std::move(out));
}

int64_t ASurfaceTransactionStats_getLatchTime(ASurfaceTransactionStats* stats) {
    CHECK_NOT_NULL(stats);
    return stats->latchTime;
}

int ASurfaceTransactionStats_getPresentFenceFd(ASurfaceTransactionStats* stats) {
    CHECK_NOT_NULL(stats);
    return stats->present != nullptr ? stats->present->dup() : -1;
}

void ASurfaceTransactionStats_getASurfaceControls(ASurfaceTransactionStats* stats, ASurfaceControl*** outControls,
                                                  size_t* outSize) {
    CHECK_NOT_NULL(stats);
    CHECK_NOT_NULL(outControls);
    CHECK_NOT_NULL(outSize);
    ASurfaceControl** const list = new ASurfaceControl*[stats->layers.size()];
    size_t i = 0;
    for (const auto& l : stats->layers) list[i++] = l.first;
    *outControls = list;
    *outSize = i;
}

void ASurfaceTransactionStats_releaseASurfaceControls(ASurfaceControl** controls) {
    CHECK_NOT_NULL(controls);
    delete[] controls;
}

int64_t ASurfaceTransactionStats_getAcquireTime(ASurfaceTransactionStats* stats, ASurfaceControl* layer) {
    CHECK_NOT_NULL(stats);
    CHECK_NOT_NULL(layer);
    const auto it = stats->layers.find(layer);
    LOG_ALWAYS_FATAL_IF(it == stats->layers.end(), "ASurfaceControl not found");
    return it->second.acquireTime;
}

int ASurfaceTransactionStats_getPreviousReleaseFenceFd(ASurfaceTransactionStats* stats, ASurfaceControl* layer) {
    CHECK_NOT_NULL(stats);
    CHECK_NOT_NULL(layer);
    const auto it = stats->layers.find(layer);
    LOG_ALWAYS_FATAL_IF(it == stats->layers.end(), "ASurfaceControl not found");
    return it->second.previousRelease != nullptr ? it->second.previousRelease->dup() : -1;
}

void ASurfaceTransaction_setOnComplete(ASurfaceTransaction* t, void* context, ASurfaceTransaction_OnComplete func) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(context);
    CHECK_NOT_NULL(func);
    t->callbacks.emplace_back(context, func);
}

void ASurfaceTransaction_reparent(ASurfaceTransaction* t, ASurfaceControl* layer, ASurfaceControl* parent) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    t->use(layer);
    if (parent != nullptr) t->use(parent);
    t->changes.push_back([layer, parent] { layer->setParent(parent); });
}

void ASurfaceTransaction_setVisibility(ASurfaceTransaction* t, ASurfaceControl* layer, int8_t visibility) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    LOG_ALWAYS_FATAL_IF(visibility != ASURFACE_TRANSACTION_VISIBILITY_SHOW
            && visibility != ASURFACE_TRANSACTION_VISIBILITY_HIDE, "invalid visibility %d", visibility);
    t->use(layer);
    t->changes.push_back([=] { layer->visible = visibility == ASURFACE_TRANSACTION_VISIBILITY_SHOW; });
}

void ASurfaceTransaction_setZOrder(ASurfaceTransaction* t, ASurfaceControl* layer, int32_t z_order) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    t->use(layer);
    t->changes.push_back([=] { layer->z = z_order; });
}

void ASurfaceTransaction_setBuffer(ASurfaceTransaction* t, ASurfaceControl* layer, AHardwareBuffer* buffer,
                                   int acquire_fence_fd) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    ASurfaceTransaction::Buffer& b = t->buffers[t->use(layer)];
    b.buffer = reinterpret_cast<GraphicBuffer*>(buffer);
    b.acquire = acquire_fence_fd != -1 ? new Fence(acquire_fence_fd) : nullptr;
}

void ASurfaceTransaction_setGeometry(ASurfaceTransaction* t, ASurfaceControl* layer, const ARect& source,
                                     const ARect& destination, int32_t transform) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    CHECK_VALID_RECT(source);
    CHECK_VALID_RECT(destination);
    t->use(layer);
    const Rect from = static_cast<const Rect&>(source), to = static_cast<const Rect&>(destination);
    t->changes.push_back([=] {
        layer->source = from;
        layer->destination = to;
        layer->transform = transform;
    });
}

void ASurfaceTransaction_setBufferTransparency(ASurfaceTransaction* t, ASurfaceControl* layer, int8_t transparency) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    t->use(layer);
    t->changes.push_back([=] { layer->opaque = transparency == ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE; });
}

void ASurfaceTransaction_setDamageRegion(ASurfaceTransaction* t, ASurfaceControl* layer, const ARect*, uint32_t) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    t->use(layer);  // everything is drawn again anyway
}

void ASurfaceTransaction_setDesiredPresentTime(ASurfaceTransaction* t, int64_t desiredPresentTime) {
    CHECK_NOT_NULL(t);
    t->presentTime = desiredPresentTime;
}

void ASurfaceTransaction_setBufferAlpha(ASurfaceTransaction* t, ASurfaceControl* layer, float alpha) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    LOG_ALWAYS_FATAL_IF(alpha < 0.0 || alpha > 1.0, "invalid alpha");
    t->use(layer);
    t->changes.push_back([=] { layer->alpha = alpha; });
}

void ASurfaceTransaction_setBufferDataSpace(ASurfaceTransaction* t, ASurfaceControl* layer, ADataSpace) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    t->use(layer);
}

void ASurfaceTransaction_setHdrMetadata_smpte2086(ASurfaceTransaction* t, ASurfaceControl* layer,
                                                  struct AHdrMetadata_smpte2086*) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    t->use(layer);
}

void ASurfaceTransaction_setHdrMetadata_cta861_3(ASurfaceTransaction* t, ASurfaceControl* layer,
                                                 struct AHdrMetadata_cta861_3*) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    t->use(layer);
}

void ASurfaceTransaction_setColor(ASurfaceTransaction* t, ASurfaceControl* layer, float r, float g, float b, float alpha,
                                  ADataSpace) {
    CHECK_NOT_NULL(t);
    CHECK_NOT_NULL(layer);
    t->use(layer);
    t->changes.push_back([=] {
        layer->color[0] = r;
        layer->color[1] = g;
        layer->color[2] = b;
        layer->color[3] = alpha;
    });
}
