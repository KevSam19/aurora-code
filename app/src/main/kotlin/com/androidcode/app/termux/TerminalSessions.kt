package com.androidcode.app.termux

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong

data class TerminalOpenRequest(val command: String?, val workdir: String?)

/**
 * One running interactive shell attached to a pseudo terminal.
 *
 * Output is read on a background thread, fed through a bounded channel and
 * applied to [emulator] on the main thread; input is written back to the PTY.
 */
class TerminalSession(
    val id: Long,
    val title: String,
    val emulator: TerminalEmulator,
    val pid: Int,
    private val masterFd: Int,
    private val pfd: ParcelFileDescriptor,
) {
    private val input = FileInputStream(pfd.fileDescriptor)
    private val output = FileOutputStream(pfd.fileDescriptor)
    private val chunks = Channel<ByteArray>(256)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writeLock = Any()

    var alive by mutableStateOf(true)
        private set
    var exitCode by mutableStateOf<Int?>(null)
        private set
    var closing = false
        private set

    private val reader = Thread({
        val buf = ByteArray(8192)
        try {
            while (!closing) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) {
                    val copy = buf.copyOf(n)
                    if (!chunks.trySend(copy).isSuccess) {
                        runBlocking { chunks.send(copy) }
                    }
                }
            }
        } catch (_: Exception) {
            // The PTY was closed or the process exited.
        } finally {
            chunks.close()
        }
    }, "pty-read-$id").apply { isDaemon = true }

    init {
        emulator.onResponse = { reply -> write(reply) }
        reader.start()
        scope.launch {
            for (chunk in chunks) {
                if (!closing) emulator.append(chunk)
            }
        }
        scope.launch {
            val code = withContext(Dispatchers.IO) { AcPty.waitExit(pid, -1) }
            if (!closing) onExited(code)
        }
    }

    private fun onExited(code: Int) {
        if (exitCode != null) return
        exitCode = code
        alive = false
        emulator.append("\r\n\u001b[2m[process exited with code $code]\u001b[0m\r\n".toByteArray())
    }

    fun write(text: String) {
        if (text.isEmpty()) return
        writeBytes(text.toByteArray(Charsets.UTF_8))
    }

    fun writeBytes(bytes: ByteArray) {
        if (closing || bytes.isEmpty()) return
        synchronized(writeLock) {
            try {
                output.write(bytes)
                output.flush()
            } catch (_: Exception) {
                // Session may have just exited.
            }
        }
    }

    fun resize(rows: Int, cols: Int) {
        if (closing) return
        if (emulator.rows != rows || emulator.cols != cols) {
            emulator.resize(rows, cols)
        }
        AcPty.resize(masterFd, rows, cols)
    }

    fun close() {
        if (closing) return
        closing = true
        alive = false
        // The child calls setsid(), so its pid is also its process group id.
        runCatching { AcPty.kill(pid, 1) } // SIGHUP
        runCatching { AcPty.kill(pid, 15) } // SIGTERM for anything that ignored HUP
        runCatching { pfd.close() }
        chunks.close()
        scope.cancel()
    }
}

/**
 * Application-wide terminal session registry. Keeps sessions alive while the
 * app is in the background (with [TermuxService]) and coordinates opening a
 * terminal from the agent's termux_open tool.
 */
object TerminalSessions {
    private val ids = AtomicLong(1)
    private val _sessions = mutableStateListOf<TerminalSession>()
    val sessions: List<TerminalSession> get() = _sessions

    var activeId by mutableStateOf<Long?>(null)
    var pending by mutableStateOf<TerminalOpenRequest?>(null)

    /** Buffered requests from termux_open, consumed by MainActivity. */
    val openRequests = Channel<TerminalOpenRequest>(Channel.UNLIMITED)

    fun requestOpen(command: String?, workdir: String?) {
        openRequests.trySend(TerminalOpenRequest(command, workdir))
    }

    fun newSession(
        context: Context,
        runtime: EmbeddedTermux,
        command: String? = null,
        workdir: String? = null,
        rows: Int = 24,
        cols: Int = 80,
    ): TerminalSession? {
        if (!runtime.installed) return null
        val spawned = runtime.spawnInteractive(command, workdir, rows, cols) ?: return null
        val pfd = runCatching { ParcelFileDescriptor.adoptFd(spawned.second) }.getOrNull()
        if (pfd == null) {
            runCatching { AcPty.kill(spawned.first, 9) }
            runCatching { AcPty.closeFd(spawned.second) }
            return null
        }
        val emulator = TerminalEmulator(rows, cols)
        val name = command?.trim()?.lineSequence()?.firstOrNull()
            ?.takeIf { it.isNotBlank() }?.take(36)
            ?: "Terminal ${_sessions.size + 1}"
        val session = TerminalSession(ids.getAndIncrement(), name, emulator, spawned.first, spawned.second, pfd)
        _sessions.add(session)
        activeId = session.id
        TermuxService.update(context, _sessions.size)
        return session
    }

    fun select(id: Long) {
        if (_sessions.any { it.id == id }) activeId = id
    }

    fun close(session: TerminalSession, context: Context? = null) {
        _sessions.remove(session)
        if (activeId == session.id) activeId = _sessions.lastOrNull()?.id
        session.close()
        if (context != null) TermuxService.update(context, _sessions.size)
    }

    fun closeActive(context: Context? = null) {
        val active = _sessions.firstOrNull { it.id == activeId } ?: _sessions.lastOrNull() ?: return
        close(active, context)
    }

    fun closeAll(context: Context? = null) {
        val all = _sessions.toList()
        _sessions.clear()
        activeId = null
        for (s in all) s.close()
        if (context != null) TermuxService.stop(context)
    }
}
