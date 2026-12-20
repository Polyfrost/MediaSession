package org.polyfrost.mediasession.internal.lyrics.providers

import com.google.gson.JsonObject
import org.polyfrost.mediasession.internal.http.encode
import org.polyfrost.mediasession.internal.http.fetchJson
import org.polyfrost.mediasession.internal.json.child
import org.polyfrost.mediasession.internal.json.flag
import org.polyfrost.mediasession.internal.json.long
import org.polyfrost.mediasession.internal.json.objects
import org.polyfrost.mediasession.internal.json.string
import org.polyfrost.mediasession.internal.json.strings
import org.polyfrost.mediasession.internal.lyrics.format.parseYrc
import org.polyfrost.mediasession.internal.lyrics.format.withScripts
import org.polyfrost.mediasession.internal.lyrics.format.withoutCredits
import org.polyfrost.mediasession.internal.lyrics.matching.Candidate
import org.polyfrost.mediasession.internal.lyrics.matching.TrackName
import org.polyfrost.mediasession.internal.lyrics.matching.TrackQuery
import org.polyfrost.mediasession.internal.lyrics.matching.normalize
import org.polyfrost.mediasession.lyrics.LyricsProviders
import org.polyfrost.mediasession.lyrics.parseLrc
import java.io.IOException

internal object NetEase : LyricsProvider {
    private const val API = "https://music.163.com/api"
    private const val RESULTS = 10
    private const val OK = 200L
    private val HEADERS = mapOf("Referer" to "https://music.163.com")
    private val LRC_TAG = Regex("""^(?:\[[^\]]*])+""")

    override val name = LyricsProviders.NETEASE

    override fun search(track: TrackQuery): List<LyricsHit> {
        val matches = firstMatches(track, ::candidates)
        return fetchHits(track, matches) { match -> lyrics(match.item) }
    }

    private fun candidates(name: TrackName): List<Candidate<JsonObject>> {
        val found = call("search/get?s=${encode("${name.artist} ${name.title}".trim())}&type=1&limit=$RESULTS")
            ?.child("result") ?: return emptyList()
        return found.objects("songs").map { song ->
            Candidate(
                item = song,
                title = song.string("name").orEmpty(),
                artist = song.objects("artists").mapNotNull { it.string("name") }.joinToString(", "),
                album = song.child("album")?.string("name").orEmpty(),
                lengthMs = song.long("duration")?.takeIf { it > 0 },
                otherTitles = song.strings("alias") + song.strings("transNames"),
            )
        }
    }

    private fun call(path: String): JsonObject? {
        val reply = fetchJson("$API/$path", HEADERS)?.asJsonObject ?: return null
        val code = reply.long("code")
        if (code != null && code != OK) throw IOException("NetEase code $code")
        return reply
    }

    private fun lyrics(song: JsonObject): LyricsHit? {
        val id = song.long("id") ?: return null
        val reply = call("song/lyric?id=$id&lv=-1&tv=-1&rv=-1&yv=-1&ytv=-1&yrv=-1") ?: return null
        val lines = reply.text("lrc")
        if (reply.flag("pureMusic") || "纯音乐" in lines) return LyricsHit(instrumental = true)
        val title = normalize(song.string("name").orEmpty())
        val words = parseYrc(reply.text("yrc"), title)
        if (words != null) {
            val romanized = reply.text("yromalrc").ifBlank { reply.text("romalrc") }
            val translated = reply.text("ytlrc").ifBlank { reply.text("tlyric") }
            return LyricsHit(words.withScripts(parseLrc(romanized), parseLrc(translated)))
        }
        val lyrics = parseLrc(withoutCredits(lines.lines(), title) { it.replace(LRC_TAG, "") }.joinToString("\n")) ?: return null
        return LyricsHit(lyrics.withScripts(parseLrc(reply.text("romalrc")), parseLrc(reply.text("tlyric"))))
    }

    private fun JsonObject.text(name: String): String =
        child(name)?.string("lyric").orEmpty()
}
