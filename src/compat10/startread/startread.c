// startread: big app cold start faster. app read its files in many small pieces at start, and wait for each one
//   startread record <pid> <package> <list>   which pieces of app files are in memory now (after start with empty file cache)
//   startread play <list>                     ask kernel for all of them at once
//   startread forget <list>                   test: drop listed files from memory, other apps do this in time
//   startread wait <package> <list> [...]     play list of package when KitKat start its main process (read event log)
//   startread serve <folder> <package> [...]   daily use: same as wait with <folder>/<package>.list, missing list is recorded by itself
//   startread serve <folder> all               same for every Android 10 app (has code in tree's dalvik-cache)
//   startread serve <folder> all touch         also small push while screen is touched, and full push for KitKat app start
//   startread push                             test: one push of cores (see below)
//   startread drop <file> [...]                drop files from memory (compile.sh: fresh written code would all count as "used")
// while app start, serve ask for all 8 cores at normal top clock for 3 seconds (Instagram 1.95 -> 1.70 s). MediaTek core
// control (HPS) stay on with its heat and battery limit. only its "minimum cores" (stock "1 0") and minimum clock change for that time
// list has only file name, offset and length, never content. read only, it change only file cache
#define _GNU_SOURCE
#define _FILE_OFFSET_BITS 64
#include <fcntl.h>
#include <glob.h>
#include <linux/input.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#define PAGE 4096u
#define GAP 4       /* holes up to this many pages are read too: one longer read is cheaper than two */
#define WORKERS 4
#define PIECE (256 * 1024)

struct range { int file; uint32_t offset, length; };
struct list { char** names; int* fds; int nfiles; struct range* r; int count, next; pthread_mutex_t lock; };

// 1/100 second, integer on purpose. on this phone fork() child start with floating point registers cleared, and compiler
// keep constant in them over fork(). now() was infinite in child
static uint32_t ticks(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (uint32_t)t.tv_sec * 100u + (uint32_t)t.tv_nsec / 10000000u; }
static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }

static long record_file(const char* path, FILE* out) {
    int fd = open(path, O_RDONLY | O_NOATIME); struct stat st; long total = 0;
    if (fd < 0) return 0;
    if (fstat(fd, &st) || !S_ISREG(st.st_mode) || st.st_size == 0 || st.st_size > 0x30000000) { close(fd); return 0; }
    size_t pages = (st.st_size + PAGE - 1) / PAGE; unsigned char* in = malloc(pages);
    void* m = mmap(NULL, st.st_size, PROT_READ, MAP_SHARED, fd, 0);
    if (m != MAP_FAILED && in && !mincore(m, st.st_size, in)) {
        size_t i = 0; int named = 0;
        while (i < pages) {
            if (!(in[i] & 1)) { i++; continue; }
            size_t start = i++, end = i;
            while (i < pages && i - end < GAP) { if (in[i] & 1) end = i + 1; i++; }
            if (!named) { fprintf(out, "F %s\n", path); named = 1; }
            fprintf(out, "%zu %zu\n", start, end - start); total += end - start; i = end;
        }
    }
    if (m != MAP_FAILED) munmap(m, st.st_size);
    free(in); close(fd); return total;
}

static int record(const char* pid, const char* package, const char* to) {
    char path[600], line[1024], name[600]; char* seen[2000]; int n = 0; long total = 0;
    snprintf(path, sizeof path, "/proc/%s/maps", pid); FILE* maps = fopen(path, "r"); FILE* out = fopen(to, "w");
    if (!maps || !out) { perror("record"); return 1; }
    while (fgets(line, sizeof line, maps)) {
        char* p = strchr(line, '/'); if (!p) continue;
        p[strcspn(p, "\n")] = 0;
        if (!strstr(p, package) || strstr(p, "(deleted)")) continue;
        if (!strncmp(p, "/data/compat10/", 15)) p += 14;  /* the app's tree; its /data/app and /data/data are KitKat's */
        if (!strncmp(p, "/data/dalvik-cache/", 19)) snprintf(name, sizeof name, "/data/compat10%s", p); else snprintf(name, sizeof name, "%s", p);
        int i; for (i = 0; i < n && strcmp(seen[i], name); i++) ;
        if (i < n || n == 2000) continue;
        seen[n++] = strdup(name); total += record_file(name, out);
    }
    fclose(maps); fclose(out); printf("recorded %d files, %ld MB\n", n, total / 256); return total ? 0 : 1;
}

