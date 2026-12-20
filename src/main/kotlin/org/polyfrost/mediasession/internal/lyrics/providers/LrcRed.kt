package org.polyfrost.mediasession.internal.lyrics.providers

import org.polyfrost.mediasession.internal.http.encode
import org.polyfrost.mediasession.internal.http.fetchJson
import org.polyfrost.mediasession.internal.http.fetchText
import org.polyfrost.mediasession.internal.json.number
import org.polyfrost.mediasession.internal.json.objects
import org.polyfrost.mediasession.internal.json.string
import org.polyfrost.mediasession.internal.lyrics.format.parseLyricsfile
import org.polyfrost.mediasession.internal.lyrics.matching.Candidate
import org.polyfrost.mediasession.internal.lyrics.matching.TrackQuery
import org.polyfrost.mediasession.lyrics.LyricsProviders

internal object LrcRed : LyricsProvider {
    private const val API = "https://lrc.red"

    override val name = LyricsProviders.LRC_RED

    override fun search(track: TrackQuery): List<LyricsHit> {
        val matches = firstMatches(track) { name ->
            fetchJson("$API/search.json?q=${encode("${name.artist} ${name.title}".trim())}")?.asJsonObject?.objects("hits").orEmpty().map { hit ->
                Candidate(
                    item = hit,
                    title = hit.string("title").orEmpty(),
                    artist = hit.string("artist").orEmpty(),
                    album = hit.string("album").orEmpty(),
                    lengthMs = hit.number("duration")?.let { (it * 1000).toLong() },
                )
            }
        }
        return fetchHits(track, matches) { match ->
            val isrc = match.item.string("isrc")?.takeIf { it.all(Char::isLetterOrDigit) }
            isrc?.let { fetchText("$API/s/$it.lyricsfile.yaml") }?.let(::parseLyricsfile)?.let { LyricsHit(it) }
        }
    }
}
