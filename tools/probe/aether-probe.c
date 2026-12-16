// SPDX-License-Identifier: GPL-3.0-or-later
/*
 * aether-probe — Machbarkeits-Sonde für Aether Linux.
 *
 * Misst auf dem Zielgerät (Android 16, ARM64, ohne Root) genau die
 * Fähigkeiten, von denen ein PRoot-basiertes Arch-Linux-ARM abhängt:
 *
 *   - Seitengröße, CPU-Features (HWCAP), Kernel-Version
 *   - execve() aus einem beschreibbaren Verzeichnis (W^X, Android 10+)
 *   - mmap(PROT_EXEC) einer Datei aus einem beschreibbaren Verzeichnis
 *   - execve() über /system/bin/linker64 (Android-spezifischer Weg)
 *   - ptrace() auf einen eigenen Kindprozess inkl. PTRACE_O_TRACESECCOMP
 *   - Hardlinks / Symlinks im App-Datenverzeichnis
 *   - Lesbarkeit von /proc-Dateien, die Linux-Tools erwarten
 *   - Verfügbarkeit von Syscalls, die glibc / systemd / KDE verwenden
 *     (blockiert der App-seccomp-Filter sie mit SIGSYS?)
 *   - Gerätedateien (/dev/shm, /dev/dri, /dev/mali0, /dev/kvm)
 *
 * Die Sonde verändert nichts außerhalb des übergebenen Arbeitsverzeichnisses.
 *
 * Aufruf:  aether-probe <beschreibbares-arbeitsverzeichnis>
 * Ausgabe: eine Zeile pro Test im Format  name=wert [detail]
 *
 * Baut mit glibc (Linux-Host, Tests) und bionic (Android-NDK).
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <sched.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>
#include <sys/mman.h>
#include <sys/ptrace.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/utsname.h>
#include <sys/wait.h>
#include <unistd.h>

#ifndef PTRACE_O_TRACESECCOMP
#define PTRACE_O_TRACESECCOMP 0x80
#endif
#ifndef PTRACE_O_EXITKILL
#define PTRACE_O_EXITKILL 0x100000
#endif

static void out(const char *name, const char *value, const char *detail)
{
    if (detail && *detail)
        printf("%s=%s %s\n", name, value, detail);
    else
        printf("%s=%s\n", name, value);
    fflush(stdout);
}

static void out_errno(const char *name, int ok, int err)
{
    char d[96] = "";
    if (!ok)
        snprintf(d, sizeof d, "errno=%d(%s)", err, strerror(err));
    out(name, ok ? "ok" : "denied", d);
}

/* ------------------------------------------------------------------ */
/* System-Informationen                                               */
/* ------------------------------------------------------------------ */

static void probe_system(void)
{
    struct utsname u;
    char buf[160];

    if (uname(&u) == 0) {
        out("arch", u.machine, "");
        out("kernel", u.release, "");
    }
    snprintf(buf, sizeof buf, "%ld", sysconf(_SC_PAGESIZE));
    out("page_size", buf, "");
    snprintf(buf, sizeof buf, "%ld", sysconf(_SC_NPROCESSORS_ONLN));
    out("cpus_online", buf, "");
    snprintf(buf, sizeof buf, "0x%lx", (unsigned long)getauxval(AT_HWCAP));
    out("hwcap", buf, "");
#ifdef AT_HWCAP2
    snprintf(buf, sizeof buf, "0x%lx", (unsigned long)getauxval(AT_HWCAP2));
    out("hwcap2", buf, "");
#endif
    snprintf(buf, sizeof buf, "%d", (int)getuid());
    out("uid", buf, "");

    /* SELinux-Kontext des eigenen Prozesses (Android: untrusted_app_XX) */
    int fd = open("/proc/self/attr/current", O_RDONLY | O_CLOEXEC);
    if (fd >= 0) {
        ssize_t n = read(fd, buf, sizeof buf - 1);
        close(fd);
        if (n > 0) {
            buf[n] = 0;
            buf[strcspn(buf, "\n")] = 0;
            out("selinux_context", buf, "");
        }
    } else {
        out_errno("selinux_context", 0, errno);
    }
}

