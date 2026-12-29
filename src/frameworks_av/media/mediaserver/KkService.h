// compat10: Android 10 media process on KitKat. register as root (KitKat service manager want this), then drop root
#pragma once

#include <dirent.h>
#include <grp.h>
#include <stdio.h>
#include <string.h>
#include <sys/types.h>
#include <unistd.h>

#include <string>

namespace android {
namespace kitkat {

// every thread must drop root for good. setresuid change only calling one
static inline bool dropRoot(uid_t uid, const gid_t* groups, size_t count) {
    if (setgroups(count, groups) != 0 || setresgid(uid, uid, uid) != 0 || setresuid(uid, uid, uid) != 0) return false;
    DIR* tasks = opendir("/proc/self/task");
    if (tasks == nullptr) return false;
    bool ok = true;
    while (dirent* e = readdir(tasks)) {
        if (e->d_name[0] == '.') continue;
        FILE* f = fopen((std::string("/proc/self/task/") + e->d_name + "/status").c_str(), "re");
        if (f == nullptr) continue;  // thread ended already
        char line[256];
        unsigned r, eff, saved, fs;
        while (fgets(line, sizeof(line), f)) {
            if (sscanf(line, "Uid: %u %u %u %u", &r, &eff, &saved, &fs) == 4) {
                ok = ok && r == uid && eff == uid && saved == uid && fs == uid;
            }
        }
        fclose(f);
    }
    closedir(tasks);
    return ok;
}

}  // namespace kitkat
}  // namespace android
