package org.polyfrost.mediasession

import org.polyfrost.mediasession.internal.backend.MediaBackend
import org.polyfrost.mediasession.internal.backend.matchesSource
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Reads and controls the OS media session. Polls once a second between [acquire] and [release]. */
object MediaService {
    private const val POLL_MS = 1000L
    private const val MAX_ART_BYTES = 4 * 1024 * 1024
    private const val ART_TIMEOUT_MS = 3000
    private const val ART_RETRY_START_MS = 2000L
    private const val ART_RETRY_MAX_MS = 60_000L
    private val ART_SCHEMES = setOf("http", "https", "file")

    private val backend: MediaBackend? by lazy { MediaBackend.get() }

    private val executor by lazy {
        Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "MediaSession").apply { isDaemon = true }
        }
    }

    private var task: ScheduledFuture<*>? = null
    private var users = 0
    @Volatile
    private var generation = 0
    private var artUrl: String? = null
    private var artRetryAt = 0L
    private var artBackoff = ART_RETRY_START_MS

    /** Player from the last poll, preferring one that is playing. Null when none matches [sources] or polling is off. */
    @Volatile
    @JvmStatic
    var current: MediaInfo? = null
        private set

    /**
     * Cover image (PNG or JPEG) for [current], or null. The array only changes with the cover, so it can key a cache.
     * Loaded from http, https or file URLs, up to 4 MiB.
     */
    @Volatile
    @JvmStatic
    var art: ByteArray? = null
        private set

    /** Case-insensitive substrings of [MediaInfo.player] to accept. Empty accepts all. */
    @Volatile
    @JvmStatic
    var sources: List<String> = emptyList()

    /** Whether this OS has a backend. Without one, every other call is a no-op. */
    @JvmStatic
    fun isSupported(): Boolean = backend != null

    /** Starts polling, or adds a user if it's running. Pair with [release]. */
    @JvmStatic
    @Synchronized
    fun acquire() {
        val backend = backend ?: return
        if (users++ > 0) return
        val gen = generation
        task = executor.scheduleWithFixedDelay({ refresh(backend, gen) }, 0L, POLL_MS, TimeUnit.MILLISECONDS)
    }

    /** Drops a user. The last one stops polling and clears [current] and [art]. */
    @JvmStatic
    @Synchronized
    fun release() {
        if (users == 0 || --users > 0) return
        generation++
        task?.cancel(false)
        executor.execute {
            backend?.close()
            artUrl = null
        }
        task = null
        current = null
        art = null
    }

    /** Sends [command] to the [current] player in the background, then polls. No-op without a player. */
    @JvmStatic
    fun send(command: MediaCommand) {
        val backend = backend ?: return
        val gen = generation
        val player = current?.player ?: return
        executor.execute {
            if (gen != generation) return@execute
            runCatching { backend.send(player, command) }
            refresh(backend, gen)
        }
    }

    private fun refresh(backend: MediaBackend, gen: Int) {
        if (gen != generation) return
        val info = runCatching { backend.poll() }.getOrNull()?.takeIf { it.matchesSource() }
        val cover = loadArt(info)
        synchronized(this) {
            if (gen != generation) return
            current = info
            art = cover
        }
    }

    private fun loadArt(info: MediaInfo?): ByteArray? {
        info?.artBytes?.let { bytes ->
            artUrl = null
            return if (bytes contentEquals art) art else bytes
        }
        val url = info?.artUrl ?: run {
            artUrl = null
            return null
        }
        val now = System.currentTimeMillis()
        if (url == artUrl && (art != null || now < artRetryAt)) return art
        if (url != artUrl) {
            artUrl = url
            artBackoff = ART_RETRY_START_MS
        }
        return runCatching { fetch(url) }.onFailure {
            artRetryAt = now + artBackoff
            artBackoff = (artBackoff * 2).coerceAtMost(ART_RETRY_MAX_MS)
        }.getOrNull()
    }

    private fun fetch(url: String): ByteArray {
        val uri = URI(url)
        require(uri.scheme in ART_SCHEMES)
        val connection = uri.toURL().openConnection().apply {
            connectTimeout = ART_TIMEOUT_MS
            readTimeout = ART_TIMEOUT_MS
        }
        return connection.getInputStream().use { it.readNBytes(MAX_ART_BYTES) }
    }
}
