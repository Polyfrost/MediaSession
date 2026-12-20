package org.polyfrost.mediasession.internal.lyrics.engine

import org.polyfrost.mediasession.internal.lyrics.providers.LyricsHit
import org.polyfrost.mediasession.lyrics.LyricsResult

internal const val NO_RECHECK = Long.MAX_VALUE

internal fun LyricsResult.loading(loading: Boolean) = LyricsResult(lyrics, plain, instrumental, loading)

internal class LyricsState(val request: LyricsRequest?, val result: LyricsResult, val shown: LyricsHit?, val recheckAt: Long) {
    fun next(request: LyricsRequest): LyricsState {
        val keep = this.request?.sameTrack(request.info) == true
        return LyricsState(request, if (keep) result.loading(true) else LyricsResult(loading = true), shown.takeIf { keep }, NO_RECHECK)
    }

    fun rechecking(): LyricsState = LyricsState(request, result, shown, NO_RECHECK)

    companion object {
        val EMPTY = LyricsState(null, LyricsResult(), null, NO_RECHECK)
    }
}
