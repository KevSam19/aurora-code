/*
 * acpty.c - minimal PTY + JNI helper for Aurora Code's integrated Termux.
 *
 * Copyright (c) 2026 Aurora Code contributors. MIT licensed.
 *
 * Provides forkpty-like process creation with an explicit argv/env vector,
 * window size ioctls and process reaping for the Kotlin terminal sessions.
 * Built against Android bionic (clang targeting aarch64-linux-android24+).
 */
#define _GNU_SOURCE
#include <jni.h>

#include <errno.h>
#include <fcntl.h>
#include <pty.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static char **to_c_strings(JNIEnv *env, jobjectArray array) {
    if (array == NULL) return NULL;
    jsize n = (*env)->GetArrayLength(env, array);
    char **out = (char **)calloc((size_t)n + 1, sizeof(char *));
    if (!out) return NULL;
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, array, i);
        if (!s) { out[i] = strdup(""); continue; }
        const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
        out[i] = utf ? strdup(utf) : strdup("");
        if (utf) (*env)->ReleaseStringUTFChars(env, s, utf);
        (*env)->DeleteLocalRef(env, s);
    }
    out[n] = NULL;
    return out;
}

static void free_strings(char **v) {
    if (!v) return;
    for (char **p = v; *p; p++) free(*p);
    free(v);
}

JNIEXPORT jintArray JNICALL
Java_com_androidcode_app_termux_AcPty_spawn(
        JNIEnv *env, jclass cls, jobjectArray argv, jobjectArray envp,
        jstring cwd, jint rows, jint cols) {
    (void)cls;

    int master = -1, slave = -1;
    char **c_argv = to_c_strings(env, argv);
    char **c_envp = to_c_strings(env, envp);
    const char *c_cwd = NULL;
    if (cwd) c_cwd = (*env)->GetStringUTFChars(env, cwd, NULL);

    if (!c_argv || !c_argv[0] || !c_envp) {
        if (c_cwd) (*env)->ReleaseStringUTFChars(env, cwd, c_cwd);
        free_strings(c_argv);
        free_strings(c_envp);
        return NULL;
    }

    if (rows < 2) rows = 24;
    if (cols < 2) cols = 80;
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)rows;
    ws.ws_col = (unsigned short)cols;

    if (openpty(&master, &slave, NULL, NULL, &ws) != 0) {
        if (c_cwd) (*env)->ReleaseStringUTFChars(env, cwd, c_cwd);
        free_strings(c_argv);
        free_strings(c_envp);
        return NULL;
    }
    ioctl(slave, TIOCSWINSZ, &ws);
    fcntl(master, F_SETFD, FD_CLOEXEC);

    pid_t pid = fork();
    if (pid < 0) {
        close(master);
        close(slave);
        if (c_cwd) (*env)->ReleaseStringUTFChars(env, cwd, c_cwd);
        free_strings(c_argv);
        free_strings(c_envp);
        return NULL;
    }

    if (pid == 0) {
        /* Child: async-signal-safe operations only. */
        close(master);
        setsid();
        ioctl(slave, TIOCSCTTY, 0);
        dup2(slave, STDIN_FILENO);
        dup2(slave, STDOUT_FILENO);
        dup2(slave, STDERR_FILENO);
        if (slave > 2) close(slave);
        if (c_cwd && c_cwd[0]) {
            if (chdir(c_cwd) != 0) {
                /* keep going in the inherited directory */
            }
        }
        execve(c_argv[0], c_argv, c_envp);
        _exit(127);
    }

    /* Parent */
    close(slave);
    if (c_cwd) (*env)->ReleaseStringUTFChars(env, cwd, c_cwd);
    free_strings(c_argv);
    free_strings(c_envp);

    jint pair[2];
    pair[0] = (jint)pid;
    pair[1] = (jint)master;
    jintArray result = (*env)->NewIntArray(env, 2);
    if (result) (*env)->SetIntArrayRegion(env, result, 0, 2, pair);
    return result;
}

JNIEXPORT jint JNICALL
Java_com_androidcode_app_termux_AcPty_resize(JNIEnv *env, jclass cls, jint fd, jint rows, jint cols) {
    (void)env; (void)cls;
    if (fd < 0) return -1;
    if (rows < 2) rows = 2;
    if (cols < 2) cols = 2;
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short)rows;
    ws.ws_col = (unsigned short)cols;
    return ioctl(fd, TIOCSWINSZ, &ws) == 0 ? 0 : -1;
}

/*
 * waitExit: returns the exit status (0..255, 128+signal if signalled) when the
 * child has exited, or -1 if it is still running (or waitpid was interrupted).
 * timeoutMs < 0 waits forever; 0 polls once.
 */
JNIEXPORT jint JNICALL
Java_com_androidcode_app_termux_AcPty_waitExit(JNIEnv *env, jclass cls, jint pid, jint timeoutMs) {
    (void)env; (void)cls;
    if (pid <= 0) return -1;
    long elapsed = 0;
    for (;;) {
        int status = 0;
        pid_t r = waitpid((pid_t)pid, &status, WNOHANG);
        if (r == (pid_t)pid) {
            if (WIFEXITED(status)) return WEXITSTATUS(status);
            if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
            return 0;
        }
        if (r < 0) return -1;
        if (timeoutMs == 0) return -1;
        if (timeoutMs > 0 && elapsed >= timeoutMs) return -1;
        usleep(20000);
        elapsed += 20;
    }
}

JNIEXPORT jint JNICALL
Java_com_androidcode_app_termux_AcPty_kill(JNIEnv *env, jclass cls, jint pid, jint sig) {
    (void)env; (void)cls;
    if (pid <= 0) return -1;
    /* The child calls setsid(), so its pid is also its process group id. */
    if (kill(-(pid_t)pid, (int)sig) == 0) return 0;
    return kill((pid_t)pid, (int)sig) == 0 ? 0 : -1;
}

JNIEXPORT void JNICALL
Java_com_androidcode_app_termux_AcPty_closeFd(JNIEnv *env, jclass cls, jint fd) {
    (void)env; (void)cls;
    if (fd >= 0) close((int)fd);
}