static void* worker(void* arg) {
    struct list* l = arg;
    for (;;) {
        pthread_mutex_lock(&l->lock); int i = l->next++; pthread_mutex_unlock(&l->lock);
        if (i >= l->count) return NULL;
        readahead(l->fds[l->r[i].file], l->r[i].offset, l->r[i].length);
    }
}

static int play(const char* from) {
    struct list l; memset(&l, 0, sizeof l); pthread_mutex_init(&l.lock, NULL); char line[1024]; double t = now(); uint64_t bytes = 0; int room = 0;
    FILE* in = fopen(from, "r"); if (!in) return 1;
    l.fds = malloc(2000 * sizeof(int));
    while (fgets(line, sizeof line, in)) {
        line[strcspn(line, "\n")] = 0;
        if (line[0] == 'F') { if (l.nfiles == 2000) break; l.fds[l.nfiles++] = open(line + 2, O_RDONLY | O_NOATIME | O_CLOEXEC); continue; }
        unsigned start, len; if (!l.nfiles || l.fds[l.nfiles - 1] < 0 || sscanf(line, "%u %u", &start, &len) != 2) continue;
        uint32_t off = start * PAGE, left = len * PAGE; bytes += left;
        while (left) {
            uint32_t k = left < PIECE ? left : PIECE;
            if (l.count == room) { room = room ? room * 2 : 4096; l.r = realloc(l.r, room * sizeof *l.r); if (!l.r) return 1; }
            l.r[l.count++] = (struct range){l.nfiles - 1, off, k}; off += k; left -= k;
        }
    }
    fclose(in); pthread_t w[WORKERS]; for (int i = 0; i < WORKERS; i++) pthread_create(&w[i], NULL, worker, &l);
    for (int i = 0; i < WORKERS; i++) pthread_join(w[i], NULL);
    for (int i = 0; i < l.nfiles; i++) if (l.fds[i] >= 0) close(l.fds[i]);
    free(l.fds); free(l.r); printf("asked for %llu MB in %d pieces, %.0f ms\n", (unsigned long long)(bytes >> 20), l.count, (now() - t) * 1000); fflush(stdout); return 0;
}

static int forget(const char* from) {
    char line[1024]; FILE* in = fopen(from, "r"); int n = 0; if (!in) return 1;
    while (fgets(line, sizeof line, in)) if (line[0] == 'F') {
        line[strcspn(line, "\n")] = 0; int fd = open(line + 2, O_RDONLY | O_NOATIME);
        if (fd >= 0) { posix_fadvise(fd, 0, 0, POSIX_FADV_DONTNEED); close(fd); n++; }
    }
    fclose(in); printf("dropped %d files\n", n); return 0;
}

static void drop_file(const char* path) {
    int fd = open(path, O_RDONLY | O_NOATIME);
    if (fd >= 0) { posix_fadvise(fd, 0, 0, POSIX_FADV_DONTNEED); close(fd); }
}

// app's own files (package, splits, compiled code). return number of compiled code files, 0 = not Android 10 app
static int own_files(const char* package, int drop) {
    static const char* kinds[] = {"/data/compat10/data/dalvik-cache/arm/data@app@%s-*@classes.[dva]*", "/data/app/%s-*.apk", "/data/app/%s.splits/*.apk"};
    int code = 0;
    for (int k = 0; k < (drop ? 3 : 1); k++) {
        char pattern[600]; glob_t g; snprintf(pattern, sizeof pattern, kinds[k], package);
        if (glob(pattern, 0, NULL, &g)) continue;
        for (size_t i = 0; drop && i < g.gl_pathc; i++) drop_file(g.gl_pathv[i]);
        if (!k) code = g.gl_pathc;
        globfree(&g);
    }
    return code;
}

#define PUSH_T 300 /* 3 s */
#define HPS "/proc/hps/num_base_perf_serv"
#define MINIMUM "/sys/devices/system/cpu/cpu%d/cpufreq/scaling_min_freq"
#define STOCK_KHZ 403000
static const int kTop[2] = {1690000, 2002000};  /* small cores, big cores */

