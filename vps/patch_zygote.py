#!/usr/bin/env python3
"""compat10: Android 10 zygote and framework can start beside KitKat on kernel 3.10
reapply_zygote.sh run this in ~/aosp10. it reset files first and save result as patches"""


def sub(path, *pairs):
    s = open(path).read()
    for a, b in pairs:
        assert s.count(a) == 1, (path, s.count(a), a)
        s = s.replace(a, b)
    open(path, 'w').write(s)


# 1. properties: KitKat property area is shared, but some values must be Android 10 (SDK version, heap size...)
# they come from /system/etc/compat10.prop, only inside compat10 tree
sub('bionic/libc/bionic/system_property_api.cpp',
    ('static SystemProperties system_properties;\n', '''// compat10: values from this file win over KitKat's property area
#include <fcntl.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <new>

#include <system_properties/prop_info.h>

static constexpr const char* kOverrideFile = "/system/etc/compat10.prop";
static constexpr size_t kMaxOverrides = 128;
static const prop_info* g_overrides[kMaxOverrides];  // sorted by name
static size_t g_override_count;

static const prop_info* find_override(const char* name) {
  size_t lo = 0, hi = g_override_count;
  while (lo < hi) {
    const size_t mid = (lo + hi) / 2;
    const int c = strcmp(name, g_overrides[mid]->name);
    if (c == 0) return g_overrides[mid];
    if (c < 0) hi = mid; else lo = mid + 1;
  }
  return nullptr;
}

// Runs in libc's (and the linker's) early initialisation: only system calls, no malloc.
static void load_overrides() {
  if (g_override_count != 0) return;
  const int saved_errno = errno;
  const int fd = open(kOverrideFile, O_RDONLY | O_CLOEXEC);
  struct stat st;
  if (fd != -1 && fstat(fd, &st) == 0 && st.st_size > 0) {
    const size_t text_size = st.st_size;
    void* text = mmap(nullptr, text_size, PROT_READ, MAP_PRIVATE, fd, 0);
    const size_t area_size = text_size + kMaxOverrides * (sizeof(prop_info) + 8);
    char* area = reinterpret_cast<char*>(
        mmap(nullptr, area_size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0));
    if (text != MAP_FAILED && area != MAP_FAILED) {
      const char* p = reinterpret_cast<const char*>(text);
      const char* const end = p + text_size;
      char* out = area;
      while (p < end && g_override_count < kMaxOverrides) {
        const char* eol = reinterpret_cast<const char*>(memchr(p, '\\n', end - p));
        if (eol == nullptr) eol = end;
        const char* eq = reinterpret_cast<const char*>(memchr(p, '=', eol - p));
        if (*p != '#' && eq != nullptr && eq > p && eol - eq - 1 < PROP_VALUE_MAX) {
          const prop_info* pi = new (out) prop_info(p, eq - p, eq + 1, eol - eq - 1);
          out += (sizeof(prop_info) + (eq - p) + 1 + 7) & ~7;
          size_t i = g_override_count++;
          for (; i > 0 && strcmp(pi->name, g_overrides[i - 1]->name) < 0; i--) g_overrides[i] = g_overrides[i - 1];
          g_overrides[i] = pi;
        }
        p = eol + 1;
      }
      mprotect(area, area_size, PROT_READ);
    }
    if (text != MAP_FAILED) munmap(text, text_size);
  }
  if (fd != -1) close(fd);
  errno = saved_errno;
}

// compat10: which property area this C library read. app process (zygote, enter.sh start it with
// APPS=1) get COMPAT10_PROP_LIVE = the LIVE area, so dynamic value and our compat10.prop override
// are right, but raw reader of /dev/__properties__ see patched copy with Android 10 build
// identity. unset (VoLTE and other KitKat side process) = real area, same as before
static const char* compat10_prop_path() {
  const char* p = getenv("COMPAT10_PROP_LIVE");
  return (p != nullptr && p[0] != 0) ? p : PROP_FILENAME;
}

static SystemProperties system_properties;
'''),
    ('  return system_properties.Init(PROP_FILENAME) ? 0 : -1;\n',
     '  load_overrides();\n  return system_properties.Init(compat10_prop_path()) ? 0 : -1;\n'),
    ('  return system_properties.Find(name);\n',
     '  const prop_info* pi = find_override(name);\n  return pi != nullptr ? pi : system_properties.Find(name);\n'),
    ('  return system_properties.Get(name, value);\n',
     '''  const prop_info* pi = find_override(name);
  return pi != nullptr ? system_properties.Read(pi, nullptr, value) : system_properties.Get(name, value);
'''),
    ('  return system_properties.Foreach(propfn, cookie);\n',
     '''  struct State {
    void (*propfn)(const prop_info*, void*);
    void* cookie;
  } state = {propfn, cookie};
  for (size_t i = 0; i < g_override_count; i++) propfn(g_overrides[i], cookie);
  return system_properties.Foreach(
      [](const prop_info* pi, void* p) {
        State* s = reinterpret_cast<State*>(p);
        if (find_override(pi->name) == nullptr) s->propfn(pi, s->cookie);
      },
      &state);
'''))

