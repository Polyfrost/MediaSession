package org.polyfrost.mediasession.internal.lyrics.providers

import org.polyfrost.mediasession.lyrics.Lyrics

internal class LyricsHit(
    val lyrics: Lyrics? = null,
    val plain: List<String> = emptyList(),
    val instrumental: Boolean = false,
    val lengthDiffMs: Long? = null,
)
