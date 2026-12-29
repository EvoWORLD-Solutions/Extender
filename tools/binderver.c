// print binder protocol version of kernel (read only: open node, one ioctl)
#include <stdio.h>
#include <fcntl.h>
#include <unistd.h>
#include <errno.h>
#include <string.h>
#include <sys/ioctl.h>

struct binder_version { signed long protocol_version; };
#define BINDER_VERSION _IOWR('b', 9, struct binder_version)

int main(int argc, char **argv)
{
    const char *dev = argc > 1 ? argv[1] : "/dev/binder";
    struct binder_version v = { -1 };
    int fd = open(dev, O_RDWR | O_CLOEXEC);
    if (fd < 0) { printf("%s: open: %s\n", dev, strerror(errno)); return 1; }
    if (ioctl(fd, BINDER_VERSION, &v) < 0) {
        printf("%s: BINDER_VERSION: %s\n", dev, strerror(errno));
        close(fd);
        return 1;
    }
    printf("%s: protocol version %ld (sizeof(long)=%zu, ioctl=0x%lx)\n",
           dev, v.protocol_version, sizeof(long), (unsigned long)BINDER_VERSION);
    close(fd);
    return 0;
}
