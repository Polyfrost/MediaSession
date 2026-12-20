package org.polyfrost.mediasession.internal.session

import org.polyfrost.mediasession.MediaCommand
import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.MediaWatcher
import org.polyfrost.mediasession.internal.MediaBackend
import org.polyfrost.mediasession.internal.art.ArtLoader
import org.polyfrost.mediasession.internal.art.MAX_ART_BYTES
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class MediaPoller(private val backend: MediaBackend?) {
    private class Subscription(val watcher: MediaWatcher) {
        var users = 1
        var lastActive: String? = null
        var artUrl: String? = null
    }

    private class Pick(val subscription: Subscription, val info: MediaInfo?)

    private class Intent(val playing: Boolean, val atNanos: Long)

    private val executor by lazy {
        ScheduledThreadPoolExecutor(1) { task -> Thread(task, "MediaSession").apply { isDaemon = true } }
            .apply { removeOnCancelPolicy = true }
    }

    private val lock = Any()
    private val subscriptions = LinkedHashMap<MediaWatcher, Subscription>()
    private val artLoader = ArtLoader(::artLoaded)
    private var next: ScheduledFuture<*>? = null
    private var followUps = emptyList<ScheduledFuture<*>>()
    private var finishedAt = System.nanoTime()

    @Volatile
    private var generation = 0

    private val names = backend?.let(::SessionNames)
    private val positions = PositionTracker()
    private val covers = HashMap<String, ByteArray>()
    private val intents = HashMap<String, Intent>()
    private var polledAt = System.nanoTime()

    @Volatile
    var sessions: List<MediaInfo> = emptyList()
        private set

    val isSupported: Boolean get() = backend != null

    fun acquire(watcher: MediaWatcher) {
        val backend = backend ?: return
        synchronized(lock) {
            val active = subscriptions[watcher]
            if (active != null) {
                active.users++
                return
            }
            subscriptions[watcher] = Subscription(watcher)
            schedule(backend, 0L)
        }
    }

    fun release(watcher: MediaWatcher) {
        synchronized(lock) {
            val active = subscriptions[watcher] ?: return
            if (--active.users > 0) return
            subscriptions.remove(watcher)
            watcher.art = null
            watcher.current = null
            if (subscriptions.isEmpty()) stop()
        }
    }

    fun settingsChanged(watcher: MediaWatcher) {
        synchronized(lock) {
            if (watcher !in subscriptions) return
            val sinceLast = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - finishedAt)
            schedule(backend ?: return, (MIN_GAP_MS - sinceLast).coerceAtLeast(0L))
        }
    }

    fun send(info: MediaInfo, command: MediaCommand) = control { backend, gen -> perform(backend, gen, info, command) }

    fun seek(info: MediaInfo, positionMs: Long) {
        if (!info.canSeek) return
        val target = positionMs.coerceIn(0L, if (info.lengthMs > 0) info.lengthMs else Long.MAX_VALUE)
        control { backend, _ ->
            backend.seek(info.session, target)
            positions.seek(info.session, target, System.nanoTime())
        }
    }

    private fun interval(): Long = if (subscriptions.keys.any { it.fastUpdates }) FAST_POLL_MS else POLL_MS

    private fun schedule(backend: MediaBackend, delayMs: Long) {
        val pending = next
        if (pending != null && pending.getDelay(TimeUnit.MILLISECONDS) <= delayMs) return
        pending?.cancel(false)
        val gen = generation
        next = executor.schedule({ tick(backend, gen) }, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun stop() {
        generation++
        next?.cancel(false)
        next = null
        followUps.forEach { it.cancel(false) }
        followUps = emptyList()
        sessions = emptyList()
        artLoader.retain(emptySet())
        executor.execute {
            runCatching { backend?.close() }
            names?.clear()
            positions.clear()
            covers.clear()
            intents.clear()
        }
    }

    private fun tick(backend: MediaBackend, gen: Int) {
        synchronized(lock) {
            if (gen != generation) return
            next = null
        }
        val started = System.nanoTime()
        runCatching { refresh(backend, gen) }
        synchronized(lock) {
            if (gen != generation) return
            finishedAt = System.nanoTime()
            schedule(backend, maxOf(interval(), TimeUnit.NANOSECONDS.toMillis(finishedAt - started)))
        }
    }

    private fun control(action: (MediaBackend, Int) -> Unit) {
        synchronized(lock) {
            if (subscriptions.isEmpty()) return
            val backend = backend ?: return
            val gen = generation
            executor.execute {
                if (gen != generation) return@execute
                runCatching { action(backend, gen) }
                followUp(backend, gen)
                runCatching { refresh(backend, gen) }
            }
        }
    }

    private fun followUp(backend: MediaBackend, gen: Int) {
        val now = System.nanoTime()
        synchronized(lock) {
            if (gen != generation) return
            followUps.forEach { it.cancel(false) }
            followUps = FOLLOW_UPS_MS.map { delay ->
                val due = now + TimeUnit.MILLISECONDS.toNanos(delay)
                executor.schedule({ if (polledAt - due < 0) runCatching { refresh(backend, gen) } }, delay, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun perform(backend: MediaBackend, gen: Int, info: MediaInfo, command: MediaCommand) {
        val session = info.session
        var latest = find(session) ?: info
        val wanted = when (command) {
            MediaCommand.Play -> true
            MediaCommand.Pause -> false
            MediaCommand.Toggle -> !isPlaying(latest)
            else -> null
        }
        var action = command
        if (command != MediaCommand.Toggle && wanted != null && !accepts(latest, wanted) && latest.canToggle) {
            poll(backend, gen)
            if (gen != generation) return
            latest = find(session) ?: return
            if (isPlaying(latest) == wanted) return
            if (!accepts(latest, wanted)) action = MediaCommand.Toggle
        }
        if (wanted != null) intents[session] = Intent(wanted, System.nanoTime())
        backend.send(session, action)
    }

    private fun find(session: String): MediaInfo? = sessions.firstOrNull { it.session == session }

    private fun accepts(info: MediaInfo, playing: Boolean): Boolean = if (playing) info.canPlay else info.canPause

    private fun isPlaying(info: MediaInfo): Boolean {
        val intent = intents[info.session] ?: return info.playing
        if (intent.playing != info.playing && System.nanoTime() - intent.atNanos < INTENT_NANOS) return intent.playing
        intents.remove(info.session)
        return info.playing
    }

    private fun refresh(backend: MediaBackend, gen: Int) {
        val picks = poll(backend, gen) ?: return
        for ((session, group) in picks.groupBy { it.info?.session }) {
            if (session == null) continue
            if (gen != generation) return
            val cover = cover(backend, session)
            synchronized(lock) {
                if (gen != generation) return
                val url = group.first().info?.artUrl?.takeIf { cover == null && it.isNotBlank() }
                val art = cover ?: url?.let(artLoader::get)
                for (pick in group) {
                    val subscription = pick.subscription
                    if (subscriptions[subscription.watcher] !== subscription) continue
                    subscription.artUrl = url
                    subscription.watcher.art = art
                }
            }
        }
    }

    private fun poll(backend: MediaBackend, gen: Int): List<Pick>? {
        val active = synchronized(lock) {
            if (gen != generation) return null
            subscriptions.values.toList()
        }
        polledAt = System.nanoTime()
        val found = runCatching { backend.poll() }.getOrNull()?.let { polled ->
            val tracked = positions.update(polled, System.nanoTime(), System.currentTimeMillis())
            names?.fill(tracked)
        }.orEmpty()
        val live = found.mapTo(HashSet()) { it.session }
        covers.keys.retainAll(live)
        intents.keys.retainAll(live)
        val picks = active.map { subscription ->
            Pick(subscription, pickSession(found, subscription.watcher.filter, subscription.lastActive))
        }
        synchronized(lock) {
            if (gen != generation) return null
            sessions = found
            picks.forEach(::publish)
            artLoader.retain(picks.mapNotNullTo(HashSet()) { it.info?.artUrl })
        }
        return picks
    }

    private fun publish(pick: Pick) {
        val subscription = pick.subscription
        val watcher = subscription.watcher
        if (subscriptions[watcher] !== subscription) return
        if (!keepsArt(subscription, watcher.current, pick.info)) {
            watcher.art = null
            subscription.artUrl = null
        }
        watcher.current = pick.info
        if (pick.info?.playing == true) subscription.lastActive = pick.info.session
    }

    private fun keepsArt(subscription: Subscription, old: MediaInfo?, new: MediaInfo?): Boolean {
        if (new == null) return false
        val url = subscription.artUrl
        if (url != null) return url == new.artUrl
        return old != null && old.session == new.session && sameTrack(old, new)
    }

    private fun cover(backend: MediaBackend, session: String): ByteArray? {
        val bytes = runCatching { backend.art(session) }.getOrNull()?.takeIf { it.size in 1..MAX_ART_BYTES } ?: return null
        val known = covers[session]
        if (known != null && (known === bytes || known contentEquals bytes)) return known
        covers[session] = bytes
        return bytes
    }

    private fun artLoaded(url: String, bytes: ByteArray) {
        synchronized(lock) {
            subscriptions.values.forEach { if (it.artUrl == url) it.watcher.art = bytes }
        }
    }

    private companion object {
        const val POLL_MS = 1000L
        const val FAST_POLL_MS = 250L
        const val MIN_GAP_MS = 100L
        val FOLLOW_UPS_MS = longArrayOf(150L, 400L, 900L)
        val INTENT_NANOS = TimeUnit.MILLISECONDS.toNanos(900)
    }
}
