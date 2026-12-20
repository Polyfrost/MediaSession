package org.polyfrost.mediasession.internal.session

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.MediaBackend
import org.polyfrost.mediasession.internal.apps.AppNames
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class SessionNames(private val backend: MediaBackend) {
    private class Entry(val name: String, val waitNanos: Long, val retryAt: Long)

    private val entries = HashMap<Pair<String, Long>, Entry>()

    private val lookups = ThreadPoolExecutor(0, MAX_LOOKUPS, LOOKUP_SECONDS, TimeUnit.SECONDS, SynchronousQueue()) { task ->
        Thread(task, "MediaSession Apps").apply { isDaemon = true }
    }

    fun fill(sessions: List<MediaInfo>): List<MediaInfo> {
        entries.keys.retainAll(sessions.mapTo(HashSet()) { it.player to it.processId })
        return sessions.map { info ->
            val name = info.appName.ifBlank { nameOf(info) }
            if (name == info.appName) info else info.copy(appName = name)
        }
    }

    fun clear() = entries.clear()

    private fun nameOf(info: MediaInfo): String {
        val key = info.player to info.processId
        val cached = entries[key]
        if (cached != null && (cached.name.isNotEmpty() || System.nanoTime() - cached.retryAt < 0)) return cached.name
        val name = resolve(info)
        val wait = if (cached == null) RETRY_NANOS else (cached.waitNanos * 2).coerceAtMost(MAX_RETRY_NANOS)
        entries[key] = Entry(name, wait, System.nanoTime() + wait)
        return name
    }

    private fun resolve(info: MediaInfo): String {
        AppNames.certain(info.player)?.let { return it }
        val found = runCatching { lookups.submit<String?> { backend.appName(info) }.get(LOOKUP_SECONDS, TimeUnit.SECONDS) }
            .getOrNull()?.trim().orEmpty()
        return AppNames.canonical(found) ?: found.ifEmpty { AppNames.pretty(info.player) }
    }

    private companion object {
        const val MAX_LOOKUPS = 4
        const val LOOKUP_SECONDS = 10L
        val RETRY_NANOS = TimeUnit.SECONDS.toNanos(10)
        val MAX_RETRY_NANOS = TimeUnit.MINUTES.toNanos(5)
    }
}