# 2. process groups: no cgroup.rc, cpusets, freezer or memory cgroup. but KitKat two CPU groups are there
sub('system/core/libprocessgroup/include/processgroup/processgroup.h',
    ('bool CgroupGetControllerPath(', '''// compat10: true when Android 10's init did not set up the control groups, so KitKat's are used
bool KitKatCgroups();

bool CgroupGetControllerPath('''))
sub('system/core/libprocessgroup/processgroup.cpp',
    ('#define PROCESSGROUP_CGROUP_PROCS_FILE "/cgroup.procs"\n', '''#define PROCESSGROUP_CGROUP_PROCS_FILE "/cgroup.procs"

// compat10
bool KitKatCgroups() {
    static const bool kitkat = access("/dev/cgroup_info/cgroup.rc", F_OK) != 0;
    return kitkat;
}

// KitKat has one CPU group for normal and one for background app threads. Other profiles have no equivalent.
static void KitKatTaskProfile(int tid, const std::string& name) {
    const char* file;
    if (name == "HighEnergySaving" || name == "SCHED_SP_BACKGROUND" || name == "CPUSET_SP_BACKGROUND") {
        file = "/dev/cpuctl/apps/bg_non_interactive/tasks";
    } else if (name == "HighPerformance" || name == "MaxPerformance" || name == "SCHED_SP_DEFAULT" ||
               name == "SCHED_SP_FOREGROUND" || name == "SCHED_SP_TOP_APP" || name == "CPUSET_SP_DEFAULT" ||
               name == "CPUSET_SP_FOREGROUND" || name == "CPUSET_SP_TOP_APP") {
        file = "/dev/cpuctl/apps/tasks";
    } else {
        return;
    }
    const int fd = TEMP_FAILURE_RETRY(open(file, O_WRONLY | O_CLOEXEC));
    if (fd < 0) return;
    const std::string id = std::to_string(tid);
    // ESRCH: the thread is already gone
    if (TEMP_FAILURE_RETRY(write(fd, id.c_str(), id.size())) < 0 && errno != ESRCH) {
        PLOG(WARNING) << "Failed to move " << tid << " to " << file;
    }
    close(fd);
}
'''),
    ('bool SetProcessProfiles(uid_t uid, pid_t pid, const std::vector<std::string>& profiles,\n                        bool use_fd_cache) {\n',
     '''bool SetProcessProfiles(uid_t uid, pid_t pid, const std::vector<std::string>& profiles,
                        bool use_fd_cache) {
    if (KitKatCgroups()) return true;  // compat10
'''),
    ('bool SetTaskProfiles(int tid, const std::vector<std::string>& profiles, bool use_fd_cache) {\n',
     '''bool SetTaskProfiles(int tid, const std::vector<std::string>& profiles, bool use_fd_cache) {
    if (KitKatCgroups()) {  // compat10
        for (const auto& name : profiles) KitKatTaskProfile(tid, name);
        return true;
    }
'''),
    ('int killProcessGroup(uid_t uid, int initialPid, int signal) {\n',
     '''int killProcessGroup(uid_t uid, int initialPid, int signal) {
    if (KitKatCgroups()) return kill(initialPid, signal) == 0 || errno == ESRCH ? 0 : -errno;  // compat10
'''),
    ('int killProcessGroupOnce(uid_t uid, int initialPid, int signal) {\n',
     '''int killProcessGroupOnce(uid_t uid, int initialPid, int signal) {
    if (KitKatCgroups()) return killProcessGroup(uid, initialPid, signal);  // compat10
'''),
    ('int createProcessGroup(uid_t uid, int initialPid, bool memControl) {\n',
     '''int createProcessGroup(uid_t uid, int initialPid, bool memControl) {
    if (KitKatCgroups()) return 0;  // compat10: KitKat's activity manager does not use them
'''))
sub('system/core/libprocessgroup/sched_policy.cpp',
    ('bool cpusets_enabled() {\n', 'bool cpusets_enabled() {\n    if (KitKatCgroups()) return false;  // compat10\n'),
    ('bool schedboost_enabled() {\n', 'bool schedboost_enabled() {\n    if (KitKatCgroups()) return false;  // compat10\n'),
    ('''    std::string group;
    if (schedboost_enabled()) {
''', '''    if (KitKatCgroups()) {  // compat10
        std::string content;
        if (!android::base::ReadFileToString("/proc/" + std::to_string(tid) + "/cgroup", &content)) return -1;
        *policy = content.find("bg_non_interactive") != std::string::npos ? SP_BACKGROUND : SP_FOREGROUND;
        return 0;
    }

    std::string group;
    if (schedboost_enabled()) {
'''))
s = open('system/core/libprocessgroup/sched_policy.cpp').read()
for inc in ('#include <android-base/file.h>\n', '#include <processgroup/processgroup.h>\n'):
    if inc not in s:
        i = s.index('#include <android-base/')
        s = s[:i] + inc + s[i:]
