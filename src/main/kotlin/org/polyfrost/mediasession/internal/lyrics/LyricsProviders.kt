package org.polyfrost.mediasession.internal.lyrics

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.polyfrost.mediasession.Lyrics
import org.polyfrost.mediasession.LyricsService
import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.parseKrc
import org.polyfrost.mediasession.parseLrc
import org.polyfrost.mediasession.parseLyricsfile
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import java.util.zip.InflaterInputStream
import kotlin.math.abs

private const val NETWORK_PICKS = 3

internal fun Sequence<Lyrics?>.pick(prefer: (Lyrics) -> Boolean, limit: Int = Int.MAX_VALUE): Lyrics? {
    var first: Lyrics? = null
    for (lyrics in take(limit).filterNotNull()) {
        if (prefer(lyrics)) return lyrics
        if (first == null) first = lyrics
    }
    return first
}

private const val TIMEOUT_MS = 5000

private fun open(url: String) = URI(url).toURL().openConnection().apply {
    connectTimeout = TIMEOUT_MS
    readTimeout = TIMEOUT_MS
    setRequestProperty("User-Agent", LyricsService.userAgent)
}.getInputStream()

private fun fetchJson(url: String): JsonElement = open(url).reader().use { JsonParser.parseReader(it) }

private fun fetchText(url: String): String = open(url).use { it.readBytes().toString(Charsets.UTF_8) }

private fun JsonObject.string(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }

