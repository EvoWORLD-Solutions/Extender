// peek <tid>: registers of running thread, memory around r0/r4 and on its stack, and mappings they are in. change nothing
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <sys/ptrace.h>
#include <sys/wait.h>
#include <sys/user.h>
#ifndef __WALL
#define __WALL 0x40000000
#endif
static int tid;
static void where(unsigned long a) {
    char p[64], l[512]; snprintf(p, sizeof p, "/proc/%d/maps", tid); FILE *f = fopen(p, "r");
    while (f && fgets(l, sizeof l, f)) { unsigned long s, e; if (sscanf(l, "%lx-%lx", &s, &e) == 2 && a >= s && a < e) printf("      %s", l); }
    if (f) fclose(f);
}
static void dump(const char *n, unsigned long a, int words) {
    printf("%s %08lx\n", n, a); where(a);
    for (int i = 0; i < words; i++) { errno = 0; long v = ptrace(PTRACE_PEEKDATA, tid, (void *)((a & ~3) + i * 4), 0); if (errno) { printf(" ?\n"); return; } printf(" %08lx%s", v, i % 8 == 7 ? "\n" : ""); }
    printf("\n");
}
int main(int c, char **v) {
    tid = atoi(v[1]); int st; struct user_regs r;
    if (ptrace(PTRACE_ATTACH, tid, 0, 0)) { perror("attach"); return 1; }
    waitpid(tid, &st, __WALL);
    ptrace(PTRACE_GETREGS, tid, 0, &r);
    for (int i = 0; i < 17; i++) printf("r%-2d %08lx%s", i, r.uregs[i], i % 6 == 5 ? "\n" : "  ");
    printf("\n");
    dump("r0", r.uregs[0] - 32, 24); dump("r4", r.uregs[4], 8); dump("r5", r.uregs[5], 8); dump("sp", r.uregs[13], 16);
    unsigned long o = c > 2 ? strtoul(v[2], 0, 0) : 0;   // <offset>: follow r5 as object
    if (o) dump("r5+off", r.uregs[5] + o, 16);
    ptrace(PTRACE_DETACH, tid, 0, 0); return 0;
}