open('system/core/libprocessgroup/sched_policy.cpp', 'w').write(s)

# 3. zygote
sub('frameworks/base/core/jni/com_android_internal_os_Zygote.cpp',
    ('static void SetUpSeccompFilter(uid_t uid, bool is_child_zygote) {\n',
     '''static void SetUpSeccompFilter(uid_t uid, bool is_child_zygote) {
  // compat10: kernel 3.10 was built without seccomp
  static const bool has_seccomp = prctl(PR_GET_SECCOMP, 0, 0, 0, 0) != -1;
  if (!has_seccomp) return;

'''),
    ('''  // Handle force_mount_namespace with MOUNT_EXTERNAL_NONE.
  if (mount_mode == MOUNT_EXTERNAL_NONE) {
    return;
  }
''', '''  // Handle force_mount_namespace with MOUNT_EXTERNAL_NONE.
  if (mount_mode == MOUNT_EXTERNAL_NONE) {
    return;
  }

  // compat10: KitKat has one storage view for every app, groups control it. it is in /storage already
  if (access("/mnt/runtime/default", F_OK) != 0) {
    return;
  }
'''),
    ('  UnmountStorageOnInit(env);\n',
     '''  // compat10: keep KitKat's storage where it is
  if (access("/mnt/runtime/default", F_OK) == 0) UnmountStorageOnInit(env);
'''))
sub('frameworks/base/core/jni/fd_utils.cpp',
    ('  "/dev/socket/heapprofd",\n', '''  "/dev/socket/heapprofd",
  "/data/zygote/zygote",     // compat10: made by compat10_zygote, not by init
  "/data/zygote/usap_pool",
'''))

# 4. services: KitKat service use other call number. without translator service does not exist
# for Android 10 code. wrong call could do anything, from crash to screen off
sub('frameworks/base/core/java/android/os/ServiceManager.java',
    ('import android.util.ArrayMap;\n', 'import android.util.ArrayMap;\nimport android.util.ArraySet;\n'),
    ('''    @UnsupportedAppUsage
    private static IServiceManager getIServiceManager() {
''', '''    // compat10: services with a translator to KitKat's version
    private static final ArraySet<String> sTranslated = new ArraySet<>();
    private static final ArraySet<String> sReported = new ArraySet<>();

    private static boolean isTranslated(String name) {
        if (sTranslated.contains(name) || (name != null && name.startsWith("compat10."))) return true;
        synchronized (sReported) {
            if (sReported.add(name)) Log.w(TAG, "compat10: no translator for service " + name);
        }
        return false;
    }

    @UnsupportedAppUsage
    private static IServiceManager getIServiceManager() {
'''),
    ('''            } else {
                return Binder.allowBlocking(rawGetService(name));
''', '''            } else {
                if (!isTranslated(name)) return null;
                return Binder.allowBlocking(rawGetService(name));
'''),
    ('''            } else {
                return Binder.allowBlocking(getIServiceManager().checkService(name));
''', '''            } else {
                if (!isTranslated(name)) return null;
                return Binder.allowBlocking(getIServiceManager().checkService(name));
'''),
    ('''            int dumpPriority) {
        try {
''', '''            int dumpPriority) {
        if (name == null || !name.startsWith("compat10.")) {
            Log.w(TAG, "compat10: not adding service " + name + " to KitKat");
            return;
        }
        try {
'''))

