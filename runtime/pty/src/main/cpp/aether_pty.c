/*
 * Aether Linux – Pseudo-Terminal-Unterstützung (JNI).
 *
 * createSubprocess() öffnet ein PTY-Paar (posix_openpt), forkt und startet im
 * Kind das angegebene Programm (hier: libproot.so aus nativeLibraryDir) als
 * Sitzungsleiter mit dem PTY als kontrollierendem Terminal. Der Elternprozess
 * (die App) erhält den Master-Deskriptor.
 *
 * Zwischen fork() und execve() werden nur async-signal-sichere Aufrufe
 * verwendet; alle Argumente werden vorher im Elternprozess vorbereitet.
 */
#include <jni.h>

#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static void throw_io(JNIEnv *env, const char *what, int err) {
    char msg[256];
    snprintf(msg, sizeof msg, "%s: %s", what, strerror(err));
    jclass cls = (*env)->FindClass(env, "java/io/IOException");
    if (cls) (*env)->ThrowNew(env, cls, msg);
}

/* Wandelt ein Java-String-Array in ein NULL-terminiertes char*-Array (malloc). */
static char **to_cstrings(JNIEnv *env, jobjectArray array) {
    jsize n = array ? (*env)->GetArrayLength(env, array) : 0;
    char **out = calloc((size_t)n + 1, sizeof(char *));
    if (!out) return NULL;
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, array, i);
        const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
        out[i] = strdup(utf ? utf : "");
        if (utf) (*env)->ReleaseStringUTFChars(env, s, utf);
        (*env)->DeleteLocalRef(env, s);
    }
    return out;
}

static void free_cstrings(char **strings) {
    if (!strings) return;
    for (char **p = strings; *p; p++) free(*p);
    free(strings);
}

/* close_range ab Linux 5.9; Fallback: alle Deskriptoren > 2 einzeln schließen. */
static void close_other_fds(void) {
#ifdef __NR_close_range
    if (syscall(__NR_close_range, 3u, ~0u, 0u) == 0) return;
#endif
    long max = sysconf(_SC_OPEN_MAX);
    if (max < 0 || max > 65536) max = 65536;
    for (long fd = 3; fd < max; fd++) close((int)fd);
}

JNIEXPORT jintArray JNICALL
Java_org_aetherlinux_runtime_pty_PtyNative_createSubprocess(
        JNIEnv *env, jclass clazz, jstring jpath, jobjectArray jargv, jobjectArray jenvp,
        jstring jcwd, jint rows, jint cols) {
    (void)clazz;
    int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master < 0) { throw_io(env, "posix_openpt", errno); return NULL; }
    if (grantpt(master) != 0 || unlockpt(master) != 0) {
        int err = errno; close(master); throw_io(env, "grantpt/unlockpt", err); return NULL;
    }
    char slave_name[64];
    if (ptsname_r(master, slave_name, sizeof slave_name) != 0) {
        int err = errno; close(master); throw_io(env, "ptsname_r", err); return NULL;
    }

    /* UTF-8, kein Flusskontroll-Stopp durch Ctrl-S */
    struct termios tios;
    if (tcgetattr(master, &tios) == 0) {
        tios.c_iflag |= IUTF8;
        tios.c_iflag &= ~(IXON | IXOFF);
        tcsetattr(master, TCSANOW, &tios);
    }
    struct winsize ws = { .ws_row = (unsigned short)rows, .ws_col = (unsigned short)cols };
    ioctl(master, TIOCSWINSZ, &ws);

    const char *path_utf = (*env)->GetStringUTFChars(env, jpath, NULL);
    char *path = strdup(path_utf);
    (*env)->ReleaseStringUTFChars(env, jpath, path_utf);
    char *cwd = NULL;
    if (jcwd) {
        const char *cwd_utf = (*env)->GetStringUTFChars(env, jcwd, NULL);
        cwd = strdup(cwd_utf);
        (*env)->ReleaseStringUTFChars(env, jcwd, cwd_utf);
    }
    char **argv = to_cstrings(env, jargv);
    char **envp = to_cstrings(env, jenvp);
    if (!path || !argv || !envp) {
        free(path); free(cwd); free_cstrings(argv); free_cstrings(envp); close(master);
        throw_io(env, "out of memory", ENOMEM);
        return NULL;
    }

    pid_t pid = fork();
    if (pid < 0) {
        int err = errno;
        free(path); free(cwd); free_cstrings(argv); free_cstrings(envp); close(master);
        throw_io(env, "fork", err);
        return NULL;
    }
    if (pid == 0) {
        /* Kind: nur async-signal-sichere Aufrufe bis execve(). */
        sigset_t none;
        sigemptyset(&none);
        sigprocmask(SIG_SETMASK, &none, NULL);
        for (int sig = 1; sig < 32; sig++) signal(sig, SIG_DFL);
        setsid();
        int slave = open(slave_name, O_RDWR);
        if (slave < 0) _exit(126);
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, 0); dup2(slave, 1); dup2(slave, 2);
        close_other_fds();
        if (cwd && chdir(cwd) != 0) _exit(126);
        execve(path, argv, envp);
        _exit(127);
    }

    free(path); free(cwd); free_cstrings(argv); free_cstrings(envp);
    jintArray result = (*env)->NewIntArray(env, 2);
    if (!result) { close(master); return NULL; }
    jint values[2] = { (jint)pid, (jint)master };
    (*env)->SetIntArrayRegion(env, result, 0, 2, values);
    return result;
}

JNIEXPORT void JNICALL
Java_org_aetherlinux_runtime_pty_PtyNative_setWindowSize(JNIEnv *env, jclass clazz, jint fd, jint rows, jint cols) {
    (void)env; (void)clazz;
    struct winsize ws = { .ws_row = (unsigned short)rows, .ws_col = (unsigned short)cols };
    ioctl(fd, TIOCSWINSZ, &ws);
}

/* Wartet blockierend auf das Ende; liefert Exitcode bzw. 128+Signal. */
JNIEXPORT jint JNICALL
Java_org_aetherlinux_runtime_pty_PtyNative_waitFor(JNIEnv *env, jclass clazz, jint pid) {
    (void)env; (void)clazz;
    int status = 0;
    while (waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) return -1;
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}

/* Signal an die Prozessgruppe der Sitzung (negativer pid) oder einen Prozess. */
JNIEXPORT jint JNICALL
Java_org_aetherlinux_runtime_pty_PtyNative_sendSignal(JNIEnv *env, jclass clazz, jint pid, jint signal, jboolean group) {
    (void)env; (void)clazz;
    return kill(group ? -pid : pid, signal) == 0 ? 0 : errno;
}

JNIEXPORT void JNICALL
Java_org_aetherlinux_runtime_pty_PtyNative_close(JNIEnv *env, jclass clazz, jint fd) {
    (void)env; (void)clazz;
    close(fd);
}
