package org.polyfrost.mediasession.internal.lyrics.providers

import org.polyfrost.mediasession.internal.lyrics.matching.Candidate
import org.polyfrost.mediasession.internal.lyrics.matching.Match
import org.polyfrost.mediasession.internal.lyrics.matching.TrackMatcher
import org.polyfrost.mediasession.internal.lyrics.matching.TrackName
import org.polyfrost.mediasession.internal.lyrics.matching.TrackQuery
import org.polyfrost.mediasession.lyrics.LyricsScript
import java.io.IOException

private const val NETWORK_PICKS = 3
private const val SEARCHES = 3

internal fun <T> firstMatches(track: TrackQuery, search: (TrackName) -> List<Candidate<T>>): List<Match<T>> {
    val matcher = TrackMatcher(track)
    var kept = emptyList<Match<T>>()
    for (name in track.names.take(SEARCHES)) {
        val matches = matcher.match(search(name)).filter { it.synced }
        if (kept.isEmpty() || matches.any { it.sameRecording }) kept = matches
        if (kept.any { it.sameRecording || track.lengthMs <= 0 }) break
    }
    return kept
}

internal fun <T> fetchHits(track: TrackQuery, matches: List<Match<T>>, fetch: (Match<T>) -> LyricsHit?): List<LyricsHit> {
    val hits = ArrayList<LyricsHit>()
    var failure: IOException? = null
    val same = matches.filter { it.sameRecording }.ifEmpty { matches }
    for (match in same.take(NETWORK_PICKS)) {
        val found = try {
            fetch(match)
        } catch (e: IOException) {
            failure = e
            null
        } catch (_: RuntimeException) {
            null
        } ?: continue
        hits += LyricsHit(found.lyrics, found.plain, found.instrumental, match.lengthDiffMs.takeUnless { found.instrumental })
        if (found.lyrics != null && track.prefers(found.lyrics)) break
    }
    failure?.let { if (hits.isEmpty()) throw it }
    return hits.best(track)
}

internal fun List<LyricsHit>.best(track: TrackQuery): List<LyricsHit> = sortedByDescending { score(it, track, LyricsScript.Any) }