# 5. name lookup: KitKat netd want interface name (none: ^), Android 10 send network number. and
# answer of getaddrinfo is raw 32-bit struct. checked with real answers of phone's netd
DNS = 'bionic/libc/dns/net/'
sub(DNS + 'getaddrinfo.c',
    ('"getaddrinfo %s %s %d %d %d %d %u",', '"getaddrinfo %s %s %d %d %d %d ^",  // compat10: no interface'),
    ('''		    hints == NULL ? -1 : hints->ai_protocol,
		    netid) < 0) {
''', '''		    hints == NULL ? -1 : hints->ai_protocol) < 0) {
'''),
    ('	netid = __netdClientDispatch.netIdForResolv(netid);\n', '	(void) netid;  // compat10\n'),
    ('''		bool success =
				readBE32(proxy, &ai->ai_flags) &&
				readBE32(proxy, &ai->ai_family) &&
				readBE32(proxy, &ai->ai_socktype) &&
				readBE32(proxy, &ai->ai_protocol) &&
				readBE32(proxy, &addr_len);
''', '''		// compat10: have_more is the size of KitKat's struct addrinfo, which follows as it is in memory (8 words)
		int32_t raw[8];
		bool success = have_more == (int32_t) sizeof(raw) && fread(raw, sizeof(raw), 1, proxy) == 1 &&
				readBE32(proxy, &addr_len);
		if (success) {
			ai->ai_flags = raw[0];
			ai->ai_family = raw[1];
			ai->ai_socktype = raw[2];
			ai->ai_protocol = raw[3];
		}
'''))
s = open(DNS + 'gethnamaddr.c').read()
a = '	unsigned netid = __netdClientDispatch.netIdForResolv(netcontext->app_netid);\n'
assert s.count(a) == 2
open(DNS + 'gethnamaddr.c', 'w').write(s.replace(a, ''))
sub(DNS + 'gethnamaddr.c',
    ('"gethostbyname %u %s %d",\n			netid,\n', '"gethostbyname ^ %s %d",  // compat10: no interface\n'),
    ('"gethostbyaddr %s %d %d %u",\n			addrStr, len, af, netid) < 0',
     '"gethostbyaddr %s %d %d ^",  // compat10\n			addrStr, len, af) < 0'))
print('PATCH_ZYGOTE_OK')


# runtime permission request: KitKat has no permission screen (REQUEST_PERMISSIONS), app crashed
# (Kiwi contacts picker: ActivityNotFoundException, then JNI abort). so KkRuntimePermissions ask MediaTek permission manager
# (its prompt when setting is "ask"). Activity, Fragment and AndroidX all come here
sub('frameworks/base/core/java/android/app/Activity.java',
    ('''            String who, Intent intent, int requestCode, @Nullable Bundle options) {
        Uri referrer = onProvideReferrer();''', '''            String who, Intent intent, int requestCode, @Nullable Bundle options) {
        if (who != null && who.startsWith(REQUEST_PERMISSIONS_WHO_PREFIX)) {  // compat10: no permission screen on KitKat
            final String[] names0 = intent.getStringArrayExtra(PackageManager.EXTRA_REQUEST_PERMISSIONS_NAMES);
            final String[] names = names0 == null ? new String[0] : names0;
            com.android.internal.compat10.KkRuntimePermissions.request(this, names, results -> {
                final Intent data = new Intent();
                data.putExtra(PackageManager.EXTRA_REQUEST_PERMISSIONS_NAMES, names);
                data.putExtra(PackageManager.EXTRA_REQUEST_PERMISSIONS_RESULTS, results);
                mHandler.post(() -> dispatchActivityResult(who, requestCode, RESULT_OK, data, "compat10 permissions"));
            });
            return;
        }
        Uri referrer = onProvideReferrer();'''))

# KitKat service without translator, for code that speak its format itself (MediaTek "mobile")
sub('frameworks/base/core/java/android/os/ServiceManager.java',
    ('    private static boolean isTranslated(String name) {\n', '''    /** compat10: a KitKat service as it is, for code that speaks its call format itself. @hide */
    public static IBinder getKitKatService(String name) {
        try {
            return rawGetService(name);
        } catch (RemoteException e) {
            return null;
        }
    }

    private static boolean isTranslated(String name) {
'''))


