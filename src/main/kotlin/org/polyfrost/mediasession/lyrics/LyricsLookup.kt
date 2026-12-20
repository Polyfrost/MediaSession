package org.polyfrost.mediasession.lyrics

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.lyrics.engine.LyricsEngine
import org.polyfrost.mediasession.internal.lyrics.engine.LyricsRequest
import org.polyfrost.mediasession.internal.lyrics.engine.LyricsState
import java.util.concurrent.atomic.AtomicReference

/** Fetches lyrics in the background. */
class LyricsLookup {
    internal val state = AtomicReference(LyricsState.EMPTY)

    /** Providers to query, in order. Changing it starts a new lookup on the next [lyricsFor]. */
    @Volatile
    var providers: List<String> = LyricsProviders.DEFAULT
        set(value) {
            if (value != field) field = value.toList()
        }

    @Volatile
    var script: LyricsScript = LyricsScript.Any

    /**
     * What is known about [info] so far. Cheap enough to call every tick.
     * Network failures retry after 30 seconds. Null clears the result.
     */
    fun lyricsFor(info: MediaInfo?): LyricsResult {
        while (true) {
            val now = state.get()
            if (info == null) {
                if (now === LyricsState.EMPTY || state.compareAndSet(now, LyricsState.EMPTY)) return LyricsState.EMPTY.result
                continue
            }
            val providers = providers
            val script = script
            val recheck = now.request?.covers(info, providers, script) == true
            if (recheck && !LyricsEngine.due(now.recheckAt)) return now.result
            val request = now.request?.takeIf { recheck } ?: LyricsRequest(info, providers, script)
            val next = if (recheck) now.rechecking() else now.next(request)
            if (!state.compareAndSet(now, next)) continue
            LyricsEngine.start(this, request, recheck)
            return next.result
        }
    }
}
