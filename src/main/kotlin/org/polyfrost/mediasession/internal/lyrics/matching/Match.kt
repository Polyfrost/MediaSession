package org.polyfrost.mediasession.internal.lyrics.matching

internal const val SAME_RECORDING_MS = 2000L
internal const val NEAR_RECORDING_MS = 3000L
internal const val MAX_LENGTH_DIFF_MS = 8000L

internal data class Match<T>(
    val item: T,
    val artist: String,
    val lengthMs: Long?,
    val lengthDiffMs: Long?,
    val sameVersion: Boolean,
    val credit: Credit,
    val exactTitle: Boolean,
) {
    val synced: Boolean get() = sameVersion && (lengthDiffMs == null || lengthDiffMs <= MAX_LENGTH_DIFF_MS)
    val sameRecording: Boolean get() = sameVersion && lengthDiffMs != null && lengthDiffMs <= SAME_RECORDING_MS
}
