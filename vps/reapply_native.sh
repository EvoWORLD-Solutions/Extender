#!/bin/bash
# reset our changes in frameworks/native, apply them again from uploaded sources
cd ~/aosp10/frameworks/native && git checkout -q -- libs include opengl && rm -rf libs/gui/kitkat libs/ui/kitkat libs/sensor/kitkat && tar xzf ~/native_src.tgz && cp services/sensorservice/{Fusion.cpp,Fusion.h,vec.h,mat.h,quat.h,traits.h} libs/sensor/kitkat/ && python3 ~/patch_native.py && git add -N libs/gui/kitkat libs/ui/kitkat libs/sensor/kitkat && git diff > ~/0001-kitkat-binder-window-gralloc.patch && git diff --stat | tail -1
