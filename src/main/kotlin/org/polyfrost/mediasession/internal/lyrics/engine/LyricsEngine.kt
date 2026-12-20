package org.polyfrost.mediasession.internal.lyrics.engine

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.lyrics.matching.TrackQuery
import org.polyfrost.mediasession.internal.lyrics.matching.trackQuery
import org.polyfrost.mediasession.internal.lyrics.providers.LyricsHit
import org.polyfrost.mediasession.internal.lyrics.providers.LyricsProvider
import org.polyfrost.mediasession.internal.lyrics.providers.isBest
import org.polyfrost.mediasession.internal.lyrics.providers.provider
import org.polyfrost.mediasession.internal.lyrics.providers.score
import org.polyfrost.mediasession.lyrics.Lyrics
import org.polyfrost.mediasession.lyrics.LyricsLookup
import org.polyfrost.mediasession.lyrics.LyricsResult
import org.polyfrost.mediasession.lyrics.LyricsScript
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

internal object LyricsEngine {
    private const val MAX_TRACKS = 64
    private const val MAX_FETCHES = 6
    private const val IDLE_THREAD_S = 30L
    private const val HEDGE_MS = 1500L
    private const val RETRY_MS = 30_000L
    private const val EMPTY_MS = 30 * 60_000L
    private const val EXPIRED = Long.MIN_VALUE

    private class Slot {
        var hits: List<LyricsHit> = emptyList()
        var lengthKnown = false
        var validUntil = EXPIRED
        var failedUntil = EXPIRED
        var running = false

        fun settled(lengthMs: Long, now: Long): Boolean =
            now < failedUntil || now < validUntil && (hits.isEmpty() || lengthMs <= 0 || lengthKnown)

        fun expires(now: Long): Long = if (now < failedUntil) failedUntil else validUntil
    }

    private class Track(val title: String, val artist: String, val album: String, var lengthMs: Long) {
        private val slots = HashMap<String, Slot>()

        fun slot(provider: String): Slot = slots.getOrPut(provider) { Slot() }
    }

    private class Run(
        val lookup: LyricsLookup,
        val request: LyricsRequest,
        val quiet: Boolean,
        val query: TrackQuery,
        val track: Track,
        val sources: List<LyricsProvider>,
    ) {
        val hedgeAt = LongArray(sources.size)
        var started = 0
        var published = quiet

        val live: Boolean get() = lookup.state.get().request === request
    }

    private class Fetch(val source: LyricsProvider, val query: TrackQuery, val track: Track, val slot: Slot)

    private val threads = ThreadFactory { task -> Thread(task, "MediaSession Lyrics").apply { isDaemon = true } }
    private val workers: ExecutorService = Executors.newCachedThreadPool(threads)
    private val coordinator = ScheduledThreadPoolExecutor(1, threads).apply {
        setKeepAliveTime(IDLE_THREAD_S, TimeUnit.SECONDS)
        allowCoreThreadTimeOut(true)
    }

    private val tracks = ArrayList<Track>()
    private val runs = ArrayList<Run>()
    private val pending = ArrayDeque<Fetch>()
    private var fetching = 0

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    fun due(atMs: Long): Boolean = atMs != NO_RECHECK && nowMs() >= atMs

    fun start(lookup: LyricsLookup, request: LyricsRequest, quiet: Boolean) {
        coordinator.execute { begin(lookup, request, quiet) }
    }

    private fun begin(lookup: LyricsLookup, request: LyricsRequest, quiet: Boolean) {
        runs.removeAll { !it.live }
        val state = lookup.state.get()
        if (state.request !== request) return
        val query = runCatching { trackQuery(request.info) }.getOrNull()
        if (query == null) {
            lookup.state.compareAndSet(state, LyricsState(request, LyricsResult(), null, NO_RECHECK))
            return
        }
        val sources = request.providers.distinct().mapNotNull(::provider)
        val run = Run(lookup, request, quiet, query, track(request.info), sources)
        runs.add(run)
        step(run)
    }

    private fun track(info: MediaInfo): Track {
        val length = info.lengthMs.coerceAtLeast(0L)
        val known = tracks.filter { it.title == info.title && it.artist == info.artist && it.album == info.album }
        val track = when (length) {
            0L -> known.lastOrNull { it.lengthMs > 0 } ?: known.lastOrNull()
            else -> known.lastOrNull { sameLength(it.lengthMs, length) } ?: known.lastOrNull { it.lengthMs == 0L }?.also { it.lengthMs = length }
        } ?: Track(info.title, info.artist, info.album, length)
        tracks.remove(track)
        tracks.add(track)
        if (tracks.size > MAX_TRACKS) tracks.removeAt(0)
        return track
    }

