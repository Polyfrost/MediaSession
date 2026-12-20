package org.polyfrost.mediasession.internal.lyrics.format

import com.google.gson.JsonParser
import org.polyfrost.mediasession.cleanTitle
import org.polyfrost.mediasession.internal.lyrics.matching.normalize
import org.polyfrost.mediasession.lyrics.Lyrics
import java.lang.Character.UnicodeScript
import java.util.Base64

private val KRC_LINE = Regex("""^\[(\d{1,12}),(\d{1,12})](.*)$""")
private val KRC_WORD = Regex("""<(\d{1,12}),(\d{1,12}),\d+>((?:(?!<\d+,\d+,\d+>).)*)""")
private val KRC_LANGUAGE = Regex("""^\[language:(.*)]$""")
private val KRC_NOTICE = Regex("""^(?:TME享有|以下歌词翻译由)""")
private val SPACES = Regex("""\s+""")
private const val KRC_ROMANIZED = 0
private const val KRC_TRANSLATED = 1
private const val KRC_HEADER_LINES = 2

/** Parses KuGou KRC lyrics minus credit lines. With [title] and [artist], also drops KuGou's title header. Null if nothing is left. */
internal fun parseKrc(krc: String, title: String, artist: String): Lyrics? {
    val wantedTitle = normalize(cleanTitle(title))
    val wantedArtist = normalize(artist)
    val rows = krc.removePrefix(BOM).lineSequence().mapNotNull { KRC_LINE.matchEntire(it.trim()) }.map { match ->
        val start = match.groupValues[1].toLong()
        val words = KRC_WORD.findAll(match.groupValues[3]).map {
            val from = start + it.groupValues[1].toLong()
            RawWord(it.groupValues[3], from, from + it.groupValues[2].toLong())
        }.filter { it.text.isNotEmpty() }.toList()
        RawLine(start, start + match.groupValues[2].toLong(), words.joinToString("") { it.text }.trim(), words)
    }.toList()
    val scripts = krcScripts(krc)
    val romanized = alignScript(scripts[KRC_ROMANIZED].orEmpty(), rows)
    val translated = alignScript(scripts[KRC_TRANSLATED].orEmpty(), rows)
    val lines = rows.mapIndexedNotNull { i, row ->
        val flat = normalize(row.text)
        val header = i < KRC_HEADER_LINES && wantedTitle.isNotEmpty() && wantedTitle in flat &&
            (wantedArtist.isNotEmpty() && wantedArtist in flat || " - " in row.text)
        if (row.text.isEmpty() || header || isCredit(row.text)) return@mapIndexedNotNull null
        fun script(track: List<String>): String? = track.getOrNull(i)?.takeIf { it.isNotEmpty() && it != row.text && !KRC_NOTICE.containsMatchIn(it) }
        RawLine(row.startMs, row.endMs, row.text, row.words, script(romanized)?.takeIf(::isLatin), script(translated))
    }
    return buildLyrics(lines)
}

private fun krcScripts(krc: String): Map<Int, List<String>> = runCatching {
    val encoded = krc.removePrefix(BOM).lineSequence().firstNotNullOfOrNull { KRC_LANGUAGE.matchEntire(it.trim()) } ?: return emptyMap()
    val json = JsonParser.parseString(Base64.getDecoder().decode(encoded.groupValues[1].trim()).toString(Charsets.UTF_8))
    json.asJsonObject.getAsJsonArray("content").associate { track ->
        val content = track.asJsonObject
        content.get("type").asInt to content.getAsJsonArray("lyricContent").map { line ->
            line.asJsonArray.joinToString("") { if (it.isJsonPrimitive) it.asString else "" }.replace(SPACES, " ").trim()
        }
    }
}.getOrDefault(emptyMap())

private fun alignScript(script: List<String>, rows: List<RawLine>): List<String> {
    if (script.size == rows.size) return script
    if (script.size != rows.count { it.words.isNotEmpty() }) return emptyList()
    val remaining = script.iterator()
    return rows.map { if (it.words.isEmpty()) "" else remaining.next() }
}

private fun isLatin(text: String): Boolean = text.all { !it.isLetter() || UnicodeScript.of(it.code) == UnicodeScript.LATIN }