# Config app, Root: "su allowed" app (uid in /data/system/compat10_su.txt, router write it) get SuperSU su in
# /system/xbin. others see it empty, same as stock phone. parent of source folder is 0700 (enter.sh), no app can reach it
sub('frameworks/base/core/jni/com_android_internal_os_Zygote.cpp',
    ('#include <fcntl.h>\n', '#include <fcntl.h>\n#include <dirent.h>  // compat10\n#include <algorithm>  // compat10\n'),
    ('static void MountEmulatedStorage(uid_t uid, jint mount_mode,\n', '''// Clean apps: SuperSU's daemons, its app and Xposed's installer show nothing in /proc (Android 7+ hides every other process with
// hidepid, but on this kernel that option is shared with KitKat, whose system_server reads all processes). Covers what runs at the
// fork; processes started later stay visible. A pid covered here and reused later is hidden too (harmless: stock hides all).
static bool Compat10Unshare() {
  static bool unshared = false;  // in this child only
  if (!unshared && unshare(CLONE_NEWNS) == 0) unshared = true;
  return unshared;
}

static void Compat10HideRootProcesses() {
  static const char* const kNames[] = {"daemonsu", "eu.chainfire.supersu", "de.robv.android.xposed", "su", nullptr};
  DIR* proc = opendir("/proc");
  if (proc == nullptr) return;
  int hidden = 0;
  for (dirent* e; (e = readdir(proc)) != nullptr;) {
    if (e->d_name[0] < '1' || e->d_name[0] > '9') continue;
    char path[64], name[128] = {};
    snprintf(path, sizeof(path), "/proc/%s/cmdline", e->d_name);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) continue;
    ssize_t n = read(fd, name, sizeof(name) - 1);
    close(fd);
    if (n <= 0) continue;
    bool match = false;
    for (int i = 0; kNames[i] != nullptr && !match; i++) {
      size_t len = strlen(kNames[i]);
      match = strncmp(name, kNames[i], len) == 0 && (name[len] == 0 || name[len] == ':' || name[len] == '.');
    }
    if (!match) continue;
    if (!Compat10Unshare()) break;
    snprintf(path, sizeof(path), "/proc/%s", e->d_name);
    if (mount("none", path, "tmpfs", MS_RDONLY | MS_NOSUID | MS_NODEV | MS_NOEXEC, "mode=0555,size=0") == 0) hidden++;
  }
  closedir(proc);
  if (hidden > 0) ALOGI("compat10: %d root processes hidden", hidden);
}

// Clean apps: the data folders of root apps and Xposed modules do not exist (/data/data/<package>: root checkers test them with
// File.exists, which works for any folder there on KitKat and on Android 10). The app gets its own /data/data: an empty folder with every
// other folder bound back as it is (snapshot at the fork; folders of apps installed later are missing for this process only).
// Same list as KkRoot.KNOWN, plus the Xposed modules in Xposed's modules.list (KitKat modules, our router among them).
static bool Compat10RootPackage(const char* name, const std::vector<std::string>& modules) {
  static const char* const kKnown[] = {"eu.chainfire.supersu", "eu.chainfire.supersu.pro", "de.robv.android.xposed.installer",
      "com.noshufou.android.su", "com.koushikdutta.superuser", "com.thirdparty.superuser", "com.topjohnwu.magisk",
      "com.kingroot.kinguser", "com.kingo.root", "com.zhiqupk.root.global", "com.smedialink.oneclickroot", "com.yellowes.su",
      "stericson.busybox", "stericson.busybox.donate", "com.jrummy.busybox.installer", "com.jrummy.root.browserfree",
      "com.koushikdutta.rommanager", "com.dimonvideo.luckypatcher", "com.chelpus.lackypatch", "com.ramdroid.appquarantine",
      "com.devadvance.rootcloak", "com.devadvance.rootcloakplus", "com.saurik.substrate", "com.zachspong.temprootremovejb",
      "com.amphoras.hidemyroot", "com.formyhm.hideroot", "com.android.vending.billing.InAppBillingService.COIN", nullptr};
  for (int i = 0; kKnown[i] != nullptr; i++) {
    if (strcmp(name, kKnown[i]) == 0) return true;
  }
  for (const std::string& m : modules) {
    if (m == name) return true;
  }
  return false;
}

static void Compat10HideRootData() {
  static const char kData[] = "/data/data";
  std::vector<std::string> modules;
  if (FILE* f = fopen("/data/data/de.robv.android.xposed.installer/conf/modules.list", "re")) {
    char line[512];
    while (fgets(line, sizeof(line), f) != nullptr) {  // /data/app/<package>-<n>.apk
      const char* base = strrchr(line, '/');
      const char* dash = base != nullptr ? strrchr(base, '-') : nullptr;
      if (dash != nullptr && dash > base + 1) modules.emplace_back(base + 1, dash - base - 1);
    }
    fclose(f);
  }
  const int dfd = open(kData, O_RDONLY | O_DIRECTORY | O_CLOEXEC);
  DIR* dir = dfd < 0 ? nullptr : fdopendir(dup(dfd));
  if (dir == nullptr) {
    if (dfd >= 0) close(dfd);
    return;
  }
  std::vector<std::string> keep;
  int hidden = 0;
  for (dirent* e; (e = readdir(dir)) != nullptr;) {
    if (strcmp(e->d_name, ".") == 0 || strcmp(e->d_name, "..") == 0) continue;
    if (Compat10RootPackage(e->d_name, modules)) hidden++;
    else keep.emplace_back(e->d_name);
  }
  closedir(dir);
  // KitKat refuses a labelled tmpfs (mount ... context=), so the view is a folder on /data, which already has /data/data's label
  // (system_data_file): /data/compat10_hide/data, system:system 0771, its parent 0700. Its empty folders are mount points only:
  // the root apps' ones and those of uninstalled apps are removed, the others made when missing
  static const char kView[] = "/data/compat10_hide/data";
  mkdir("/data/compat10_hide", 0700);
  if (mkdir(kView, 0771) == 0 && (chown(kView, 1000, 1000) == -1 || chmod(kView, 0771) == -1)) {
    ALOGW("compat10: %s not prepared: %s", kView, strerror(errno));
  }
  if (DIR* view = opendir(kView)) {
    for (dirent* e; (e = readdir(view)) != nullptr;) {
      if (e->d_name[0] == '.' || std::find(keep.begin(), keep.end(), e->d_name) != keep.end()) continue;
      char path[sizeof(kView) + 256];
      snprintf(path, sizeof(path), "%s/%s", kView, e->d_name);
      rmdir(path);  // never more than an empty folder: a mount point elsewhere stays (EBUSY)
    }
    closedir(view);
  }
  if (hidden == 0 || !Compat10Unshare() || mount(kView, kData, nullptr, MS_BIND, nullptr) == -1) {
    if (hidden > 0) ALOGW("compat10: root app data not hidden: %s", strerror(errno));
    close(dfd);
    return;
  }
  int failed = 0;
  for (const std::string& name : keep) {
    char from[64 + 256], to[sizeof(kData) + 256];
    snprintf(from, sizeof(from), "/proc/self/fd/%d/%s", dfd, name.c_str());
    snprintf(to, sizeof(to), "%s/%s", kData, name.c_str());
    if ((mkdir(to, 0) == -1 && errno != EEXIST) || mount(from, to, nullptr, MS_BIND | MS_REC, nullptr) == -1) failed++;
  }
  close(dfd);
  mount("none", kData, nullptr, MS_REMOUNT | MS_BIND | MS_RDONLY | MS_NOSUID | MS_NODEV, nullptr);
  ALOGI("compat10: data of %d root apps hidden (%zu kept, %d failed)", hidden, keep.size() - failed, failed);
}

static void Compat10HideRoot() {
  Compat10HideRootProcesses();
  Compat10HideRootData();
}

static void Compat10MountSu(uid_t uid) {
  FILE* f = fopen("/data/system/compat10_su.txt", "re");
  if (f == nullptr) {
    Compat10HideRoot();
    return;
  }
  bool allowed = false;
  char line[32];
  while (fgets(line, sizeof(line), f) != nullptr) {
    if (strtoul(line, nullptr, 10) == uid) {
      allowed = true;
      break;
    }
  }
  fclose(f);
  if (!allowed) {
    Compat10HideRoot();
    return;
  }
  // A namespace of its own (the mounts above it are private, enter.sh), then the folder with su over the empty /system/xbin
  if (!Compat10Unshare() ||
      mount("/data/compat10_su/xbin", "/system/xbin", nullptr, MS_BIND, nullptr) == -1) {
    ALOGW("compat10: su not mounted for uid %d: %s", uid, strerror(errno));
  }
}

static void MountEmulatedStorage(uid_t uid, jint mount_mode,
'''),
    ('  MountEmulatedStorage(uid, mount_external, use_native_bridge, fail_fn);\n',
     '  MountEmulatedStorage(uid, mount_external, use_native_bridge, fail_fn);\n  Compat10MountSu(uid);  // compat10\n'))

