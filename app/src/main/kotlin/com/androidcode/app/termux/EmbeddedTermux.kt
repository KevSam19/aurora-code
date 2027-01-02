package com.androidcode.app.termux

import android.content.Context
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.androidcode.app.data.readLimitedText
import com.androidcode.app.shell.ShellResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.math.min

/**
 * Integrated Termux runtime living inside Aurora Code's private files directory.
 *
 * The Android app still targets SDK 36, so files in app_data_file cannot be
 * executed directly (W^X SELinux policy). We therefore run the unmodified
 * Termux bootstrap under Termux's proot, launched through bionic's linker64
 * (which may map executables from app data). Proot emulates the historical
 * Termux prefix /data/data/com.termux/files/usr via bind mappings to our own
 * files directory. Its small static loader is shipped as a native library
 * (libprootloader.so) in nativeLibraryDir, the only app-writable place where
 * Android permits execve().
 */
class EmbeddedTermux(private val ctx: Context) {
    val rootDir = File(ctx.filesDir, "termux")
    val prefix = File(rootDir, "usr")
    val homeDir = File(rootDir, "home")
    val tmpDir = File(rootDir, "tmp")
    private val cacheDir = File(rootDir, "cache")
    private val hostBin = File(rootDir, "host/bin")
    private val hostLib = File(rootDir, "host/lib")
    private val hostTmp = File(rootDir, "host/tmp")
    private val prootBin = File(hostBin, "proot")
    private val loader = File(ctx.applicationInfo.nativeLibraryDir, "libprootloader.so")
    private val marker = File(rootDir, ".installed")
    private val installMutex = Mutex()

    var installed by mutableStateOf(marker.exists() && File(prefix, "bin/bash").exists())
        private set
    var installing by mutableStateOf(false)
        private set
    var progress by mutableStateOf(0f)
        private set
    var status by mutableStateOf("")
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private val baseHostEnv: Map<String, String>
        get() = linkedMapOf(
            "LD_LIBRARY_PATH" to hostLib.absolutePath,
            "PROOT_LOADER" to loader.absolutePath,
            "PROOT_TMP_DIR" to hostTmp.absolutePath,
            "TMPDIR" to tmpDir.absolutePath,
            "ANDROID_ROOT" to "/system",
            "ANDROID_DATA" to "/data",
        )

    private val guestEnv: Map<String, String>
        get() = linkedMapOf(
            "HOME" to GUEST_HOME,
            "PREFIX" to GUEST_PREFIX,
            "PATH" to "$GUEST_PREFIX/bin:/system/bin:/system/xbin",
            "SHELL" to "$GUEST_PREFIX/bin/bash",
            "TERM" to "xterm-256color",
            "COLORTERM" to "truecolor",
            "LANG" to "en_US.UTF-8",
            "TMPDIR" to "$GUEST_PREFIX/tmp",
            "TERMUX_VERSION" to "0.118.3",
            "TERMUX_APP_PID" to android.os.Process.myPid().toString(),
            "EXTERNAL_STORAGE" to "/storage/emulated/0",
            "ANDROID_ROOT" to "/system",
            "ANDROID_DATA" to "/data",
        )

    init {
        // Keep the flag in sync with a previously interrupted install.
        runCatching {
            if (!installed && marker.exists()) installed = true
        }
    }

    private fun refreshInstalled() {
        installed = marker.exists() && File(prefix, "bin/bash").exists()
    }

    /** True when the host-side helper files and the bundled bootstrap asset are present. */
    fun assetsReady(): Boolean = runCatching {
        ctx.assets.open("termux/bootstrap-aarch64.zip").close()
        ctx.assets.open("termux/proot").close()
        true
    }.getOrDefault(false)

    private fun copyAsset(name: String, dest: File) {
        dest.parentFile?.mkdirs()
        ctx.assets.open(name).use { input ->
            FileOutputStream(dest).use { out -> input.copyTo(out, 64 * 1024) }
        }
        Os.chmod(dest.absolutePath, 0b111000000) // 0700
    }