    private fun step(run: Run) {
        if (run !in runs) return
        val state = run.lookup.state.get()
        if (state.request !== run.request) {
            runs.remove(run)
            return
        }
        val now = nowMs()
        val shown = state.shown
        var best: LyricsHit? = null
        var bestScore = -1
        var shownCurrent = false
        var waiting = false
        var blocked = false
        var complete = false
        var recheckAt = NO_RECHECK
        for ((i, source) in run.sources.withIndex()) {
            val fresh = i >= run.started
            if (fresh && blocked) break
            run.started = maxOf(run.started, i + 1)
            val slot = run.track.slot(source.name)
            if (slot.hits.any { it === shown }) shownCurrent = true
            val top = top(slot.hits, run.query, run.request.script)
            if (top != null) {
                val topScore = score(top, run.query, run.request.script)
                if (topScore > bestScore) {
                    best = top
                    bestScore = topScore
                }
                complete = isBest(top, run.query, run.request.script)
                if (complete) break
            }
            if (slot.settled(run.query.lengthMs, now)) {
                recheckAt = minOf(recheckAt, slot.expires(now))
                continue
            }
            if (!slot.running) {
                slot.running = true
                pending.add(Fetch(source, run.query, run.track, slot))
            }
            waiting = true
            if (fresh) {
                run.hedgeAt[i] = now + HEDGE_MS
                coordinator.schedule({ step(run) }, HEDGE_MS, TimeUnit.MILLISECONDS)
            }
            if (now < run.hedgeAt[i]) blocked = true
        }
        pump()
        val done = complete || !waiting
        val shownScore = if (shown == null) -1 else score(shown, run.query, run.request.script)
        val keep = shown != null && if (done) run.published && shownCurrent && shownScore >= bestScore else shownScore >= bestScore
        val pick = if (keep) shown else best
        val loading = !done && !run.quiet
        if (done) runs.remove(run)
        if (!done && pick === shown && loading == state.result.loading) return
        if (pick !== shown) run.published = true
        val result = if (pick === shown) state.result.loading(loading) else result(pick, state.result, loading)
        run.lookup.state.compareAndSet(state, LyricsState(run.request, result, pick, if (done && !complete) recheckAt else NO_RECHECK))
    }

    private fun result(hit: LyricsHit?, previous: LyricsResult, loading: Boolean): LyricsResult {
        if (hit == null) return LyricsResult(loading = loading)
        val lyrics = previous.lyrics?.takeIf { it sameAs hit.lyrics } ?: hit.lyrics
        return LyricsResult(lyrics, hit.plain, hit.instrumental, loading)
    }

    private infix fun Lyrics.sameAs(other: Lyrics?): Boolean =
        other != null && source == other.source && wordSynced == other.wordSynced && lines == other.lines

    private fun pump() {
        while (fetching < MAX_FETCHES) {
            val fetch = pending.removeFirstOrNull() ?: return
            if (runs.none { it.track === fetch.track && it.live }) {
                fetch.slot.running = false
                continue
            }
            fetching++
            workers.execute {
                val found = runCatching { usable(fetch.source.search(fetch.query), fetch) }
                coordinator.execute { finish(fetch, found) }
            }
        }
    }

    private fun finish(fetch: Fetch, found: Result<List<LyricsHit>>) {
        fetching--
        val slot = fetch.slot
        slot.running = false
        val hits = found.getOrNull()
        if (hits == null) {
            slot.failedUntil = nowMs() + RETRY_MS
        } else {
            slot.lengthKnown = fetch.query.lengthMs > 0
            slot.hits = hits
            slot.validUntil = if (slot.hits.isEmpty()) nowMs() + EMPTY_MS else NO_RECHECK
            slot.failedUntil = EXPIRED
        }
        pump()
        for (run in runs.toList()) if (run.track === fetch.track) step(run)
    }

    private fun usable(hits: List<LyricsHit>, fetch: Fetch): List<LyricsHit> {
        val tagged = hits.filter { it.lyrics != null || it.plain.isNotEmpty() || it.instrumental }.map { hit ->
            val lyrics = hit.lyrics?.takeIf { it.source.isEmpty() } ?: return@map hit
            LyricsHit(lyrics.from(fetch.source.name), hit.plain, hit.instrumental, hit.lengthDiffMs)
        }
        if (fetch.query.lengthMs <= 0) return tagged
        return LyricsScript.values().mapNotNull { top(tagged, fetch.query, it) }.distinct()
    }

    private fun top(hits: List<LyricsHit>, query: TrackQuery, script: LyricsScript): LyricsHit? =
        hits.maxByOrNull { score(it, query, script) }?.takeIf { score(it, query, script) >= 0 }
}