# Config app, Root, clean: USB debugging is read as off
sub('frameworks/base/core/java/android/provider/Settings.java',
    ('''                int userHandle) {
            if (MOVED_TO_SECURE.contains(name)) {
                Log.w(TAG, "Setting " + name + " has moved from android.provider.Settings.Global"''', '''                int userHandle) {
            final String compat10 = com.android.internal.compat10.KkRoot.setting(name);
            if (compat10 != null) return compat10;
            if (MOVED_TO_SECURE.contains(name)) {
                Log.w(TAG, "Setting " + name + " has moved from android.provider.Settings.Global"'''))

# KitKat (MediaTek): second SIM slot has own property ending with ".2". Android 10 put both in one, comma between
sub('frameworks/base/telephony/java/android/telephony/TelephonyManager.java',
    ('''        String propVal = null;
        String prop = SystemProperties.get(property);
        if ((prop != null) && (prop.length() > 0)) {
            String values[] = prop.split(",");
            if ((phoneId >= 0) && (phoneId < values.length) && (values[phoneId] != null)) {
                propVal = values[phoneId];
            }
        }
        return propVal == null ? defaultVal : propVal;''', '''        if (phoneId < 0 || phoneId > 1) return defaultVal;
        final String prop = SystemProperties.get(phoneId == 1 ? property + ".2" : property);  // compat10
        return prop.isEmpty() ? defaultVal : prop;'''))

