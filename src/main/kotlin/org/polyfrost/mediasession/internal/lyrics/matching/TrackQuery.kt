package org.polyfrost.mediasession.internal.lyrics.matching

internal class TrackQuery(
    val names: List<TrackName>,
    val album: String,
    val lengthMs: Long,
    val clean: Boolean,
)
