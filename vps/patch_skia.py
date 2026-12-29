#!/usr/bin/env python3
"""patch_skia.py: run in ~/aosp10 after `git checkout` of the two files (see translators.sh)
opaque video view (TextureView) with round corners had green and magenta noise (TikTok, 2026-12-21)
Skia choose how to read present colour by OpenGL version (3.0), but write GLSL 1.00 here, because PowerVR driver has video texture
only there (GL_OES_EGL_image_external without _essl3). so it read gl_FragColor, not set yet. test: tools/skiatest.sh"""
def patch(path, pairs):
    t = open(path, encoding='utf-8').read()
    for a, b in pairs:
        assert t.count(a) == 1, (path, t.count(a), a[:70])
        t = t.replace(a, b)
    open(path, 'w', encoding='utf-8').write(t)

patch('external/skia/src/gpu/gl/GrGLCaps.cpp', [(
    'shaderCaps->fFBFetchNeedsCustomOutput = (version >= GR_GL_VER(3, 0));',
    '''// compat10: GLSL 1.00 can be in use in an ES 3 context; its name for the present colour is gl_LastFragData
            shaderCaps->fFBFetchNeedsCustomOutput = version >= GR_GL_VER(3, 0) &&
                                                    ctxInfo.glslGeneration() >= k330_GrGLSLGeneration;''')])
# programs that app saved before are not used any more. raise the number when Skia programs change again
patch('frameworks/base/libs/hwui/renderthread/RenderThread.cpp', [(
    '''    auto size = glesVersion ? strlen(glesVersion) : -1;
    cacheManager().configureContext(&options, glesVersion, size);
''', '''    const std::string kkIdentity = std::string(glesVersion ? glesVersion : "") + " compat10-1";
    cacheManager().configureContext(&options, kkIdentity.data(), kkIdentity.size());
''')])
print('skia patched')

# hwui kill app when driver refused any call since last frame. driver of 2014 refuse setting that newer one take, but
# refused call change nothing. so show the frame and log it. out of graphics memory still kill the app
patch('frameworks/base/libs/hwui/utils/GLUtils.cpp', [('''    while ((status = glGetError()) != GL_NO_ERROR) {
        errorObserved = true;
''', '''    while ((status = glGetError()) != GL_NO_ERROR) {
        errorObserved |= status == GL_OUT_OF_MEMORY;  // compat10: was true for every error
''')])
