package org.polyfrost.mediasession.internal.lyrics.providers

import org.polyfrost.mediasession.internal.lyrics.format.suits
import org.polyfrost.mediasession.internal.lyrics.matching.MAX_LENGTH_DIFF_MS
import org.polyfrost.mediasession.internal.lyrics.matching.NEAR_RECORDING_MS
import org.polyfrost.mediasession.internal.lyrics.matching.SAME_RECORDING_MS
import org.polyfrost.mediasession.internal.lyrics.matching.TrackQuery
import org.polyfrost.mediasession.lyrics.Lyrics
import org.polyfrost.mediasession.lyrics.LyricsScript

private const val NEVER = -1
private const val INSTRUMENTAL = 10_000
private const val SAME_RECORDING = 6000
private const val NEAR_RECORDING = 4000
private const val OTHER_LENGTH = 2000
private const val PLAIN = 1000
private const val MAYBE_INSTRUMENTAL = 500
private const val WRONG_SCRIPT = 500
private const val PREFERRED = 200
private const val WORD_SYNCED = 100
private const val EXACT_MS = 1000L
private const val MS_PER_POINT = 10L
private const val OVERRUN_MS = 1500L

internal fun TrackQuery.prefers(lyrics: Lyrics): Boolean = if (clean) !lyrics.explicit else lyrics.explicit || lyrics.wordSynced

internal fun score(hit: LyricsHit, track: TrackQuery, script: LyricsScript): Int {
    val diff = hit.lengthDiffMs
    if (hit.instrumental) return if (diff != null && diff <= SAME_RECORDING_MS) INSTRUMENTAL else MAYBE_INSTRUMENTAL
    val lyrics = hit.lyrics ?: return if (hit.plain.any { it.isNotBlank() }) PLAIN else NEVER
    val length = when {
        track.lengthMs <= 0 -> SAME_RECORDING
        diff != null && diff > MAX_LENGTH_DIFF_MS -> return NEVER
        diff == null || lyrics.lines.last().startMs > track.lengthMs + OVERRUN_MS -> OTHER_LENGTH
        diff <= SAME_RECORDING_MS -> SAME_RECORDING - ((diff - EXACT_MS).coerceAtLeast(0) / MS_PER_POINT).toInt()
        diff <= NEAR_RECORDING_MS -> NEAR_RECORDING
        else -> OTHER_LENGTH - (diff / MS_PER_POINT).toInt()
    }
    return length + (if (track.prefers(lyrics)) PREFERRED else 0) + (if (lyrics.wordSynced) WORD_SYNCED else 0) -
        (if (lyrics.suits(script)) 0 else WRONG_SCRIPT)
}

internal fun isBest(hit: LyricsHit, track: TrackQuery, script: LyricsScript): Boolean =
    score(hit, track, script) >= SAME_RECORDING + PREFERRED + WORD_SYNCED
