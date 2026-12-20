package org.polyfrost.mediasession.internal.lyrics.providers

import com.google.gson.JsonObject
import org.polyfrost.mediasession.internal.http.encode
import org.polyfrost.mediasession.internal.http.fetchJson
import org.polyfrost.mediasession.internal.json.flag
import org.polyfrost.mediasession.internal.json.number
import org.polyfrost.mediasession.internal.json.string
import org.polyfrost.mediasession.internal.lyrics.format.Writing
import org.polyfrost.mediasession.internal.lyrics.format.parseLyricsfile
import org.polyfrost.mediasession.internal.lyrics.format.parsePlain
import org.polyfrost.mediasession.internal.lyrics.format.withScripts
import org.polyfrost.mediasession.internal.lyrics.format.writing
import org.polyfrost.mediasession.internal.lyrics.matching.Candidate
import org.polyfrost.mediasession.internal.lyrics.matching.Credit
import org.polyfrost.mediasession.internal.lyrics.matching.Match
import org.polyfrost.mediasession.internal.lyrics.matching.SAME_RECORDING_MS
import org.polyfrost.mediasession.internal.lyrics.matching.TrackMatcher
import org.polyfrost.mediasession.internal.lyrics.matching.TrackName
import org.polyfrost.mediasession.internal.lyrics.matching.TrackQuery
import org.polyfrost.mediasession.lyrics.Lyrics
import org.polyfrost.mediasession.lyrics.LyricsProviders
import org.polyfrost.mediasession.lyrics.LyricsScript
import org.polyfrost.mediasession.lyrics.parseLrc
import java.io.IOException

internal object Lrclib : LyricsProvider {
    private const val API = "https://lrclib.net/api"
    private const val PARSED = 12

    override val name = LyricsProviders.LRCLIB

    override fun search(track: TrackQuery): List<LyricsHit> {
        val matcher = TrackMatcher(track)
        val records = LinkedHashMap<String, JsonObject>()
        var hits = emptyList<LyricsHit>()
        fun add(found: List<JsonObject>) {
            for (record in found) records.putIfAbsent(record.string("id") ?: continue, record)
            hits = hits(track, matcher.match(records.values.map(::candidate)))
        }

        val first = track.names.first()
        try {
            if (track.lengthMs > 0 && first.artist.isNotEmpty()) {
                add(listOfNotNull(exact(first, track.lengthMs)))
                if (hits.any { isBest(it, track, LyricsScript.Any) && (hits.size > 1 || it.lyrics?.writing() == Writing.Latin) }) return hits
            }
            for (name in track.names) {
                add(query("track_name" to name.title, "artist_name" to name.artist))
                if (hits.any { it.settles(track) }) return hits
            }
        } catch (e: IOException) {
            if (hits.isEmpty()) throw e
        }
        return hits
    }

    private fun LyricsHit.settles(track: TrackQuery): Boolean =
        instrumental || lyrics != null && (track.lengthMs <= 0 || lengthDiffMs != null && lengthDiffMs <= SAME_RECORDING_MS)

    private fun hits(track: TrackQuery, matches: List<Match<JsonObject>>): List<LyricsHit> {
        val same = matches.filter { it.sameVersion && it.credit != Credit.TitleOnly && (track.lengthMs <= 0 || it.sameRecording) }
        val (silent, sung) = same.partition { it.item.flag("instrumental") }
        if (silent.size > sung.count { it.item.string("plainLyrics") != null || it.item.string("syncedLyrics") != null }) {
            return listOf(LyricsHit(instrumental = true, lengthDiffMs = silent.first().lengthDiffMs))
        }
        val synced = matches.asSequence().filter { it.synced }
            .take(PARSED)
            .flatMap { match -> runCatching { parse(match.item) }.getOrDefault(emptyList()).map { LyricsHit(it, lengthDiffMs = match.lengthDiffMs) } }
            .toList().best(track).distinctBy { it.lyrics?.writing() }
        if (synced.isNotEmpty()) return synced
        val plain = matches.firstNotNullOfOrNull { match -> match.item.string("plainLyrics")?.let { it to match } } ?: return emptyList()
        return listOf(LyricsHit(plain = parsePlain(plain.first), lengthDiffMs = plain.second.lengthDiffMs))
    }

    private fun parse(record: JsonObject): List<Lyrics> {
        val lines = record.string("syncedLyrics")?.let(::parseLrc)
        val file = record.string("lyricsfile")?.let(::parseLyricsfile)
        if (file == null || lines == null) return listOfNotNull(file ?: lines)
        val (fileWriting, lineWriting) = file.writing() to lines.writing()
        return when {
            fileWriting == lineWriting -> listOf(if (file.wordSynced) file else lines)
            fileWriting == Writing.Native && lineWriting == Writing.Transcribed -> listOf(file.withScripts(lines, null), lines)
            fileWriting == Writing.Transcribed && lineWriting == Writing.Native -> listOf(file, lines.withScripts(file, null))
            else -> listOf(file, lines)
        }
    }

    private fun candidate(record: JsonObject) = Candidate(
        item = record,
        title = record.string("trackName").orEmpty(),
        artist = record.string("artistName").orEmpty(),
        album = record.string("albumName").orEmpty(),
        lengthMs = record.number("duration")?.let { (it * 1000).toLong() },
    )

    private fun exact(name: TrackName, lengthMs: Long): JsonObject? =
        fetchJson("$API/get?${params("track_name" to name.title, "artist_name" to name.artist, "duration" to "${(lengthMs + 500) / 1000}")}")?.asJsonObject

    private fun query(vararg fields: Pair<String, String>): List<JsonObject> =
        fetchJson("$API/search?${params(*fields)}")?.asJsonArray?.map { it.asJsonObject }.orEmpty()

    private fun params(vararg fields: Pair<String, String>): String =
        fields.filter { it.second.isNotBlank() }.joinToString("&") { (key, value) -> "$key=${encode(value)}" }
}
