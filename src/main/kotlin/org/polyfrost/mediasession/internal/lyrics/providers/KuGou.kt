package org.polyfrost.mediasession.internal.lyrics.providers

import com.google.gson.JsonObject
import org.polyfrost.mediasession.internal.http.encode
import org.polyfrost.mediasession.internal.http.fetchJson
import org.polyfrost.mediasession.internal.json.long
import org.polyfrost.mediasession.internal.json.objects
import org.polyfrost.mediasession.internal.json.string
import org.polyfrost.mediasession.internal.lyrics.format.decryptKrc
import org.polyfrost.mediasession.internal.lyrics.format.parseKrc
import org.polyfrost.mediasession.internal.lyrics.matching.Candidate
import org.polyfrost.mediasession.internal.lyrics.matching.TrackQuery
import org.polyfrost.mediasession.lyrics.LyricsProviders
import java.util.Base64

internal object KuGou : LyricsProvider {
    private const val SEARCH = "https://lyrics.kugou.com/search"
    private const val DOWNLOAD = "https://lyrics.kugou.com/download"
    private val NO_WORDS = Regex("""纯音乐|没有填词""")

    override val name = LyricsProviders.KUGOU

    override fun search(track: TrackQuery): List<LyricsHit> {
        val duration = if (track.lengthMs > 0) "&duration=${track.lengthMs}" else ""
        val matches = firstMatches(track) { name ->
            val keyword = if (name.artist.isEmpty()) name.title else "${name.artist} - ${name.title}"
            fetchJson("$SEARCH?ver=1&man=yes&client=pc&keyword=${encode(keyword)}$duration")?.asJsonObject?.objects("candidates").orEmpty().map { song ->
                Candidate(
                    item = song,
                    title = song.string("song").orEmpty(),
                    artist = song.string("singer").orEmpty(),
                    album = "",
                    lengthMs = song.long("duration")?.takeIf { it > 0 },
                )
            }
        }
        return fetchHits(track, matches) { download(it.item) }
    }

    private fun download(song: JsonObject): LyricsHit? {
        val id = song.string("id") ?: return null
        val key = song.string("accesskey") ?: return null
        val content = fetchJson("$DOWNLOAD?ver=1&client=pc&id=${encode(id)}&accesskey=${encode(key)}&fmt=krc&charset=utf8")
            ?.asJsonObject?.string("content") ?: return null
        val krc = runCatching { decryptKrc(Base64.getDecoder().decode(content)) }.getOrNull() ?: return null
        if (NO_WORDS.containsMatchIn(krc)) return LyricsHit(instrumental = true)
        return parseKrc(krc, song.string("song").orEmpty(), song.string("singer").orEmpty())?.let { LyricsHit(it) }
    }
}