# splash screen for KitKat window manager (KkSplash, Splash.java of router)
sub('frameworks/base/core/java/android/app/ActivityThread.java',
    ('''                        " did not call through to super.onCreate()");
                }
                r.activity = activity;
''', '''                        " did not call through to super.onCreate()");
                }
                r.activity = activity;
                com.android.internal.compat10.KkSplash.later(activity, r.activityInfo, r.intent);
                com.android.internal.compat10.KkSkin.activity(activity);
'''))

# video choice of single app (KkVideo), before its code run
sub('frameworks/base/core/java/android/app/ActivityThread.java',
    ('            app = data.info.makeApplication(data.restrictedBackupMode, null);\n',
     '            com.android.internal.compat10.KkVideo.start(appContext, data.processName);\n'
     '            com.android.internal.compat10.KkSkin.start(appContext, data.processName);\n'
     '            app = data.info.makeApplication(data.restrictedBackupMode, null);\n'))

# "which app opened me": KitKat does not send it with start, but answer when asked
sub('frameworks/base/core/java/android/app/Activity.java',
    ('        if (mReferrer != null) {\n            return new Uri.Builder().scheme("android-app")',
     '        if (mReferrer == null && mToken != null) {\n'
     '            try {\n'
     '                mReferrer = ActivityTaskManager.getService().getLaunchedFromPackage(mToken);\n'
     '            } catch (RemoteException e) {\n'
     '                throw e.rethrowFromSystemServer();\n'
     '            }\n'
     '        }\n'
     '        if (mReferrer != null) {\n            return new Uri.Builder().scheme("android-app")'))

# TikTok list of phones that decode in hardware (KkVideo.asset)
sub('frameworks/base/core/java/android/content/res/AssetManager.java',
    ('        return open(fileName, ACCESS_STREAMING);\n',
     '        return com.android.internal.compat10.KkVideo.asset(fileName, open(fileName, ACCESS_STREAMING));\n'))

# other look for single app (KkSkin)
sub('frameworks/base/core/java/android/content/res/ResourcesImpl.java',
    ('''            int density, @Nullable Resources.Theme theme)
            throws NotFoundException {
''', '''            int density, @Nullable Resources.Theme theme)
            throws NotFoundException {
        final Drawable skin = com.android.internal.compat10.KkSkin.drawable(wrapper, id);  // compat10
        if (skin != null) return skin;
'''))

# "choose an app" window: KitKat run it in process of asking app. Android 10 give the choice to helper in its SystemUI,
# KitKat has none. window has app identity already, so it start the choice itself (same as KitKat window)
sub('frameworks/base/core/java/com/android/internal/app/ResolverActivity.java',
    ('''            int userId) {
        // Pass intent to delegate chooser activity with permission token.
''', '''            int userId) {
        if (android.os.Process.myUid() != android.os.Process.SYSTEM_UID) {  // compat10
            startActivity(new Intent(intent).addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT
                    | Intent.FLAG_ACTIVITY_PREVIOUS_IS_TOP), options);
            return true;
        }
        // Pass intent to delegate chooser activity with permission token.
'''))

# transparent status bar over app picture: KitKat soft shadow, not black bar (KkWindow.shadowBar)
sub('frameworks/base/core/java/com/android/internal/policy/DecorView.java',
    ('''                    animate && !disallowAnimate,
                    mForceWindowDrawsBarBackgrounds);
        }

        // When we expand the window with''', '''                    animate && !disallowAnimate,
                    mForceWindowDrawsBarBackgrounds);
            if (com.android.internal.compat10.KkWindow.shadowBar(attrs, mWindow.mStatusBarColor, sysUiVisibility)
                    && getParent() != null) {  // compat10
                post(() -> mWindow.dispatchWindowAttributesChanged(mWindow.getAttributes()));
            }
        }

        // When we expand the window with'''))

