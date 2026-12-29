#!/usr/bin/env python3
"""patch_art.py: compat10 changes in art/. reapply_art.sh run it on clean class_linker.cc"""
p = 'art/runtime/class_linker.cc'; s = open(p).read()
old = '      dex_files->push_front(name);\n'
assert s.count(old) == 1
# names of image class loader were collected backwards, names of app loader forwards, then image's own files are cut at the
# end. with library before app on class path (ours: org.apache.http.legacy.jar) every app image was refused: "Mismatch in dex files"
s = s.replace(old, '      // compat10: in class path order (was push_front), or app images are refused when a library comes before the app.\n'
                   '      dex_files->push_back(name);\n')
open(p, 'w').write(s); print('PATCH_ART_OK')
