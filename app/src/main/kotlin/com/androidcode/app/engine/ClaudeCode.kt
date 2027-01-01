package com.androidcode.app.engine

import android.content.Context
import android.net.ConnectivityManager
import com.androidcode.app.data.readLimitedText
import com.androidcode.app.data.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream

class ClaudeCode(private val context: Context, private val engine: Engine) {
    private val dir get() = File(context.filesDir, "claude")
    val bin get() = File(dir, "claude")
    private val versionFile get() = File(dir, "version")
    val resolv get() = engine.resolv
    private val libs get() = context.applicationInfo.nativeLibraryDir

    val installed get() = bin.exists() && versionFile.exists()
    val version get() = versionFile.takeIf { it.exists() }?.readText()?.trim()

    fun env(): Map<String, String> = mapOf(
        "OPENCODE_CLAUDE_PATH" to "$libs/libclaude.so",
                "AC_CLAUDE_BIN" to bin.absolutePath,
        
        "BROWSER" to "/system/bin/true",
        "DISABLE_AUTOUPDATER" to "1",
    )

    fun writeResolv() {
        engine.home.mkdirs()
        resolv.writeText(dns())
    }

    fun dns(): String {
        val servers = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
                .sortedBy { if (it is Inet4Address) 0 else 1 }
                .mapNotNull { it.hostAddress?.substringBefore('%') }
        }.getOrDefault(emptyList())
        return (servers + listOf("1.1.1.1", "8.8.8.8")).distinct().take(3).joinToString("") { "nameserver $it\n" }
    }

    suspend fun latest(): Triple<String, String, String> = withContext(Dispatchers.IO) {
        val o = JSONObject(fetch("$REGISTRY/latest").use { it.readLimitedText(2_000_000) })
        val dist = o.optJSONObject("dist") ?: error("npm: no dist")
        Triple(
            o.getString("version"),
            dist.optString("tarball").ifEmpty { error("npm: no tarball") },
            dist.optString("integrity"),
        )
    }

    suspend fun install(progress: (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        val (version, tarball, integrity) = latest()
        val parsed = URL(tarball)
        if (parsed.protocol != "https" || parsed.host != "registry.npmjs.org") error("npm: unexpected download host")
        if (!integrity.startsWith("sha512-")) error("npm: missing integrity")
        dir.mkdirs()
        val archive = File(dir, "claude.tgz.part")
        val digest = MessageDigest.getInstance("SHA-512")
        val c = parsed.openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("User-Agent", "Aurora Code")
        try {
            if (c.responseCode != 200) error("npm: HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            var done = 0L
            val cap = 200L * 1024 * 1024
            c.inputStream.use { input ->
                archive.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > cap) error("npm: download too large")
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        progress(done, total)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        val got = "sha512-" + Base64.getEncoder().encodeToString(digest.digest())
        if (got != integrity) {
            archive.delete()
            error("The engine download is damaged (sha512 mismatch)")
        }
        val part = File(dir, "claude.part")
        val ok = GZIPInputStream(archive.inputStream().buffered(1 shl 16)).use { Tar.extract(it, "package/claude", part) }
        archive.delete()
        if (!ok) error("npm: no claude in the package")
        part.setExecutable(true)
        if (!part.renameTo(bin)) error("can't place $bin")
        versionFile.writeText(version)
    }

    fun remove() {
        dir.deleteRecursively()
    }

    fun login(): Process {
        writeResolv()
        val pb = ProcessBuilder("$libs/libclaude.so", "auth", "login", "--claudeai")
            .directory(engine.workspace)
            .redirectErrorStream(true)
        pb.environment().putAll(engine.baseEnv() + env())
        return pb.start()
    }

    suspend fun run(vararg args: String): String = withContext(Dispatchers.IO) {
        writeResolv()
        val pb = ProcessBuilder(listOf("$libs/libclaude.so") + args).directory(engine.workspace).redirectErrorStream(true)
        pb.environment().putAll(engine.baseEnv() + env())
        val p = pb.start()
        p.outputStream.close()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        out.trim()
    }

    suspend fun usage(): JSONObject? = withContext(Dispatchers.IO) {
        if (!installed) return@withContext null
        writeResolv()
        val pb = ProcessBuilder("$libs/libclaude.so", "--output-format", "stream-json", "--verbose", "--input-format", "stream-json")
            .directory(engine.workspace)
            .redirectError(File(engine.home, "claude-usage.log"))
        pb.environment().putAll(engine.baseEnv() + env())
        val p = pb.start()
        try {
            p.outputStream.bufferedWriter().apply {
                write("""{"type":"control_request","request_id":"init","request":{"subtype":"initialize"}}""" + "\n")
                write("""{"type":"control_request","request_id":"usage","request":{"subtype":"get_usage","skip_behaviors":true}}""" + "\n")
                flush()
            }
            val deadline = System.currentTimeMillis() + 40_000
            val reader = p.inputStream.bufferedReader()
            while (System.currentTimeMillis() < deadline) {
                val line = reader.readLine() ?: break
                if (!line.contains("\"usage\"")) continue
                val o = runCatching { JSONObject(line) }.getOrNull() ?: continue
                val r = o.optJSONObject("response") ?: continue
                if (r.str("request_id") != "usage") continue
                if (r.str("subtype") != "success") error(r.str("error") ?: "get_usage failed")
                return@withContext r.optJSONObject("response")
            }
            null
        } finally {
            p.destroy()
        }
    }

    private fun fetch(url: String): InputStream {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000
        c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "Aurora Code")
        if (c.responseCode != 200) error("npm: HTTP ${c.responseCode}")
        return c.inputStream
    }

    companion object {
        const val ID = "claude-agent"
        const val METHOD = "claude-login"
        private const val REGISTRY = "https://registry.npmjs.org/@anthropic-ai/claude-code-linux-arm64-musl"
    }
}