/* ------------------------------------------------------------------ */
/* W^X: execve / mmap aus beschreibbarem Verzeichnis                  */
/* ------------------------------------------------------------------ */

static int copy_file(const char *src, const char *dst)
{
    int in = open(src, O_RDONLY | O_CLOEXEC);
    if (in < 0)
        return -1;
    int o = open(dst, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0700);
    if (o < 0) {
        close(in);
        return -1;
    }
    char b[65536];
    ssize_t n;
    while ((n = read(in, b, sizeof b)) > 0) {
        if (write(o, b, (size_t)n) != n) {
            n = -1;
            break;
        }
    }
    close(in);
    close(o);
    return n < 0 ? -1 : 0;
}

/* Führt argv aus und meldet, ob execve() gelang (Kind exit 0 => ok). */
static void try_exec(const char *name, char *const argv[])
{
    int pipefd[2];
    if (pipe2(pipefd, O_CLOEXEC) != 0) {
        out_errno(name, 0, errno);
        return;
    }
    pid_t pid = fork();
    if (pid == 0) {
        close(pipefd[0]);
        int null = open("/dev/null", O_WRONLY);
        if (null >= 0) {
            dup2(null, 1);
            dup2(null, 2);
        }
        execv(argv[0], argv);
        int e = errno;
        (void)!write(pipefd[1], &e, sizeof e);
        _exit(127);
    }
    close(pipefd[1]);
    int e = 0;
    ssize_t n = read(pipefd[0], &e, sizeof e);
    close(pipefd[0]);
    int status = 0;
    waitpid(pid, &status, 0);
    if (n == (ssize_t)sizeof e) {
        out_errno(name, 0, e);
    } else if (WIFEXITED(status) && WEXITSTATUS(status) == 0) {
        out(name, "ok", "");
    } else {
        char d[64];
        snprintf(d, sizeof d, "exec_ok_but_status=0x%x", status);
        out(name, "partial", d);
    }
}