# KitKat Google service add native library folder to loader like Android 5 (array). its code get KkGmsLoader,
# reflection must reach its two fake fields (grey list)
sub('frameworks/base/core/java/com/android/internal/os/ClassLoaderFactory.java',
    ('''        if (isPathClassLoaderName(classloaderName)) {
            return new PathClassLoader(dexPath, librarySearchPath, parent, arrayOfSharedLibraries);''',
     '''        if (isPathClassLoaderName(classloaderName)
                && com.android.internal.compat10.KkGmsLoader.wanted(dexPath)) {  // compat10
            return com.android.internal.compat10.KkGmsLoader.create(dexPath, librarySearchPath, parent,
                    arrayOfSharedLibraries);
        }
        if (isPathClassLoaderName(classloaderName)) {
            return new PathClassLoader(dexPath, librarySearchPath, parent, arrayOfSharedLibraries);'''))
with open('frameworks/base/config/hiddenapi-greylist.txt', 'a') as f:
    f.write('Lcom/android/internal/compat10/KkGmsLoader;->pathList:Lcom/android/internal/compat10/KkGmsLoader$Folders;\n'
            'Lcom/android/internal/compat10/KkGmsLoader$Folders;->nativeLibraryDirectories:[Ljava/io/File;\n')

# KitKat never call back when sound device is plugged in. its broadcast make AudioPortEventHandler read the list again
sub('frameworks/base/media/java/android/media/AudioPortEventHandler.java',
    ('''                native_setup(new WeakReference<AudioPortEventHandler>(this));''',
     '''                native_setup(new WeakReference<AudioPortEventHandler>(this));
                com.android.internal.compat10.KkAudioDevices.watch(mHandler,
                        AUDIOPORT_EVENT_PORT_LIST_UPDATED);  // compat10'''))

# NFC: Tag has binder of KitKat tag service. Android 10 call on it need other number, and only KitKat's own binder
# can be written on (KkNfc.tag / raw)
sub('frameworks/base/core/java/android/nfc/Tag.java',
    ('''            dest.writeStrongBinder(mTagService.asBinder());''',
     '''            dest.writeStrongBinder(com.android.internal.compat10.KkNfc.raw(mTagService.asBinder()));  // compat10'''),
    ('''                tagService = INfcTag.Stub.asInterface(in.readStrongBinder());''',
     '''                tagService = INfcTag.Stub.asInterface(
                        com.android.internal.compat10.KkNfc.tag(in.readStrongBinder()));  // compat10'''))

# WebView: zygote reserve 130 MB address space for Chromium, but use it only with relro file. Android 10
# WebViewUpdateService make that file, KitKat never. without it Chromium load itself anywhere, and after big app
# split up its memory (Geekbench after its run) no 85 MB in one piece was free. now use reserved space anyway
sub('frameworks/base/native/webview/loader/loader.cpp',
    ('''  int relro_fd = TEMP_FAILURE_RETRY(open(relro, O_RDONLY));
  if (relro_fd == -1) {
    ALOGE("Failed to open relro file %s: %s", relro, strerror(errno));
    return LIBLOAD_FAILED_TO_OPEN_RELRO_FILE;
  }''',
     '''  int relro_fd = TEMP_FAILURE_RETRY(open(relro, O_RDONLY));
  if (relro_fd == -1) {  // compat10: no relro file on KitKat, load into the reserved space without one
    android_namespace_t* ns = android::FindNamespaceByClassLoader(env, clazzLoader);
    if (ns == NULL) return LIBLOAD_FAILED_TO_FIND_NAMESPACE;
    android_dlextinfo info;
    info.flags = ANDROID_DLEXT_RESERVED_ADDRESS | ANDROID_DLEXT_USE_NAMESPACE |
                 ANDROID_DLEXT_RESERVED_ADDRESS_RECURSIVE;
    info.reserved_addr = gReservedAddress;
    info.reserved_size = gReservedSize;
    info.library_namespace = ns;
    if (android_dlopen_ext(lib, RTLD_NOW, &info) == NULL) {
      ALOGE("compat10: %s not loaded into the reserved space: %s", lib, dlerror());
      return LIBLOAD_FAILED_TO_LOAD_LIBRARY;
    }
    return LIBLOAD_SUCCESS;
  }'''))
