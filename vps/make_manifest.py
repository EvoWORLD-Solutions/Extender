#!/usr/bin/env python3
"""write trim.xml (repo local manifest) and removal_list.tsv from r47_sizes.tsv"""
import csv,os
D=os.path.dirname(os.path.abspath(__file__))
G=[('Emulator program',['prebuilts/android-emulator']),
('Android Studio / Gradle leftovers',['tools/external/gradle','prebuilts/maven_repo/android']),
('Library ABI check dumps',['prebuilts/abi-dumps/vndk','prebuilts/abi-dumps/ndk']),
('Pixel phones and kernels',['device/google/'+x for x in 'bonito bonito-kernel bonito-sepolicy crosshatch crosshatch-kernel crosshatch-sepolicy marlin marlin-kernel muskie taimen wahoo wahoo-kernel cuttlefish_vmm'.split()]),
('Other development boards',['device/linaro/bootloader/arm-trusted-firmware','device/linaro/bootloader/edk2','device/linaro/bootloader/OpenPlatformPkg','device/linaro/hikey','device/linaro/hikey-kernel','device/linaro/poplar','device/linaro/poplar-kernel','device/ti/beagle_x15','device/ti/beagle_x15-kernel','device/amlogic/yukawa','device/amlogic/yukawa-kernel']),
('Sample apps',['developers/build','developers/demos','developers/samples/android']),
('Test frameworks with no build files',['external/autotest','external/syzkaller','test/mlts/models']),
('Android 8.1 vendor libraries',['prebuilts/vndk/v27']),
('Unused compilers',['prebuilts/fuchsia_sdk','prebuilts/gcc/linux-x86/mips/mips64el-linux-android-4.9'])]
R={r['path']:r for r in csv.DictReader(open(D+'/r47_sizes.tsv',encoding='utf-8'),delimiter='\t')}
T=0
with open(D+'/trim.xml','w',newline='\n') as x, open(D+'/removal_list.tsv','w',newline='\n') as t:
    x.write('<?xml version="1.0" encoding="UTF-8"?>\n<manifest>\n'); t.write('group\tpath\tMB\n')
    for g,ps in G:
        s=0; x.write(f'  <!-- {g} -->\n')
        for p in ps:
            r=R[p]; s+=float(r['MB']); x.write(f'  <remove-project name="{r["name"]}" />\n'); t.write(f'{g}\t{p}\t{r["MB"]}\n')
        T+=s; print(f'{g}: {len(ps)} projects, {s:.0f} MB')
    x.write('</manifest>\n')
d=[r for r in R.values() if not {'notdefault','darwin'}&set(r['groups'].replace(' ','').split(','))]
A=sum(float(r['MB']) for r in d); print(f'total {T:.0f} MB of {A:.0f}; left {A-T:.0f} MB, {len(d)-sum(len(p) for _,p in G)} projects')
names=[r['name'] for r in R.values()]; assert len(names)==len(set(names)),'duplicate names'
