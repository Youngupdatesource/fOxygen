/*
 * axps: reads /proc for Process Manager in a single exec (plain libc, no extras).
 *
 *   libaxps.so list          every live process, one tab separated line each
 *   libaxps.so info <pid>    the sections of one process the detail dialog shows
 *
 * list prints "#AXPS 1 <CLOCK_MONOTONIC ns at the start of the scan>" and then, per process:
 *   pid ppid state utime+stime starttime threads rss_pages uid selinux_domain comm argv0
 * "-" stands for an unknown SELinux domain and uid is -1 when it could not be read. comm and
 * argv0 never contain tabs or newlines.
 *
 * info prints the sections #STATUS #CMDLINE #EXE #CGROUP #CPUSET #OOMADJ #OOMSCORE #SMAPS and
 * #STATM, the same shape as the shell fallback in ProcessReader. #SMAPS holds the Pss, Rss,
 * Swap and SwapPss lines, taken from smaps_rollup, else summed from smaps (kernels before 4.14),
 * else left empty when the caller may not read either.
 */

#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/xattr.h>
#include <time.h>
#include <unistd.h>

static const char kMagic[] = "#AXPS 1";
static const int kStatFields = 22;
static const size_t kPathMax = 320;

struct StatRow {
    int pid;
    int ppid;
    char state;
    unsigned long long ticks;
    unsigned long long start;
    int threads;
    unsigned long long rss;
    char comm[64];
};

struct Mem {
    unsigned long long pss;
    unsigned long long rss;
    unsigned long long swap;
    unsigned long long swap_pss;
};

static void clean(char *s) {
    for (; *s; ++s) {
        unsigned char c = (unsigned char) *s;
        if (c < 0x20 || c == 0x7f) *s = ' ';
    }
}

static ssize_t read_file(const char *path, char *buf, size_t cap) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    size_t used = 0;
    while (used + 1 < cap) {
        ssize_t n = read(fd, buf + used, cap - 1 - used);
        if (n < 0) {
            if (errno == EINTR) continue;
            if (used == 0) {
                close(fd);
                return -1;
            }
            break;
        }
        if (n == 0) break;
        used += (size_t) n;
    }
    close(fd);
    buf[used] = '\0';
    return (ssize_t) used;
}

static bool parse_stat(char *buf, StatRow *row) {
    char *open_paren = strchr(buf, '(');
    char *close_paren = strrchr(buf, ')');
    if (!open_paren || !close_paren || close_paren < open_paren) return false;

    row->pid = atoi(buf);
    size_t len = (size_t) (close_paren - open_paren - 1);
    if (len >= sizeof(row->comm)) len = sizeof(row->comm) - 1;
    memcpy(row->comm, open_paren + 1, len);
    row->comm[len] = '\0';
    clean(row->comm);

    unsigned long long f[kStatFields];
    memset(f, 0, sizeof(f));
    char state = '?';
    int count = 0;
    char *p = close_paren + 1;
    while (count < kStatFields) {
        while (*p == ' ') p++;
        if (*p == '\0' || *p == '\n') break;
        if (count == 0) {
            state = *p;
            while (*p != '\0' && *p != ' ') p++;
        } else {
            char *end = p;
            f[count] = strtoull(p, &end, 10);
            if (end == p) {
                while (*p != '\0' && *p != ' ') p++;
            } else {
                p = end;
            }
        }
        count++;
    }
    if (count < kStatFields) return false;

    row->state = state;
    row->ppid = (int) f[1];
    row->ticks = f[11] + f[12];
    row->threads = (int) f[17];
    row->start = f[19];
    row->rss = f[21];
    return true;
}

