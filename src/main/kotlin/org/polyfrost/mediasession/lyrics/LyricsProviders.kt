package org.polyfrost.mediasession.lyrics

/** Provider names for [LyricsLookup.providers]. */
object LyricsProviders {
    const val LRC_RED = "lrc.red"
    const val LRCLIB = "lrclib.net"
    const val KUGOU = "KuGou"
    const val NETEASE = "NetEase"

    val DEFAULT: List<String> = listOf(LRC_RED, LRCLIB, KUGOU)
}
