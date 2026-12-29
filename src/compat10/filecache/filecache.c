// filecache: cached file can use high memory on ZP999 stock kernel
//
// MediaTek inode_init_always() (fs/inode.c) give every file page mask (GFP_HIGHUSER_MOVABLE & ~__GFP_HIGHMEM) |
// __GFP_SLOWHIGHMEM = 0x020200d8. so cached file goes to low memory (481 MB), high memory (2.4 GB) only when low is full,
// and then kswapd empty low memory again. big app is read from storage again and again while 1 GB is free
// here we put Linux GFP_HIGHUSER_MOVABLE = 0x000200da back: change the two instructions that hold the mask, memory only
// file that kernel know already keep old mask until it is forgotten. rmmod put old instructions back, restart too
//
// only for kernel 3.10.35 of 2015-10-16. both instructions are compared before write, by kernel's own ftrace_modify_code(),
// same way ftrace use it. no kernel headers: struct module has only three fields the loader need, offset is read from
// load_module() and sys_delete_module() of that kernel
// with -DDRY: only compare, print result, do not stay loaded
typedef int (*modify_t)(unsigned long pc, unsigned long old, unsigned long new_, _Bool validate);
typedef void (*call_t)(void);

extern int printk(const char* format, ...) __attribute__((format(printf, 1, 2)));
extern unsigned long kallsyms_lookup_name(const char* name);
extern int stop_machine(int (*fn)(void*), void* data, const void* cpus);

#define FAILED (-22) /* -EINVAL */
#define LOW_AT 0xd4  /* mov r2, #0xd8 */
#define HIGH_AT 0xdc /* movt r2, #0x202 */

static const unsigned long kStock[2] = {0xe3a020d8, 0xe3402202}, kFixed[2] = {0xe3a020da, 0xe3402002};
static unsigned long where;
static modify_t modify;
static call_t text_rw, text_ro;

struct change { const unsigned long *from, *to; };

// all other cores stand still here
static int swap(void* data) {
    const struct change* c = data;
    int rc = modify(where + LOW_AT, c->from[0], c->to[0], 1);
    if (rc) return rc;
    rc = modify(where + HIGH_AT, c->from[1], c->to[1], 1);
    if (rc) modify(where + LOW_AT, c->to[0], c->from[0], 1);
    return rc;
}

static int change(const unsigned long* from, const unsigned long* to) {
    struct change c = {from, to};
    int rc;
    text_rw();
    rc = stop_machine(swap, &c, 0);
    text_ro();
    return rc;
}

static int start(void) {
    unsigned long low, high;
    where = kallsyms_lookup_name("inode_init_always");
    modify = (modify_t)kallsyms_lookup_name("ftrace_modify_code");
    text_rw = (call_t)kallsyms_lookup_name("set_kernel_text_rw");
    text_ro = (call_t)kallsyms_lookup_name("set_kernel_text_ro");
    if (!where || !modify || !text_rw || !text_ro) {
        printk("compat10 filecache: a kernel function is missing, nothing changed\n");
        return FAILED;
    }
    low = *(volatile unsigned long*)(where + LOW_AT);
    high = *(volatile unsigned long*)(where + HIGH_AT);
    if (low != kStock[0] || high != kStock[1]) {
        printk("compat10 filecache: other code found (%08lx %08lx), nothing changed\n", low, high);
        return FAILED;
    }
#ifdef DRY
    printk("compat10 filecache: test only, all found, nothing changed\n");
    return FAILED;
#else
    if (change(kStock, kFixed)) {
        printk("compat10 filecache: the kernel refused the change\n");
        return FAILED;
    }
    printk("compat10 filecache: files may use high memory\n");
    return 0;
#endif
}

static void stop(void) {
    printk("compat10 filecache: stock code %s\n", change(kFixed, kStock) ? "NOT put back" : "put back");
}

// only first fields of struct module we need. size is a bit bigger than kernel one
struct module_part {
    char head[0x0c];
    char name[0xbc - 0x0c];
    int (*init)(void);
    char middle[0x154 - 0xc0];
    void (*exit)(void);
    char tail[0x180 - 0x158];
};
_Static_assert(__builtin_offsetof(struct module_part, init) == 0xbc && __builtin_offsetof(struct module_part, exit) == 0x154, "offsets");

struct module_part __this_module __attribute__((section(".gnu.linkonce.this_module"), aligned(64))) = {
    .name = "compat10_filecache", .init = start, .exit = stop};

#define INFO(n, text) static const char n[] __attribute__((section(".modinfo"), used, aligned(1))) = text
INFO(info_license, "license=GPL");
INFO(info_depends, "depends=");
INFO(info_vermagic, "vermagic=3.10.35 SMP preempt mod_unload ARMv7 ");
