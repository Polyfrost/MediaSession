package org.polyfrost.mediasession.internal.art

import org.polyfrost.mediasession.internal.http.OversizedException
import org.polyfrost.mediasession.internal.http.readLimited
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal const val MAX_ART_BYTES = 4 * 1024 * 1024

internal class ArtLoader(private val onLoaded: (String, ByteArray) -> Unit) {
    private class Load {
        @Volatile
        var wanted = true
        var bytes: ByteArray? = null
        var running = false
        var rejected = false
        var backoff = RETRY_START_NANOS
        var retryAt = System.nanoTime()
    }

    private val loads = HashMap<String, Load>()

    private val executor by lazy {
        val threads = ThreadFactory { task -> Thread(task, "MediaSession Art").apply { isDaemon = true } }
        ThreadPoolExecutor(THREADS, THREADS, IDLE_SECONDS, TimeUnit.SECONDS, LinkedBlockingQueue(), threads)
            .apply { allowCoreThreadTimeOut(true) }
    }

    @Synchronized
    fun get(url: String): ByteArray? {
        val load = loads.getOrPut(url, ::Load)
        if (load.bytes == null && !load.running && !load.rejected && System.nanoTime() - load.retryAt >= 0) {
            load.running = true
            executor.execute { run(url, load) }
        }
        return load.bytes
    }

    @Synchronized
    fun retain(urls: Set<String>) {
        loads.entries.removeIf { (url, load) ->
            val gone = url !in urls
            if (gone) load.wanted = false
            gone
        }
    }

    private fun run(url: String, load: Load) {
        if (!load.wanted) return
        val result = runCatching { fetch(url, load) }
        val bytes = result.getOrNull()
        synchronized(this) {
            load.running = false
            if (!load.wanted) return
            load.bytes = bytes
            if (bytes == null) {
                val failure = result.exceptionOrNull()
                load.rejected = failure !is IOException || failure is OversizedException
                load.retryAt = System.nanoTime() + load.backoff
                load.backoff = (load.backoff * 2).coerceAtMost(RETRY_MAX_NANOS)
            }
        }
        if (bytes != null) onLoaded(url, bytes)
    }

    private fun fetch(url: String, load: Load): ByteArray {
        if (url.startsWith("data:", ignoreCase = true)) return decode(url)
        val uri = URI(url.replace(" ", "%20"))
        require(uri.scheme?.lowercase() in SCHEMES)
        val connection = uri.toURL().openConnection().apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
        }
        var complete = false
        try {
            return connection.getInputStream().use { input ->
                if (connection.contentLengthLong > MAX_ART_BYTES) throw OversizedException()
                input.readLimited(MAX_ART_BYTES) { load.wanted }
            }.also {
                if (it.isEmpty()) throw IOException("empty cover")
                complete = true
            }
        } finally {
            if (!complete) (connection as? HttpURLConnection)?.disconnect()
        }
    }

    private fun decode(url: String): ByteArray {
        require(url.length <= MAX_DATA_URL && ',' in url)
        val header = url.substringBefore(',')
        val raw = url.substringAfter(',')
        val body = if ('%' in raw) URLDecoder.decode(raw.replace("+", "%2B"), Charsets.ISO_8859_1) else raw
        val bytes = if (header.endsWith(";base64", ignoreCase = true)) {
            Base64.getMimeDecoder().decode(body)
        } else {
            body.toByteArray(Charsets.ISO_8859_1)
        }
        require(bytes.size in 1..MAX_ART_BYTES)
        return bytes
    }

    private companion object {
        const val THREADS = 2
        const val IDLE_SECONDS = 10L
        const val TIMEOUT_MS = 3000
        const val MAX_DATA_URL = 4 * MAX_ART_BYTES
        val RETRY_START_NANOS = TimeUnit.SECONDS.toNanos(2)
        val RETRY_MAX_NANOS = TimeUnit.SECONDS.toNanos(60)
        val SCHEMES = setOf("http", "https", "file")
    }
}