static void read_domain(const char *pid_name, char *out, size_t cap) {
    char path[kPathMax];
    char ctx[256];
    snprintf(path, sizeof(path), "/proc/%s", pid_name);
    ssize_t n = lgetxattr(path, "security.selinux", ctx, sizeof(ctx) - 1);
    if (n <= 0) {
        snprintf(path, sizeof(path), "/proc/%s/attr/current", pid_name);
        n = read_file(path, ctx, sizeof(ctx));
    }
    snprintf(out, cap, "-");
    if (n <= 0) return;
    ctx[n < (ssize_t) sizeof(ctx) ? n : (ssize_t) sizeof(ctx) - 1] = '\0';

    const char *first = strchr(ctx, ':');
    if (!first) return;
    const char *second = strchr(first + 1, ':');
    if (!second) return;
    const char *begin = second + 1;
    size_t len = 0;
    while (begin[len] != '\0' && begin[len] != ':' && !isspace((unsigned char) begin[len])) len++;
    if (len == 0 || len >= cap) return;
    memcpy(out, begin, len);
    out[len] = '\0';
}

static void read_argv0(const char *pid_name, char *out, size_t cap) {
    char path[kPathMax];
    out[0] = '\0';
    snprintf(path, sizeof(path), "/proc/%s/cmdline", pid_name);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return;
    ssize_t n;
    do {
        n = read(fd, out, cap - 1);
    } while (n < 0 && errno == EINTR);
    close(fd);
    if (n <= 0) {
        out[0] = '\0';
        return;
    }
    out[n] = '\0';
    clean(out);
}

static bool all_digits(const char *s) {
    if (*s == '\0') return false;
    for (; *s; ++s) {
        if (*s < '0' || *s > '9') return false;
    }
    return true;
}

static int cmd_list() {
    DIR *dir = opendir("/proc");
    if (!dir) {
        fprintf(stderr, "axps: cannot open /proc: %s\n", strerror(errno));
        return 1;
    }

    static char out_buf[1 << 16];
    setvbuf(stdout, out_buf, _IOFBF, sizeof(out_buf));

    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    unsigned long long now = (unsigned long long) ts.tv_sec * 1000000000ULL +
                             (unsigned long long) ts.tv_nsec;
    printf("%s %llu\n", kMagic, now);

    struct dirent *entry;
    while ((entry = readdir(dir)) != nullptr) {
        const char *name = entry->d_name;
        if (!all_digits(name)) continue;

        char path[kPathMax];
        char buf[1024];
        snprintf(path, sizeof(path), "/proc/%s/stat", name);
        int fd = open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;

        struct stat st;
        int uid = fstat(fd, &st) == 0 ? (int) st.st_uid : -1;

        ssize_t n;
        do {
            n = read(fd, buf, sizeof(buf) - 1);
        } while (n < 0 && errno == EINTR);
        close(fd);
        if (n <= 0) continue;
        buf[n] = '\0';

        StatRow row;
        memset(&row, 0, sizeof(row));
        if (!parse_stat(buf, &row)) continue;

        char domain[64];
        char argv0[256];
        read_domain(name, domain, sizeof(domain));
        if (row.ppid == 2 || row.pid == 2) {
            argv0[0] = '\0';
        } else {
            read_argv0(name, argv0, sizeof(argv0));
        }

        printf("%d\t%d\t%c\t%llu\t%llu\t%d\t%llu\t%d\t%s\t%s\t%s\n",
               row.pid, row.ppid, row.state,
               row.ticks, row.start, row.threads, row.rss,
               uid, domain, row.comm, argv0);
    }
    closedir(dir);
    fflush(stdout);
    return 0;
}

static void cat_section(const char *title, const char *pid, const char *file) {
    char path[kPathMax];
    char buf[8192];
    snprintf(path, sizeof(path), "/proc/%s/%s", pid, file);
    printf("#%s\n", title);
    ssize_t n = read_file(path, buf, sizeof(buf));
    if (n > 0) {
        fwrite(buf, 1, (size_t) n, stdout);
        if (buf[n - 1] != '\n') fputc('\n', stdout);
    }
}

