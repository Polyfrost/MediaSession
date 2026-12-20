package org.polyfrost.mediasession.internal.lyrics.format

internal class RawWord(val text: String, val startMs: Long, val endMs: Long? = null)

internal class RawLine(
    val startMs: Long,
    val endMs: Long?,
    val text: String,
    val words: List<RawWord>,
    val romanized: String? = null,
    val translated: String? = null,
)