    private fun extractHost() {
        if (!prootBin.exists() || prootBin.length() == 0L) copyAsset("termux/proot", prootBin)
        for (lib in listOf("libtalloc.so.2", "libandroid-shmem.so")) {
            val f = File(hostLib, lib)
            if (!f.exists() || f.length() == 0L) copyAsset("termux/lib/$lib", f)
        }
        hostTmp.mkdirs()
        tmpDir.mkdirs()
        cacheDir.mkdirs()
        File(cacheDir, "apt/archives/partial").mkdirs()
        homeDir.mkdirs()
        File(homeDir, ".termux").mkdirs()
    }

    private fun deleteTree(file: File) {
        if (!file.exists() && !isSymlink(file)) return
        val st = runCatching { Os.lstat(file.absolutePath) }.getOrNull() ?: return
        if (OsConstants.S_ISDIR(st.st_mode)) {
            file.listFiles()?.forEach { deleteTree(it) }
            file.delete()
        } else {
            file.delete()
        }
    }

    private fun isSymlink(file: File): Boolean = runCatching {
        val st = Os.lstat(file.absolutePath)
        OsConstants.S_ISLNK(st.st_mode)
    }.getOrDefault(false)

    private fun setProgress(p: Float, label: String) {
        progress = p.coerceIn(0f, 1f)
        status = label
    }

