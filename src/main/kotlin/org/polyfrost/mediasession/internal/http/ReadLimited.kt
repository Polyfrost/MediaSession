package org.polyfrost.mediasession.internal.http

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

private const val MAX_NANOS = 15_000_000_000L
private const val MAX_BYTES = 8 * 1024 * 1024
private const val CHUNK = 64 * 1024

internal fun InputStream.readLimited(maxBytes: Int = MAX_BYTES, wanted: () -> Boolean = { true }): ByteArray {
    val started = System.nanoTime()
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(CHUNK)
    while (true) {
        val count = read(chunk)
        if (count < 0) return out.toByteArray()
        if (out.size() + count > maxBytes) throw OversizedException()
        out.write(chunk, 0, count)
        if (!wanted() || System.nanoTime() - started > MAX_NANOS) throw IOException("read stopped")
    }
}
