package com.androidcode.app.data

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Reads the stream to the end but keeps at most [max] bytes, avoiding unbounded memory use. */
fun InputStream.readLimited(max: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(max, 64 * 1024))
    val buf = ByteArray(16 * 1024)
    var kept = 0
    var total = 0L
    while (true) {
        val n = read(buf)
        if (n < 0) break
        total += n
        if (kept < max) {
            val take = minOf(n, max - kept)
            if (take > 0) {
                out.write(buf, 0, take)
                kept += take
            }
        }
    }
    if (total > max) {
        val marker = "\n… (truncated, $total bytes total)".toByteArray(Charsets.UTF_8)
        val base = out.toByteArray()
        val room = (max - marker.size).coerceAtLeast(0)
        val joined = ByteArrayOutputStream(minOf(max, base.size + marker.size))
        joined.write(base, 0, minOf(base.size, room))
        joined.write(marker)
        return joined.toByteArray()
    }
    return out.toByteArray()
}

fun InputStream.readLimitedText(max: Int): String = String(readLimited(max), Charsets.UTF_8)