static void cmdline_section(const char *pid) {
    char path[kPathMax];
    char buf[8192];
    snprintf(path, sizeof(path), "/proc/%s/cmdline", pid);
    printf("#CMDLINE\n");
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return;
    ssize_t n;
    do {
        n = read(fd, buf, sizeof(buf) - 1);
    } while (n < 0 && errno == EINTR);
    close(fd);
    if (n <= 0) return;
    for (ssize_t i = 0; i < n; i++) {
        unsigned char c = (unsigned char) buf[i];
        if (c < 0x20 || c == 0x7f) buf[i] = ' ';
    }
    fwrite(buf, 1, (size_t) n, stdout);
    fputc('\n', stdout);
}

static void exe_section(const char *pid) {
    char path[kPathMax];
    char target[1024];
    snprintf(path, sizeof(path), "/proc/%s/exe", pid);
    printf("#EXE\n");
    ssize_t n = readlink(path, target, sizeof(target) - 1);
    if (n <= 0) return;
    target[n] = '\0';
    clean(target);
    printf("%s\n", target);
}

static bool scan_mem(const char *path, Mem *mem) {
    FILE *f = fopen(path, "re");
    if (!f) return false;
    char line[256];
    bool any = false;
    while (fgets(line, sizeof(line), f)) {
        unsigned long long v = 0;
        if (strncmp(line, "Pss:", 4) == 0) {
            if (sscanf(line + 4, "%llu", &v) == 1) {
                mem->pss += v;
                any = true;
            }
        } else if (strncmp(line, "Rss:", 4) == 0) {
            if (sscanf(line + 4, "%llu", &v) == 1) mem->rss += v;
        } else if (strncmp(line, "SwapPss:", 8) == 0) {
            if (sscanf(line + 8, "%llu", &v) == 1) mem->swap_pss += v;
        } else if (strncmp(line, "Swap:", 5) == 0) {
            if (sscanf(line + 5, "%llu", &v) == 1) mem->swap += v;
        }
    }
    fclose(f);
    return any;
}

static void smaps_section(const char *pid) {
    char path[kPathMax];
    Mem mem;
    memset(&mem, 0, sizeof(mem));
    printf("#SMAPS\n");

    snprintf(path, sizeof(path), "/proc/%s/smaps_rollup", pid);
    bool ok = scan_mem(path, &mem);
    if (!ok) {
        memset(&mem, 0, sizeof(mem));
        snprintf(path, sizeof(path), "/proc/%s/smaps", pid);
        ok = scan_mem(path, &mem);
    }
    if (!ok) return;

    printf("Pss: %llu kB\n", mem.pss);
    printf("Rss: %llu kB\n", mem.rss);
    printf("Swap: %llu kB\n", mem.swap);
    printf("SwapPss: %llu kB\n", mem.swap_pss);
}

static int cmd_info(const char *pid) {
    if (!all_digits(pid) || strlen(pid) > 10) {
        fprintf(stderr, "axps: bad pid\n");
        return 2;
    }

    static char out_buf[1 << 14];
    setvbuf(stdout, out_buf, _IOFBF, sizeof(out_buf));
    printf("%s\n", kMagic);

    cat_section("STATUS", pid, "status");
    cmdline_section(pid);
    exe_section(pid);
    cat_section("CGROUP", pid, "cgroup");
    cat_section("CPUSET", pid, "cpuset");
    cat_section("OOMADJ", pid, "oom_adj");
    cat_section("OOMSCORE", pid, "oom_score_adj");
    smaps_section(pid);
    cat_section("STATM", pid, "statm");
    fflush(stdout);
    return 0;
}

int main(int argc, char **argv) {
    if (argc >= 2 && strcmp(argv[1], "list") == 0) return cmd_list();
    if (argc >= 3 && strcmp(argv[1], "info") == 0) return cmd_info(argv[2]);
    fprintf(stderr, "usage: %s list | info <pid>\n", argc > 0 ? argv[0] : "axps");
    return 2;
}