    /**
     * Installs the bundled Termux bootstrap. Safe to call again; it repairs a
     * half-finished prefix but keeps an already installed runtime untouched.
     */
    suspend fun install() {
        ensureNotInstalledOrBroken()
        installMutex.withLock {
            if (installed) return
            withContext(Dispatchers.IO) {
                error = null
                installing = true
                setProgress(0f, "Preparing…")
                try {
                    if (!loader.exists()) error("Native PTY/proot loader is missing from this APK")
                    rootDir.mkdirs()
                    extractHost()
                    val staging = File(rootDir, "usr.staging")
                    deleteTree(staging)
                    staging.mkdirs()
                    Os.chmod(staging.absolutePath, 0b111000000)

                    val symlinks = ArrayList<Pair<String, String>>()
                    var count = 0
                    var totalEntries = 4000
                    ctx.assets.open("termux/bootstrap-aarch64.zip").use { raw ->
                        ZipInputStream(raw.buffered(128 * 1024)).use { zip ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val entry = zip.nextEntry ?: break
                                count++
                                val name = entry.name
                                if (name == "SYMLINKS.txt") {
                                    val bytes = zip.readBytes()
                                    for (line in bytes.toString(Charsets.UTF_8).lineSequence()) {
                                        if (line.isBlank()) continue
                                        val parts = line.split('←')
                                        if (parts.size == 2) symlinks += parts[0] to parts[1]
                                    }
                                    continue
                                }
                                val target = File(staging, name)
                                val canonical = target.canonicalFile
                                if (!canonical.path.startsWith(staging.canonicalPath)) {
                                    error("Bootstrap archive contains an unsafe path: $name")
                                }
                                if (entry.isDirectory || name.endsWith("/")) {
                                    target.mkdirs()
                                    Os.chmod(target.absolutePath, 0b111000000)
                                } else {
                                    target.parentFile?.mkdirs()
                                    FileOutputStream(target).use { out ->
                                        while (true) {
                                            val n = zip.read(buffer)
                                            if (n < 0) break
                                            out.write(buffer, 0, n)
                                        }
                                    }
                                    // Bootstrap zips carry no Unix modes. The Termux app
                                    // makes files executable as needed; owner-rwx for
                                    // everything is harmless and covers scripts, apt
                                    // methods and helpers in unusual directories.
                                    Os.chmod(target.absolutePath, 0b111000000)
                                }
                                if (count % 40 == 0) {
                                    setProgress(min(0.65f, count.toFloat() / totalEntries * 0.65f), "Extracting Termux bootstrap ($count files)…")
                                }
                            }
                        }
                    }
                    for ((target, linkRel) in symlinks) {
                        val link = File(staging, linkRel)
                        link.parentFile?.mkdirs()
                        if (link.exists() || isSymlink(link)) link.delete()
                        Os.symlink(target, link.absolutePath)
                    }
                    // Ensure all directories are searchable by our own uid.
                    chmodDirs(staging)

                    setProgress(0.72f, "Activating Termux prefix…")
                    deleteTree(prefix)
                    if (!staging.renameTo(prefix)) error("Could not move the Termux prefix into place")
                    homeDir.mkdirs()
                    tmpDir.mkdirs()
                    File(prefix, "tmp").mkdirs()
                    hostTmp.mkdirs()
                    createStorageLinks()

                    setProgress(0.78f, "Running bootstrap second stage…")
                    val second = runInternal(
                        command = null,
                        argvGuest = listOf(
                            "$GUEST_PREFIX/bin/env",
                            "-u", "LD_LIBRARY_PATH", "-u", "PROOT_LOADER", "-u", "PROOT_TMP_DIR",
                            "$GUEST_PREFIX/bin/bash",
                            "$GUEST_PREFIX/etc/termux/termux-bootstrap/second-stage/termux-bootstrap-second-stage.sh",
                        ),
                        workdir = null,
                        timeoutMs = 180_000,
                        extraEnv = mapOf("TERMUX__UID" to android.os.Process.myUid().toString()),
                        autoInstall = false,
                        ignoreInstalledCheck = true,
                    )
                    if (second.exitCode != 0) {
                        error("Termux bootstrap second stage failed:\n" + second.text().takeLast(1200))
                    }
                    File(prefix, "etc/profile.d/01-termux-bootstrap-second-stage-fallback.sh").delete()
                    marker.writeText(BOOTSTRAP_VERSION)
                    setProgress(1f, "Ready")
                    installed = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    this@EmbeddedTermux.error = e.message ?: e.toString()
                    status = "Install failed"
                    throw e
                } finally {
                    installing = false
                }
            }
        }
    }

    private suspend fun ensureNotInstalledOrBroken() {
        refreshInstalled()
    }

    private fun chmodDirs(dir: File) {
        dir.listFiles()?.forEach { f ->
            if (!isSymlink(f) && f.isDirectory) {
                Os.chmod(f.absolutePath, 0b111000000)
                chmodDirs(f)
            }
        }
    }

    private fun createStorageLinks() {
        val storage = File(homeDir, "storage")
        storage.mkdirs()
        Os.chmod(storage.absolutePath, 0b111000000)
        val links = mapOf(
            "shared" to "/storage/emulated/0",
            "downloads" to "/storage/emulated/0/Download",
            "dcim" to "/storage/emulated/0/DCIM",
            "documents" to "/storage/emulated/0/Documents",
            "pictures" to "/storage/emulated/0/Pictures",
            "movies" to "/storage/emulated/0/Movies",
            "music" to "/storage/emulated/0/Music",
        )
        for ((name, target) in links) {
            val link = File(storage, name)
            if (link.exists() || isSymlink(link)) runCatching { link.delete() }
            runCatching { Os.symlink(target, link.absolutePath) }
        }
        // Convenience link to the chat workspace used by Aurora Code.
        val ws = File(ctx.filesDir, "workspace")
        if (ws.exists()) {
            val link = File(homeDir, "workspace")
            if (link.exists() || isSymlink(link)) runCatching { link.delete() }
            runCatching { Os.symlink(ws.absolutePath, link.absolutePath) }
        }
    }

    /** Removes the embedded runtime completely (keeps the host helper copies out too). */
    fun remove() {
        runCatching { deleteTree(rootDir) }
        installed = false
        marker.delete()
        status = ""
        progress = 0f
        error = null
    }

    /** Installs if needed; returns an error message or null. */
    suspend fun ensureInstalled(): String? {
        if (installed && File(prefix, "bin/bash").exists()) return null
        return try {
            install()
            if (installed) null else "The Termux runtime did not finish installing"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: e.toString()
        }
    }

    private fun guestWorkdir(hostPath: String?): String {
        if (hostPath.isNullOrBlank()) return GUEST_HOME
        val p = hostPath
        val hostPrefix = prefix.absolutePath
        val hostHome = homeDir.absolutePath
        if (p == GUEST_PREFIX || p.startsWith("$GUEST_PREFIX/")) return p
        if (p == GUEST_HOME || p.startsWith("$GUEST_HOME/")) return p
        if (p == hostPrefix || p.startsWith("$hostPrefix/")) return GUEST_PREFIX + p.removePrefix(hostPrefix)
        if (p == hostHome || p.startsWith("$hostHome/")) return GUEST_HOME + p.removePrefix(hostHome)
        // Any other host path (for example the chat workspace) is visible
        // inside proot because the guest root is the real Android rootfs.
        val host = File(p)
        if (!host.isDirectory) return GUEST_HOME
        return host.absolutePath
    }

    private fun guestArgsFor(command: String?): List<String> {
        val guest = mutableListOf<String>()
        guest += "$GUEST_PREFIX/bin/env"
        guest += listOf("-u", "LD_LIBRARY_PATH", "-u", "PROOT_LOADER", "-u", "PROOT_TMP_DIR")
        if (command != null) {
            guest += listOf("$GUEST_PREFIX/bin/bash", "-lc", command)
        } else {
            guest += listOf("$GUEST_PREFIX/bin/bash", "--login")
        }
        return guest
    }

    /**
     * Builds the host command + environment that starts proot around a guest
     * command. Used both for one-shot commands and for interactive PTY sessions.
     */
    internal fun buildProot(
        argvGuest: List<String>? = null,
        command: String? = null,
        workdir: String? = null,
        extraEnv: Map<String, String> = emptyMap(),
        interactive: Boolean = false,
        rows: Int = 24,
        cols: Int = 80,
    ): Pair<List<String>, Array<String>> {
        val guest = if (argvGuest != null) argvGuest else guestArgsFor(command)
        // apt/pkg cache lives at /data/data/com.termux/cache in Termux; bind it
        // to our own cache so downloads, pkgcache.bin and dpkg locks work.
        runCatching { File(cacheDir, "apt/archives/partial").mkdirs() }
        val cmd = mutableListOf<String>()
        cmd += "/system/bin/linker64"
        cmd += prootBin.absolutePath
        // Do not pass --link2symlink: Android denies hardlink() in app data,
        // and proot's symlink emulation leaves dangling links for tools like
        // git that hardlink a temporary object then unlink it. Without the
        // flag git falls back to copying and package installs keep working.
        cmd += listOf("--kill-on-exit", "-r", "/")
        cmd += listOf("-b", "${prefix.absolutePath}:$GUEST_PREFIX")
        cmd += listOf("-b", "${homeDir.absolutePath}:$GUEST_HOME")
        cmd += listOf("-b", "${cacheDir.absolutePath}:/data/data/com.termux/cache")
        cmd += listOf("-b", "${tmpDir.absolutePath}:/tmp")
        cmd += listOf("-b", "/dev", "-b", "/proc", "-b", "/sys")
        cmd += listOf("-w", guestWorkdir(workdir))
        cmd += guest

        val env = LinkedHashMap<String, String>()
        env.putAll(baseHostEnv)
        env.putAll(guestEnv)
        env.putAll(extraEnv)
        // Host helpers need these exact values; guest values are filtered in guestArgs.
        env["LD_LIBRARY_PATH"] = hostLib.absolutePath
        env["PROOT_LOADER"] = loader.absolutePath
        env["PROOT_TMP_DIR"] = hostTmp.absolutePath
        if (interactive) {
            env["TERM"] = "xterm-256color"
            env["COLUMNS"] = cols.toString()
            env["LINES"] = rows.toString()
        }
        return cmd to env.entries.map { "${it.key}=${it.value}" }.toTypedArray()
    }

    private suspend fun runInternal(
        command: String?,
        argvGuest: List<String>?,
        workdir: String?,
        timeoutMs: Long,
        extraEnv: Map<String, String>,
        autoInstall: Boolean,
        ignoreInstalledCheck: Boolean = false,
    ): ShellResult = withContext(Dispatchers.IO) {
        if (autoInstall && !installed) {
            val err = ensureInstalled()
            if (err != null) return@withContext ShellResult("", "", -1, err)
        }
        if (!ignoreInstalledCheck && (!installed || !File(prefix, "bin/bash").exists())) {
            return@withContext ShellResult("", "", -1, "The integrated Termux runtime is not installed. Open Settings > Termux, root and ADB to install it.")
        }
        if (!loader.exists()) return@withContext ShellResult("", "", -1, "The proot loader is missing from this build")
        val effectiveCommand = command
        val (cmd, env) = buildProot(argvGuest = argvGuest, command = effectiveCommand, workdir = workdir, extraEnv = extraEnv)
        val pb = ProcessBuilder(cmd)
            .directory(rootDir)
            .redirectErrorStream(false)
        pb.environment().clear()
        pb.environment().putAll(env.associate { it.substringBefore('=') to it.substringAfter('=') })
        val process = try {
            pb.start()
        } catch (e: Exception) {
            return@withContext ShellResult("", "", -1, "Could not start Termux: ${e.message}")
        }
        process.outputStream.close()
        val maxOut = 220_000
        val maxErr = 80_000
        coroutineScope {
            val out = async(Dispatchers.IO) { process.inputStream.readLimitedText(maxOut) }
            val err = async(Dispatchers.IO) { process.errorStream.readLimitedText(maxErr) }
            val finished = try {
                process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                false
            }
            if (!finished) {
                runCatching { process.destroyForcibly() }
                runCatching { process.waitFor(2, TimeUnit.SECONDS) }
                val o = runCatching { withTimeoutOrNull(1500) { out.await() } }.getOrNull().orEmpty()
                val e = runCatching { withTimeoutOrNull(1500) { err.await() } }.getOrNull().orEmpty()
                return@coroutineScope ShellResult(o, e, -1, "Timed out after ${timeoutMs / 1000}s")
            }
            ShellResult(out.await(), err.await(), process.exitValue())
        }
    }

    suspend fun run(
        command: String,
        workdir: String? = null,
        timeoutMs: Long = 120_000,
        extraEnv: Map<String, String> = emptyMap(),
        autoInstall: Boolean = false,
    ): ShellResult {
        if (autoInstall && !installed) {
            val err = ensureInstalled()
            if (err != null) return ShellResult("", "", -1, err)
        }
        // Let coreutils timeout handle guest process trees cleanly.
        val seconds = (timeoutMs / 1000).coerceAtLeast(1)
        val wrapped = if (File(prefix, "bin/timeout").exists()) {
            "exec timeout -k 5 ${seconds}s bash -lc " + shellQuote(command)
        } else command
        return runInternal(wrapped, null, workdir, timeoutMs + 12_000, extraEnv, autoInstall = false)
    }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** Runs a command interactively under a PTY, returning pid and master fd. */
    internal fun spawnInteractive(
        command: String? = null,
        workdir: String? = null,
        rows: Int,
        cols: Int,
        extraEnv: Map<String, String> = emptyMap(),
    ): Pair<Int, Int>? {
        if (!installed || !File(prefix, "bin/bash").exists()) return null
        val guestArgs = if (command.isNullOrBlank()) {
            guestArgsFor(null)
        } else {
            // Run the requested command in a login shell; when it exits fall
            // back to an interactive login shell so the terminal stays usable.
            mutableListOf<String>().apply {
                add("$GUEST_PREFIX/bin/env")
                addAll(listOf("-u", "LD_LIBRARY_PATH", "-u", "PROOT_LOADER", "-u", "PROOT_TMP_DIR"))
                addAll(listOf(
                    "$GUEST_PREFIX/bin/bash", "-lc",
                    "$command\nif [ -t 0 ]; then exec $GUEST_PREFIX/bin/bash --login; fi",
                ))
            }
        }
        val (cmd, env) = buildProot(argvGuest = guestArgs, workdir = workdir, extraEnv = extraEnv, interactive = true, rows = rows, cols = cols)
        val result = AcPty.spawn(cmd.toTypedArray(), env, rootDir.absolutePath, rows, cols) ?: return null
        return result[0] to result[1]
    }

    companion object {
        const val GUEST_PREFIX = "/data/data/com.termux/files/usr"
        const val GUEST_HOME = "/data/data/com.termux/files/home"
        const val BOOTSTRAP_VERSION = "2026.12.27-r1+apt.android-7"
        const val BOOTSTRAP_SHA256 = "92cdf1e22687cf116b5d8faac6748c47afc3ebd29ec3d7e8c7502a107aa46554"
        const val BOOTSTRAP_URL = "https://github.com/termux/termux-packages/releases/download/bootstrap-2026.12.27-r1%2Bapt.android-7/bootstrap-aarch64.zip"
    }
}
