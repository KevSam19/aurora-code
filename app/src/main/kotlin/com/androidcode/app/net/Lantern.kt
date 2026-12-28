package com.androidcode.app.net

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

class Lantern(private val context: Context) {
    private val packages = listOf("org.getlantern.lantern")
    val httpPort = 8787

    fun installed(): Boolean = packages.any { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    }

    fun installedPackage(): String? = packages.firstOrNull { pkg ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
    }

    fun launch() {
        val pkg = installedPackage() ?: return
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    suspend fun waitForProxy(timeoutMs: Long = 30_000): Boolean = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (proxyReachable()) return@withContext true
            delay(2000)
        }
        false
    }

    fun proxyReachable(): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", httpPort), 1500) }
        true
    }.getOrDefault(false)
}
