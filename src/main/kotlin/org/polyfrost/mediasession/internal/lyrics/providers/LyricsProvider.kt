package org.polyfrost.mediasession.internal.lyrics.providers

import org.polyfrost.mediasession.internal.lyrics.matching.TrackQuery
import org.polyfrost.mediasession.lyrics.LyricsProviders

internal interface LyricsProvider {
    val name: String

    fun search(track: TrackQuery): List<LyricsHit>
}

internal fun provider(name: String): LyricsProvider? = when (name) {
    LyricsProviders.LRC_RED -> LrcRed
    LyricsProviders.LRCLIB -> Lrclib
    LyricsProviders.KUGOU -> KuGou
    LyricsProviders.NETEASE -> NetEase
    else -> null
}