static int put(const char* path, const char* text) { int fd = open(path, O_WRONLY), n = -1; if (fd >= 0) { n = write(fd, text, strlen(text)); close(fd); } return n > 0; }
static int get(const char* path, char* text, int size) { int fd = open(path, O_RDONLY), n = -1; if (fd >= 0) { n = read(fd, text, size - 1); close(fd); } text[n > 0 ? n : 0] = 0; return n > 0; }

// touch: idle phone has one small core on, more need about 0.25 s, same as tray animation. two small + two big are enough
#define TOUCH_T 100 /* 1 s */
#define TOUCH_KHZ 1144000

// back to stock value, but only if our value is still there. MediaTek service use same switch. clock first, it is gone with the core
static void lower(int cores, int small_khz, int big_khz) {
    char path[100], text[64], stock[16]; int a = 0, b = 0; snprintf(stock, sizeof stock, "%d", STOCK_KHZ);
    for (int i = 0; i < 2; i++) { snprintf(path, sizeof path, MINIMUM, i * 4); if (get(path, text, sizeof text) && atoi(text) == (i ? big_khz : small_khz)) put(path, stock); }
    if (get(HPS, text, sizeof text) && sscanf(text, "%d %d", &a, &b) == 2 && a == cores && b == cores) put(HPS, "1 0");
}
static void push_end(void) { lower(4, kTop[0], kTop[1]); }
static void touch_end(void) { lower(2, TOUCH_KHZ, TOUCH_KHZ); }

static void raise_to(const char* cores, int small_khz, int big_khz) {
    char path[100], text[16]; put(HPS, cores);
    for (int i = 0; i < 2; i++) {
        snprintf(path, sizeof path, MINIMUM, i * 4); snprintf(text, sizeof text, "%d", i ? big_khz : small_khz);
        for (int n = 0; n < 15 && !put(path, text); n++) usleep(20000);  /* the big cores need a moment to come up */
    }
}

static int touch_screen(void) {
    char path[40]; unsigned long bits[ABS_MAX / (8 * sizeof(long)) + 1];
    for (int i = 0; i < 16; i++) {
        snprintf(path, sizeof path, "/dev/input/event%d", i); int fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC); if (fd < 0) continue;
        memset(bits, 0, sizeof bits);
        if (ioctl(fd, EVIOCGBIT(EV_ABS, sizeof bits), bits) > 0 && (bits[ABS_MT_POSITION_X / (8 * sizeof(long))] >> (ABS_MT_POSITION_X % (8 * sizeof(long))) & 1)) return fd;
        close(fd);
    }
    return -1;
}

// only check if something came from touch screen. position is thrown away, not read
static void watch_touch(volatile uint32_t* until) {
    pid_t parent = getpid(); if (fork()) return;
    int fd = touch_screen(); if (fd < 0) { printf("no touch screen found\n"); fflush(stdout); _exit(1); }
    char events[64 * sizeof(struct input_event)]; struct pollfd p = {fd, POLLIN, 0};
    for (;;) {
        if (poll(&p, 1, -1) < 0 || (p.revents & (POLLERR | POLLHUP)) || getppid() != parent) _exit(0);
        int ours = *until < ticks(); if (ours) raise_to("2 2", TOUCH_KHZ, TOUCH_KHZ);
        uint32_t last = ticks();
        while (ticks() - last < TOUCH_T) { int n = 0; while (read(fd, events, sizeof events) > 0) n = 1; if (n) last = ticks(); usleep(250000); }
        if (ours) touch_end();
    }
}

// until: shared by all pushes. start during other push only make it longer
static void push(volatile uint32_t* until) {
    uint32_t t = ticks(); int running = *until > t; *until = t + PUSH_T;
    if (running || fork()) return;
    raise_to("4 4", kTop[0], kTop[1]);
    while (ticks() < *until) usleep(50000);
    *until = 0; push_end(); _exit(0);
}