internal fun normalize(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")

internal object Lrclib {
    private const val API = "https://lrclib.net/api/search"
    private const val MAX_DURATION_DIFF_S = 8.0
    private const val NO_MATCH = Int.MIN_VALUE
    private const val SYNCED = 1000
    private const val WORD_SYNCED = 2000
    private const val ARTIST_MATCH = 300
    private const val EXACT_TITLE = 100
    private const val DURATION_PENALTY = 20
    private const val UNKNOWN_DURATION_PENALTY_S = 4.0

    fun search(info: MediaInfo, wanted: List<Pair<String, String>>, prefer: (Lyrics) -> Boolean): Lyrics? {
        val found = LinkedHashMap<String, JsonObject>()
        fun add(results: List<JsonObject>) {
            for (result in results) found.putIfAbsent(result.get("id")?.toString() ?: continue, result)
        }
        fun bestScore(): Int = found.values.maxOfOrNull { score(it, wanted, info) } ?: Int.MIN_VALUE
        for ((title, artist) in wanted) add(query("track_name" to title, "artist_name" to artist))
        if (bestScore() < WORD_SYNCED) add(query("q" to wanted.first().let { "${it.second} ${it.first}" }))
        if (bestScore() < SYNCED) add(query("q" to wanted.first().first))
        return found.values
            .map { it to score(it, wanted, info) }
            .filter { it.second > NO_MATCH }
            .sortedByDescending { it.second }
            .asSequence()
            .map { (result, _) ->
                result.string("lyricsfile")?.let(::parseLyricsfile)?.takeIf { it.wordSynced || result.string("syncedLyrics") == null }
                    ?: result.string("syncedLyrics")?.let(::parseLrc)
                    ?: result.string("lyricsfile")?.let(::parseLyricsfile)
            }
            .pick(prefer)
    }

    private fun score(result: JsonObject, wanted: List<Pair<String, String>>, info: MediaInfo): Int {
        val title = normalize(result.string("trackName") ?: return NO_MATCH)
        val artist = normalize(result.string("artistName").orEmpty())
        val match = wanted.firstOrNull { (t, _) -> normalize(t).let { it.isNotEmpty() && (it == title || it in title || title in it) } } ?: return NO_MATCH
        if (result.string("syncedLyrics") == null && result.string("lyricsfile") == null) return NO_MATCH
        val duration = result.double("duration")
        val diff = if (duration != null && info.lengthMs > 0) abs(duration - info.lengthMs / 1000.0) else null
        if (diff != null && diff > MAX_DURATION_DIFF_S) return NO_MATCH
        var score = SYNCED
        if (result.bool("hasWordSync")) score += WORD_SYNCED
        val wantedArtist = normalize(match.second)
        if (wantedArtist.isNotEmpty() && (wantedArtist in artist || artist in wantedArtist) && artist.isNotEmpty()) score += ARTIST_MATCH
        if (normalize(match.first) == title) score += EXACT_TITLE
        score -= ((diff ?: UNKNOWN_DURATION_PENALTY_S) * DURATION_PENALTY).toInt()
        return score
    }

    private fun query(vararg params: Pair<String, String>): List<JsonObject> {
        if (params.any { it.second.isBlank() }) return emptyList()
        val search = params.joinToString("&") { (k, v) -> "$k=${encode(v)}" }
        return fetchJson("$API?$search").asJsonArray.map { it.asJsonObject }
    }

    private fun JsonObject.double(name: String): Double? =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble

    private fun JsonObject.bool(name: String): Boolean =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean == true
}

internal object LrcRed {
    private const val API = "https://lrc.red"
    private const val MAX_DURATION_DIFF_S = 8.0

    fun search(info: MediaInfo, title: String, artist: String, prefer: (Lyrics) -> Boolean): Lyrics? {
        val hits = fetchJson("$API/search.json?q=${encode("$artist $title".trim())}").asJsonObject.getAsJsonArray("hits") ?: return null
        val wanted = normalize(title)
        return hits.map { it.asJsonObject }
            .filter { hit -> normalize(hit.string("title").orEmpty()).let { it.isNotEmpty() && (wanted in it || it in wanted) } }
            .filter { hit ->
                val length = hit.string("duration")?.toDoubleOrNull()
                info.lengthMs <= 0 || length == null || abs(length - info.lengthMs / 1000.0) <= MAX_DURATION_DIFF_S
            }
            .asSequence()
            .map { hit ->
                val isrc = hit.string("isrc")?.takeIf { it.all(Char::isLetterOrDigit) } ?: return@map null
                runCatching { parseLyricsfile(fetchText("$API/s/$isrc.lyricsfile.yaml")) }.getOrNull()
            }
            .pick(prefer, NETWORK_PICKS)
    }
}

internal object KuGou {
    private const val SEARCH = "https://lyrics.kugou.com/search"
    private const val DOWNLOAD = "https://lyrics.kugou.com/download"
    private const val MAX_DURATION_DIFF_MS = 8000L

    fun search(info: MediaInfo, title: String, artist: String, prefer: (Lyrics) -> Boolean): Lyrics? {
        val keyword = if (artist.isBlank()) title else "$artist - $title"
        val duration = if (info.lengthMs > 0) "&duration=${info.lengthMs}" else ""
        val candidates = fetchJson("$SEARCH?ver=1&man=yes&client=pc&keyword=${encode(keyword)}$duration")
            .asJsonObject.getAsJsonArray("candidates") ?: return null
        val wanted = normalize(title)
        return candidates.map { it.asJsonObject }
            .filter { candidate -> normalize(candidate.string("song").orEmpty()).let { it.isNotEmpty() && (wanted in it || it in wanted) } }
            .filter { candidate ->
                val length = candidate.string("duration")?.toLongOrNull()
                info.lengthMs <= 0 || length == null || abs(length - info.lengthMs) <= MAX_DURATION_DIFF_MS
            }
            .asSequence()
            .map { candidate -> runCatching { download(candidate, title, artist) }.getOrNull() }
            .pick(prefer, NETWORK_PICKS)
    }

    private fun download(candidate: JsonObject, title: String, artist: String): Lyrics? {
        val id = candidate.string("id") ?: return null
        val key = candidate.string("accesskey") ?: return null
        val content = fetchJson("$DOWNLOAD?ver=1&client=pc&id=${encode(id)}&accesskey=${encode(key)}&fmt=krc&charset=utf8")
            .asJsonObject.string("content") ?: return null
        return parseKrc(decryptKrc(Base64.getDecoder().decode(content)), title, artist)
    }
}

private val KRC_KEY = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)

internal fun decryptKrc(raw: ByteArray): String {
    require(raw.size > 4 && String(raw, 0, 4, Charsets.US_ASCII) == "krc1") { "not a KRC file" }
    val data = ByteArray(raw.size - 4) { (raw[it + 4].toInt() xor KRC_KEY[it % KRC_KEY.size]).toByte() }
    return InflaterInputStream(data.inputStream()).use { it.readBytes() }.toString(Charsets.UTF_8)
}
