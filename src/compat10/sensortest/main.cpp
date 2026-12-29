#include <binder/ProcessState.h>
#include <sensor/Sensor.h>
#include <sensor/SensorEventQueue.h>
#include <sensor/SensorManager.h>
#include <android/sensor.h>
#include <poll.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>
#include <utils/Timers.h>
using namespace android;
int main(int argc, char** argv) {
    if (argc < 3) return 1;
    ProcessState::self()->startThreadPool();
    SensorManager& m = SensorManager::getInstanceForPackage(String16("compat10"));
    Sensor const* const* list;
    ssize_t n = m.getSensorList(&list);
    for (ssize_t i = 0; i < n; i++) printf("# type %d handle 0x%x min %d us  %s\n", list[i]->getType(), list[i]->getHandle(), list[i]->getMinDelay(), list[i]->getName().string());
    if (argc == 3) return 0;
    sp<SensorEventQueue> q = m.createEventQueue();
    if (q == nullptr) { printf("no queue\n"); return 1; }
    for (int i = 3; i < argc; i++) {
        Sensor const* s = m.getDefaultSensor(atoi(argv[i]));
        printf("# %s: %d\n", argv[i], s ? q->enableSensor(s, atoi(argv[2])) : -999);
    }
    nsecs_t end = systemTime() + seconds(atoi(argv[1]));
    while (systemTime() < end) {
        pollfd p = {q->getFd(), POLLIN, 0};
        poll(&p, 1, 200);
        ASensorEvent e[16];
        ssize_t c;
        while ((c = q->read(e, 16)) > 0)
            for (ssize_t i = 0; i < c; i++)
                printf("%d,%lld,%.4f,%.4f,%.4f,%.4f,%d\n", e[i].type, (long long)(e[i].timestamp / 1000), e[i].data[0], e[i].data[1], e[i].data[2], e[i].data[3], e[i].vector.status);
    }
    timespec t;
    clock_gettime(CLOCK_PROCESS_CPUTIME_ID, &t);
    printf("# cpu %ld ms\n", (long)(t.tv_sec * 1000 + t.tv_nsec / 1000000));
    return 0;
}