// one start of listed app. own process, so next start is not missed
static void started(const char* folder, const char* package, const char* pid) {
    char path[600], fresh[620]; snprintf(path, sizeof path, "%s/%s.list", folder, package); snprintf(fresh, sizeof fresh, "%s.new", path);
    if (fork()) return;
    if (!access(path, R_OK)) _exit(play(path));
    own_files(package, 1);  /* what is in memory from earlier use would all count as needed. Slows down this one start */
    sleep(7);
    if (!record(pid, package, fresh)) rename(fresh, path); else unlink(fresh);
    fflush(stdout); _exit(0);
}

static int serve(int argc, char** argv) {
    signal(SIGCHLD, SIG_IGN); push_end(); touch_end();  /* in case an earlier helper was killed during a push */
    volatile uint32_t* until = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0); if (until == MAP_FAILED) return 1;
    int touch = argc == 5 && !strcmp(argv[4], "touch"); if (touch) watch_touch(until);
    for (;;) {
        int end[2]; char line[1024], key[300], pid[16]; double t0 = now(); if (pipe(end)) return 1;
        pid_t child = fork();
        if (!child) {
            prctl(PR_SET_PDEATHSIG, SIGKILL); dup2(end[1], 1); close(end[0]); close(end[1]);
            execl("/system/bin/logcat", "logcat", "-b", "events", "-v", "raw", "-s", "am_proc_start", (char*)NULL); _exit(127);
        }
        close(end[1]); FILE* log = fdopen(end[0], "r");
        while (log && !strcmp(argv[3], "all") && fgets(line, sizeof line, log)) {
            // [user,pid,uid,process,activity,package/class]: only main process of app, started to show screen
            char part[256];
            if (now() - t0 > 0.5 && sscanf(line, "[%*d,%15[0-9],%*d,%255[A-Za-z0-9_.],activity,%255[A-Za-z0-9_.]/", pid, key, part) == 3) {
                int ours = !strcmp(key, part) && own_files(key, 0);
                if (ours || touch) push(until);
                if (ours) started(argv[2], key, pid);
            }
        }
        while (log && fgets(line, sizeof line, log)) for (int i = 3; i < argc; i++) {
            snprintf(key, sizeof key, ",%s,activity,", argv[i]);
            if (now() - t0 > 0.5 && strstr(line, key) && sscanf(line, "[%*d,%15[0-9],", pid) == 1) { push(until); started(argv[2], argv[i], pid); }  /* the log's old lines come at once */
        }
        if (log) fclose(log);
        kill(child, SIGKILL); sleep(5);
    }
}

int main(int argc, char** argv) {
    if (argc == 5 && !strcmp(argv[1], "record")) return record(argv[2], argv[3], argv[4]);
    if (argc == 3 && !strcmp(argv[1], "play")) return play(argv[2]);
    if (argc >= 4 && !strcmp(argv[1], "serve")) return serve(argc, argv);
    if (argc >= 3 && !strcmp(argv[1], "drop")) {
        for (int i = 2; i < argc; i++) { int fd = open(argv[i], O_RDONLY); if (fd >= 0) { fsync(fd); posix_fadvise(fd, 0, 0, POSIX_FADV_DONTNEED); close(fd); } }
        return 0;
    }
    if (argc == 2 && !strcmp(argv[1], "push")) {  /* test: one push, waits for its end */
        static uint32_t until; until = 0; push(&until); return wait(NULL) < 0;
    }
    if (argc == 3 && !strcmp(argv[1], "forget")) return forget(argv[2]);
    if (argc >= 4 && !strcmp(argv[1], "wait")) {
        int end[2]; char line[1024], key[300]; if (pipe(end)) return 1;
        if (!fork()) {  /* not popen(): there is no /bin/sh here */
            prctl(PR_SET_PDEATHSIG, SIGKILL); dup2(end[1], 1); close(end[0]); close(end[1]);
            execl("/system/bin/logcat", "logcat", "-b", "events", "-v", "raw", "-s", "am_proc_start", (char*)NULL); _exit(127);
        }
        close(end[1]); FILE* log = fdopen(end[0], "r");
        double t0 = now();
        while (log && fgets(line, sizeof line, log)) for (int i = 2; i + 1 < argc; i += 2) {
            snprintf(key, sizeof key, ",%s,activity,", argv[i]);
            if (now() - t0 > 0.5 && strstr(line, key)) play(argv[i + 1]);
        }
        return 1;
    }
    fprintf(stderr, "usage: see the top of startread.c\n"); return 2;
}
