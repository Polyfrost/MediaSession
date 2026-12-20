package org.polyfrost.mediasession.lyrics

class LyricsResult internal constructor(
    val lyrics: Lyrics? = null,
    val plain: List<String> = emptyList(),
    val instrumental: Boolean = false,
    val loading: Boolean = false,
)
