package org.polyfrost.mediasession.lyrics

/** A timed word or syllable. [text] keeps its trailing space so words join into [LyricLine.text]. */
data class LyricWord(val text: String, val startMs: Long, val endMs: Long)
