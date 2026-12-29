// compat10_propgen <src_area> <compat10.prop> <out_area>
//
// read KitKat property area (normally /dev/__properties__), write a copy where build identity and security
// values are Android 10, not KitKat (4.4.2, KOT49H, ro.debuggable=1, ro.secure=0 ...)
// enter.sh bind this copy over /dev/__properties__ inside compat10 tree. so native app that read the area direct see
// stock Android 10 phone, and our bionic still read the real live area (COMPAT10_PROP_LIVE) for dynamic values
//
// copy has exact same size and trie layout. only prop_info values (and their length
// byte) change, never structure, so offsets are still right. new values come from two places:
//   1. every key that is in compat10.prop too (sdk 29, release 10, build id/fingerprint, debuggable=0
//      ro.secure=1, locked bootloader and usb values ...)
//   2. signature sweep: rewrite any "4.4.2"/"KOT49H"/"KTU84" left inside other values
//      (ro.build.description, ro.*.build.fingerprint) that compat10.prop does not name
//
// static build in phone's Debian chroot (gcc), root run it at zygote start. live state is not touched,
// only read source file and write output file
//
// compat10: part of Android 10 subsystem, see README.md
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define HDR 128   /* prop_area header: bytes_used, serial, magic, version, reserved[28] */
#define VLEN 92   /* PROP_VALUE_MAX in the legacy area (KitKat and Android 10) */

static uint32_t rd32(const unsigned char *p) {
    return (uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}
static void wr32(unsigned char *p, uint32_t v) {
    p[0] = (unsigned char)v; p[1] = (unsigned char)(v >> 8);
    p[2] = (unsigned char)(v >> 16); p[3] = (unsigned char)(v >> 24);
}

// key=value override from compat10.prop
#define MAXK 256
static char *k_name[MAXK], *k_val[MAXK];
static int k_n;

static const char *lookup(const char *name) {
    for (int i = 0; i < k_n; i++)
        if (strcmp(k_name[i], name) == 0) return k_val[i];
    return NULL;
}

// raw reader must never see these. for keys that compat10.prop does not name
static const struct { const char *from, *to; } SIG[] = {
    {"4.4.2", "10"},
    {"KOT49H", "QP1A.190711.020"},
    {"KTU84P", "QP1A.190711.020"},
    {"KTU84", "QP1A.190711.020"},
};

// replace every signature in `in`. return 1 and fill `out` (NUL-terminated) if something changed
static int sig_replace(const char *in, char *out) {
    char buf[512];
    size_t bl = 0;
    int hit = 0;
    const char *p = in;
    while (*p && bl < sizeof(buf) - 1) {
        int matched = 0;
        for (unsigned i = 0; i < sizeof(SIG) / sizeof(SIG[0]); i++) {
            size_t fl = strlen(SIG[i].from);
            if (strncmp(p, SIG[i].from, fl) == 0) {
                size_t tl = strlen(SIG[i].to);
                if (bl + tl < sizeof(buf) - 1) { memcpy(buf + bl, SIG[i].to, tl); bl += tl; }
                p += fl; matched = 1; hit = 1;
                break;
            }
        }
        if (!matched) buf[bl++] = *p++;
    }
    buf[bl] = 0;
    if (!hit) return 0;
    if (bl > VLEN - 1) bl = VLEN - 1;
    memcpy(out, buf, bl); out[bl] = 0;
    return 1;
}

static unsigned char *A;      /* whole area */
static size_t sz;
static int changed;

static void rewrite_info(uint32_t off) {
    if (off == 0 || (size_t)HDR + off + 4 + VLEN > sz) return;
    unsigned char *pi = A + HDR + off;
    uint32_t serial = rd32(pi);
    size_t name_off = (size_t)HDR + off + 4 + VLEN;
    if (name_off >= sz) return;
    const char *name = (const char *)(A + name_off);
    size_t maxn = sz - name_off;
    if (strnlen(name, maxn) == maxn) return;        /* name not terminated in buffer */

    char *value = (char *)(pi + 4);
    size_t vl = serial >> 24;
    if (vl >= VLEN) vl = VLEN - 1;
    char cur[VLEN];
    memcpy(cur, value, vl); cur[vl] = 0;

    const char *nv = lookup(name);
    char tmp[VLEN];
    if (nv == NULL && sig_replace(cur, tmp)) nv = tmp;
    if (nv == NULL) return;

    size_t nlv = strlen(nv);
    if (nlv > VLEN - 1) nlv = VLEN - 1;
    if (nlv == strlen(cur) && memcmp(cur, nv, nlv) == 0) return;   /* already equal */

    memset(value, 0, VLEN);
    memcpy(value, nv, nlv);
    wr32(pi, (uint32_t)((nlv << 24) | (serial & 0x00ffffffu)));
    changed++;
}

// prop_bt: namelen(+0), prop(+4), left(+8), right(+12), children(+16). offset is from data area
static void walk(uint32_t off, int depth) {
    if (depth > 4096) return;
    if ((size_t)HDR + off + 20 > sz) return;
    const unsigned char *bt = A + HDR + off;
    uint32_t prop = rd32(bt + 4), left = rd32(bt + 8), right = rd32(bt + 12), children = rd32(bt + 16);
    if (prop) rewrite_info(prop);
    if (left) walk(left, depth + 1);
    if (right) walk(right, depth + 1);
    if (children) walk(children, depth + 1);
}

int main(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "usage: %s <src_area> <compat10.prop> <out_area>\n", argv[0]);
        return 2;
    }
    FILE *f = fopen(argv[2], "r");
    if (!f) { perror("compat10.prop"); return 2; }
    char line[1024];
    while (fgets(line, sizeof line, f) && k_n < MAXK) {
        if (line[0] == '#') continue;
        char *eq = strchr(line, '=');
        if (!eq) continue;
        *eq = 0;
        char *name = line, *val = eq + 1;
        size_t vl = strlen(val);
        while (vl && (val[vl - 1] == '\n' || val[vl - 1] == '\r')) val[--vl] = 0;
        if (!*name) continue;
        k_name[k_n] = strdup(name);
        k_val[k_n] = strdup(val);
        k_n++;
    }
    fclose(f);

    FILE *s = fopen(argv[1], "rb");
    if (!s) { perror("src_area"); return 2; }
    fseek(s, 0, SEEK_END);
    long n = ftell(s);
    fseek(s, 0, SEEK_SET);
    if (n <= HDR) { fprintf(stderr, "area too small (%ld bytes)\n", n); fclose(s); return 2; }
    A = malloc((size_t)n);
    sz = (size_t)n;
    if (!A || fread(A, 1, (size_t)n, s) != (size_t)n) { perror("read"); return 2; }
    fclose(s);

    if (memcmp(A + 8, "PROP", 4) != 0) {
        fprintf(stderr, "bad magic: not a legacy property area\n");
        return 2;
    }
    walk(0, 0);

    FILE *o = fopen(argv[3], "wb");
    if (!o) { perror("out_area"); return 2; }
    if (fwrite(A, 1, sz, o) != sz) { perror("write"); return 2; }
    fclose(o);
    fprintf(stderr, "compat10_propgen: %d value(s) rewritten, %zu bytes, %d override(s) loaded\n",
            changed, sz, k_n);
    return 0;
}