static void probe_wx(const char *self, const char *workdir)
{
    char copy[4096];
    snprintf(copy, sizeof copy, "%s/probe-copy", workdir);
    unlink(copy);
    if (copy_file(self, copy) != 0) {
        out_errno("wx_copy_self", 0, errno);
        return;
    }

    /* 1. Direktes execve() einer Datei im beschreibbaren App-Verzeichnis.
     *    Erwartung Android (targetSdk >= 29): denied (EACCES). */
    char *a1[] = { copy, "--noop", NULL };
    try_exec("wx_execve_writable", a1);

    /* 2. mmap(PROT_EXEC) derselben Datei (so lädt ein ELF-Loader). */
    int fd = open(copy, O_RDONLY | O_CLOEXEC);
    if (fd >= 0) {
        void *p = mmap(NULL, 4096, PROT_READ | PROT_EXEC, MAP_PRIVATE, fd, 0);
        out_errno("wx_mmap_exec_writable", p != MAP_FAILED, errno);
        if (p != MAP_FAILED)
            munmap(p, 4096);
        close(fd);
    }

    /* 3. Anonymer Speicher RW -> RX (JIT-Muster, z. B. für QEMU/Box64). */
    void *m = mmap(NULL, 4096, PROT_READ | PROT_WRITE,
                   MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (m != MAP_FAILED) {
        int r = mprotect(m, 4096, PROT_READ | PROT_EXEC);
        out_errno("wx_anon_mprotect_exec", r == 0, errno);
        munmap(m, 4096);
    }

    /* 4. Android: Umweg über den System-Linker (nur wenn vorhanden). */
    if (access("/system/bin/linker64", X_OK) == 0) {
        char *a2[] = { "/system/bin/linker64", copy, "--noop", NULL };
        try_exec("wx_exec_via_linker64", a2);
    } else {
        out("wx_exec_via_linker64", "n/a", "no /system/bin/linker64");
    }
    unlink(copy);
}

/* ------------------------------------------------------------------ */
/* ptrace: Grundlage von PRoot                                        */
/* ------------------------------------------------------------------ */

static void probe_ptrace(void)
{
    pid_t pid = fork();
    if (pid < 0) {
        out_errno("ptrace_traceme", 0, errno);
        return;
    }
    if (pid == 0) {
        if (ptrace(PTRACE_TRACEME, 0, NULL, NULL) != 0)
            _exit(10);
        raise(SIGSTOP);
        /* Ein paar Syscalls, die der Tracer sehen soll. */
        (void)getpid();
        (void)getppid();
        _exit(0);
    }

    int status;
    if (waitpid(pid, &status, 0) < 0 || !WIFSTOPPED(status)) {
        out("ptrace_traceme", "denied",
            WIFEXITED(status) && WEXITSTATUS(status) == 10 ? "traceme_failed" : "no_stop");
        return;
    }
    out("ptrace_traceme", "ok", "");

    long opts = PTRACE_O_TRACESYSGOOD | PTRACE_O_TRACEEXEC |
                PTRACE_O_TRACEFORK | PTRACE_O_TRACEVFORK | PTRACE_O_TRACECLONE |
                PTRACE_O_EXITKILL;
    out_errno("ptrace_setoptions", ptrace(PTRACE_SETOPTIONS, pid, NULL, (void *)opts) == 0, errno);
    out_errno("ptrace_setoptions_seccomp",
              ptrace(PTRACE_SETOPTIONS, pid, NULL, (void *)(opts | PTRACE_O_TRACESECCOMP)) == 0,
              errno);

    int stops = 0;
    for (int i = 0; i < 64; i++) {
        if (ptrace(PTRACE_SYSCALL, pid, NULL, NULL) != 0)
            break;
        if (waitpid(pid, &status, 0) < 0)
            break;
        if (WIFEXITED(status) || WIFSIGNALED(status))
            break;
        if (WIFSTOPPED(status) && WSTOPSIG(status) == (SIGTRAP | 0x80))
            stops++;
    }
    char d[48];
    snprintf(d, sizeof d, "syscall_stops=%d", stops);
    out("ptrace_syscall_trace", stops > 0 ? "ok" : "denied", d);
    kill(pid, SIGKILL);
    waitpid(pid, &status, 0);
}

/* ------------------------------------------------------------------ */
/* Dateisystem                                                        */
/* ------------------------------------------------------------------ */

static void probe_fs(const char *workdir)
{
    char a[4096], b[4096], c[4096];
    snprintf(a, sizeof a, "%s/probe-a", workdir);
    snprintf(b, sizeof b, "%s/probe-hardlink", workdir);
    snprintf(c, sizeof c, "%s/probe-symlink", workdir);
    unlink(a);
    unlink(b);
    unlink(c);
    int fd = open(a, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) {
        out_errno("fs_create", 0, errno);
        return;
    }
    close(fd);
    out_errno("fs_hardlink", link(a, b) == 0, errno);
    out_errno("fs_symlink", symlink(a, c) == 0, errno);
    out_errno("fs_chmod_setuid_bit", chmod(a, 04755) == 0, errno);
    int fifo_ok = mkfifo(b, 0600) == 0 || errno == EEXIST;
    out_errno("fs_mkfifo", fifo_ok, errno);
    unlink(a);
    unlink(b);
    unlink(c);

    static const char *paths[] = {
        "/proc/stat", "/proc/loadavg", "/proc/uptime", "/proc/vmstat",
        "/proc/net/dev", "/proc/net/route", "/proc/self/exe", "/sys/class/net",
        "/dev/shm", "/dev/dri", "/dev/mali0", "/dev/kvm", "/dev/binderfs",
        "/dev/ashmem", "/dev/fuse",
    };
    for (size_t i = 0; i < sizeof paths / sizeof *paths; i++) {
        char name[64];
        snprintf(name, sizeof name, "path%s", paths[i]);
        for (char *p = name; *p; p++)
            if (*p == '/' || *p == '.')
                *p = '_';
        int r = access(paths[i], R_OK);
        out_errno(name, r == 0, errno);
    }
}

/* ------------------------------------------------------------------ */
/* Syscalls: blockiert der seccomp-Filter der App etwas?              */
/* ------------------------------------------------------------------ */

static volatile sig_atomic_t g_sigsys;

static void on_sigsys(int sig, siginfo_t *si, void *uc)
{
    (void)sig;
    (void)si;
    (void)uc;
    g_sigsys = 1;
}

/* aarch64-Nummern (asm-generic) als Rückfall, falls Header zu alt sind. */
#if defined(__aarch64__)
#define NR_FALLBACK(x, n) (n)
#else
#define NR_FALLBACK(x, n) (-1)
#endif

#ifdef __NR_clone3
#define NR_clone3 __NR_clone3
#else
#define NR_clone3 NR_FALLBACK(clone3, 435)
#endif
#ifdef __NR_close_range
#define NR_close_range __NR_close_range
#else
#define NR_close_range NR_FALLBACK(close_range, 436)
#endif
#ifdef __NR_faccessat2
#define NR_faccessat2 __NR_faccessat2
#else
#define NR_faccessat2 NR_FALLBACK(faccessat2, 439)
#endif
#ifdef __NR_pidfd_open
#define NR_pidfd_open __NR_pidfd_open
#else
#define NR_pidfd_open NR_FALLBACK(pidfd_open, 434)
#endif
#ifdef __NR_io_uring_setup
#define NR_io_uring_setup __NR_io_uring_setup
#else
#define NR_io_uring_setup NR_FALLBACK(io_uring_setup, 425)
#endif
#ifdef __NR_landlock_create_ruleset
#define NR_landlock __NR_landlock_create_ruleset
#else
#define NR_landlock NR_FALLBACK(landlock, 444)
#endif
#ifdef __NR_epoll_pwait2
#define NR_epoll_pwait2 __NR_epoll_pwait2
#else
#define NR_epoll_pwait2 NR_FALLBACK(epoll_pwait2, 441)
#endif
#ifdef __NR_futex_waitv
#define NR_futex_waitv __NR_futex_waitv
#else
#define NR_futex_waitv NR_FALLBACK(futex_waitv, 449)
#endif
#ifdef __NR_rseq
#define NR_rseq __NR_rseq
#else
#define NR_rseq NR_FALLBACK(rseq, 293)
#endif
#ifdef __NR_memfd_create
#define NR_memfd_create __NR_memfd_create
#else
#define NR_memfd_create NR_FALLBACK(memfd_create, 279)
#endif
#ifdef __NR_statx
#define NR_statx __NR_statx
#else
#define NR_statx NR_FALLBACK(statx, 291)
#endif
#ifdef __NR_shmget
#define NR_shmget __NR_shmget
#else
#define NR_shmget NR_FALLBACK(shmget, 194)
#endif
#ifdef __NR_unshare
#define NR_unshare __NR_unshare
#else
#define NR_unshare NR_FALLBACK(unshare, 97)
#endif

/*
 * Jeder Syscall wird mit absichtlich ungültigen oder harmlosen Argumenten
 * aufgerufen: Wir wollen nur wissen, ob der Kernel ihn erreicht
 * (Rückgabe/errno) oder ob seccomp ihn abfängt (SIGSYS) bzw. ENOSYS liefert.
 */
static void probe_one_syscall(const char *name, long nr, long a0, long a1, long a2,
                              long a3, long a4)
{
    char key[64], d[96];
    snprintf(key, sizeof key, "syscall_%s", name);
    if (nr < 0) {
        out(key, "n/a", "unknown_nr_on_this_arch");
        return;
    }
    g_sigsys = 0;
    errno = 0;
    long r = syscall(nr, a0, a1, a2, a3, a4);
    int e = errno;
    if (g_sigsys) {
        out(key, "blocked", "SIGSYS(seccomp)");
    } else if (r < 0 && e == ENOSYS) {
        out(key, "enosys", "");
    } else if (r < 0 && e == EPERM) {
        out(key, "eperm", "");
    } else {
        snprintf(d, sizeof d, "ret=%ld errno=%d", r, r < 0 ? e : 0);
        out(key, "reachable", d);
        if (r >= 0 && (nr == NR_memfd_create || nr == NR_pidfd_open || nr == NR_io_uring_setup))
            close((int)r);
    }
}

static void probe_syscalls(void)
{
    struct sigaction sa;
    memset(&sa, 0, sizeof sa);
    sa.sa_sigaction = on_sigsys;
    sa.sa_flags = SA_SIGINFO;
    sigaction(SIGSYS, &sa, NULL);

    /* clone3 mit size=0 -> Kernel antwortet EINVAL, startet keinen Prozess. */
    probe_one_syscall("clone3", NR_clone3, 0, 0, 0, 0, 0);
    /* close_range auf einen leeren Bereich weit oberhalb aller fds. */
    probe_one_syscall("close_range", NR_close_range, 1000000, 1000001, 0, 0, 0);
    probe_one_syscall("faccessat2", NR_faccessat2, AT_FDCWD, (long)"/", F_OK, 0, 0);
    probe_one_syscall("pidfd_open", NR_pidfd_open, getpid(), 0, 0, 0, 0);
    /* io_uring_setup mit entries=0 -> EINVAL, wenn erreichbar. */
    probe_one_syscall("io_uring_setup", NR_io_uring_setup, 0, 0, 0, 0, 0);
    /* landlock: flags=1 (VERSION-Abfrage), attr=NULL, size=0. */
    probe_one_syscall("landlock_create_ruleset", NR_landlock, 0, 0, 1, 0, 0);
    probe_one_syscall("epoll_pwait2", NR_epoll_pwait2, -1, 0, 0, 0, 0);
    probe_one_syscall("futex_waitv", NR_futex_waitv, 0, 0, 0, 0, 0);
    /* rseq mit NULL/len 0 -> EINVAL, wenn erreichbar. */
    probe_one_syscall("rseq", NR_rseq, 0, 0, 0, 0, 0);
    probe_one_syscall("memfd_create", NR_memfd_create, (long)"aether-probe", 0, 0, 0, 0);
    probe_one_syscall("statx", NR_statx, AT_FDCWD, (long)"/", 0, 0, 0);
    /* SysV-Shared-Memory (X11 MIT-SHM, Qt). IPC_PRIVATE, size 0 -> EINVAL. */
    probe_one_syscall("shmget", NR_shmget, 0, 0, 0, 0, 0);
    /* unshare(0) ist ein No-op, zeigt aber, ob der Syscall erlaubt ist. */
    probe_one_syscall("unshare", NR_unshare, 0, 0, 0, 0, 0);
}

/* Unprivilegierte User-Namespaces: Grundlage einer ptrace-freien
 * Alternative (bubblewrap-artig). Läuft in einem Kind, damit der
 * Sondenprozess selbst unverändert bleibt. */
static void probe_userns(void)
{
#ifndef CLONE_NEWUSER
#define CLONE_NEWUSER 0x10000000
#endif
    pid_t pid = fork();
    if (pid == 0) {
        signal(SIGSYS, SIG_DFL);
        _exit(unshare(CLONE_NEWUSER) == 0 ? 0 : (errno & 0x7f));
    }
    int status = 0;
    waitpid(pid, &status, 0);
    if (WIFEXITED(status) && WEXITSTATUS(status) == 0) {
        out("userns_unprivileged", "ok", "");
    } else if (WIFSIGNALED(status)) {
        char d[32];
        snprintf(d, sizeof d, "signal=%d", WTERMSIG(status));
        out("userns_unprivileged", "blocked", d);
    } else {
        out_errno("userns_unprivileged", 0, WEXITSTATUS(status));
    }
}

int main(int argc, char **argv)
{
    if (argc >= 2 && strcmp(argv[1], "--noop") == 0)
        return 0;
    if (argc < 2) {
        fprintf(stderr, "usage: %s <writable-workdir>\n", argv[0]);
        return 2;
    }
    char self[4096];
    ssize_t n = readlink("/proc/self/exe", self, sizeof self - 1);
    if (n <= 0) {
        /* Android kann /proc/self/exe verweigern; argv[0] als Rückfall. */
        snprintf(self, sizeof self, "%s", argv[0]);
    } else {
        self[n] = 0;
    }

    printf("# aether-probe v0.1\n");
    probe_system();
    probe_wx(self, argv[1]);
    probe_ptrace();
    probe_fs(argv[1]);
    probe_syscalls();
    probe_userns();
    printf("# done\n");
    return 0;
}
