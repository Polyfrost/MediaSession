package org.polyfrost.mediasession.lyrics

/** A lyric line. Times are milliseconds from track start. */
data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    val words: List<LyricWord>,
    val romanized: String? = null,
    val translated: String? = null,
) {
    val text: String = words.joinToString("") { it.text }
}
