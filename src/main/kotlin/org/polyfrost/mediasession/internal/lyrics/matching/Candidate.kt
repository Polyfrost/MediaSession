package org.polyfrost.mediasession.internal.lyrics.matching

internal class Candidate<T>(
    val item: T,
    val title: String,
    val artist: String,
    val album: String,
    val lengthMs: Long?,
    val otherTitles: List<String> = emptyList(),
)
