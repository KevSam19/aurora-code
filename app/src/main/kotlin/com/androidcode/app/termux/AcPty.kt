package com.androidcode.app.termux

/**
 * Tiny native PTY helper (native/acpty.c). Creates a pseudo terminal, runs a
 * process in its own session and exposes the master file descriptor so the
 * terminal UI can read/write and resize it.
 */
object AcPty {
    init {
        System.loadLibrary("acpty")
    }

    /** Returns intArrayOf(pid, masterFd) or null on failure. */
    @JvmStatic
    external fun spawn(argv: Array<String>, env: Array<String>, cwd: String, rows: Int, cols: Int): IntArray?

    @JvmStatic
    external fun resize(fd: Int, rows: Int, cols: Int): Int

    /** Exit status 0..255, or -1 while the process is still running. */
    @JvmStatic
    external fun waitExit(pid: Int, timeoutMs: Int): Int

    @JvmStatic
    external fun kill(pid: Int, signal: Int): Int

    @JvmStatic
    external fun closeFd(fd: Int)
}
