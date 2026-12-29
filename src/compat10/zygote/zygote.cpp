// compat10_zygote serve            : make the two sockets (normally init do it), then become Android 10 zygote
// compat10_zygote spawn <args...>  : ask running zygote to start a process, print its pid
// run inside compat10 tree. sockets are in /data/zygote (/data/compat10/data/zygote for KitKat)
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>

#include <string>

static const char* kDir = "/data/zygote";
static const char* kZygote = "/data/zygote/zygote";
static const char* kUsapPool = "/data/zygote/usap_pool";
static const gid_t kSystem = 1000;

[[noreturn]] static void fail(const char* what) {
    fprintf(stderr, "compat10_zygote: %s: %s\n", what, strerror(errno));
    exit(1);
}

static sockaddr_un address(const char* path) {
    sockaddr_un a = {};
    a.sun_family = AF_UNIX;
    strlcpy(a.sun_path, path, sizeof(a.sun_path));
    return a;
}

static void makeSocket(const char* path, const char* env) {
    const int fd = socket(AF_UNIX, SOCK_STREAM, 0);  // stay open over exec
    if (fd < 0) fail("socket");
    unlink(path);
    const sockaddr_un a = address(path);
    if (bind(fd, reinterpret_cast<const sockaddr*>(&a), sizeof(a))) fail(path);
    if (chown(path, 0, kSystem) || chmod(path, 0660)) fail("socket rights");
    setenv(env, std::to_string(fd).c_str(), 1);
}

// zygote stop at first fork if it has a file it does not know. so keep nothing from shell
static void cleanFiles() {
    const int null = open("/dev/null", O_RDWR);
    if (null < 0) fail("/dev/null");
    for (int i = 0; i < 3; i++) dup2(null, i);
    for (int i = 3; i < 1024; i++) close(i);
}

static int serve() {
    if (mkdir(kDir, 0750) && errno != EEXIST) fail(kDir);
    if (chown(kDir, 0, kSystem) || chmod(kDir, 0750)) fail("directory rights");
    cleanFiles();  // message after here is lost. zygote itself write to logcat
    makeSocket(kZygote, "ANDROID_SOCKET_zygote");
    makeSocket(kUsapPool, "ANDROID_SOCKET_usap_pool_primary");
    execl("/system/bin/app_process32", "app_process32", "-Xzygote", "/system/bin", "--zygote",
          "--socket-name=zygote", nullptr);
    fail("app_process32");
}

static int spawn(int argc, char** argv) {
    const int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    const sockaddr_un a = address(kZygote);
    if (fd < 0 || connect(fd, reinterpret_cast<const sockaddr*>(&a), sizeof(a))) fail("connect");
    const timeval timeout = {20, 0};
    setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, sizeof(timeout));
    // same text format as KitKat: number of arguments, then one per line
    std::string m = std::to_string(argc) + "\n";
    for (int i = 0; i < argc; i++) m += std::string(argv[i]) + "\n";
    if (write(fd, m.data(), m.size()) != static_cast<ssize_t>(m.size())) fail("write");
    unsigned char r[5];  // pid (big endian), then 1 if wrapper was used
    for (size_t got = 0; got < sizeof(r);) {
        const ssize_t n = read(fd, r + got, sizeof(r) - got);
        if (n == 0) errno = ECONNRESET;
        if (n <= 0) fail("no answer");
        got += n;
    }
    const int pid = r[0] << 24 | r[1] << 16 | r[2] << 8 | r[3];
    printf("pid %d\n", pid);
    return pid > 0 ? 0 : 1;
}

int main(int argc, char** argv) {
    if (argc == 2 && !strcmp(argv[1], "serve")) return serve();
    if (argc > 2 && !strcmp(argv[1], "spawn")) return spawn(argc - 2, argv + 2);
    fprintf(stderr, "usage: compat10_zygote serve | spawn <args...>\n");
    return 2;
}
