package org.polyfrost.mediasession

import com.google.gson.JsonParser
import org.polyfrost.mediasession.internal.lyrics.KuGou
import org.polyfrost.mediasession.internal.lyrics.LrcRed
import org.polyfrost.mediasession.internal.lyrics.Lrclib
import org.polyfrost.mediasession.internal.lyrics.RawLine
import org.polyfrost.mediasession.internal.lyrics.RawWord
import org.polyfrost.mediasession.internal.lyrics.build
import org.polyfrost.mediasession.internal.lyrics.normalize
import java.util.concurrent.Executors

/** A timed word or syllable. [text] keeps its trailing space so words join into [LyricLine.text]. */
data class LyricWord(val text: String, val startMs: Long, val endMs: Long)

/** A lyric line. Times are milliseconds from track start. */
data class LyricLine(val startMs: Long, val endMs: Long, val words: List<LyricWord>) {
    val text: String = words.joinToString("") { it.text }
}

/**
 * Synced lyrics for one track.
 *
 * @property wordSynced Whether the source timed each word. If not, word times are estimated from syllables.
 * @property source One of [PROVIDERS], or empty for lyrics you parsed.
 */
class Lyrics(val lines: List<LyricLine>, val wordSynced: Boolean, val source: String = "") {
    /** A copy tagged with [source]. */
    fun from(source: String): Lyrics = Lyrics(lines, wordSynced, source)

    /** Index into [lines] of the line playing at [positionMs], or -1 before the first line. */
    fun lineAt(positionMs: Long): Int = lines.indexOfLast { it.startMs <= positionMs }

    /** Whether any line contains common profanity. */
    val explicit: Boolean by lazy { lines.any { PROFANITY.containsMatchIn(it.text) } }
}

private val PROFANITY = Regex("""(?i)fuck|shit|bitch|nigg|pussy|cunt|whore""")
private val CLEAN_TITLE = Regex("""(?i)\b(?:clean|edited|radio edit)\b""")

/** Whether [title] says clean, edited or radio edit. */
fun wantsClean(title: String): Boolean = CLEAN_TITLE.containsMatchIn(title)

/** Provider names for [LyricsService.providers]. */
const val LRC_RED = "lrc.red"
const val LRCLIB = "lrclib.net"
const val KUGOU = "KuGou"
val PROVIDERS = arrayOf(LRC_RED, LRCLIB, KUGOU)

/** Fetches synced lyrics in the background. */
object LyricsService {
    private val TOPIC_SUFFIX = Regex("""(?i)\s*(?:-\s*topic|vevo)$""")
    private val DASHED_TITLE = Regex("""(.+?)\s+[-–—]\s+(.+)""")
    private const val RETRY_MS = 30_000L

    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "MediaSession Lyrics").apply { isDaemon = true }
    }

    /** User-Agent header sent to lyrics providers. */
    @Volatile
    @JvmStatic
    var userAgent = "MediaSession"

    @Volatile
    private var key: String? = null

    @Volatile
    private var retryAt = Long.MAX_VALUE

    /** Lyrics for the track last passed to [lyricsFor]. Null while loading or when none were found. */
    @Volatile
    @JvmStatic
    var current: Lyrics? = null
        private set

    /**
     * Lyrics for [info] if loaded, otherwise null while a lookup runs. Cheap enough to call every tick.
     * Network failures retry after 30 seconds. Null clears [current].
     */
    @JvmStatic
    fun lyricsFor(info: MediaInfo?): Lyrics? {
        val next = info?.let { "${it.title}\u0000${it.artist}\u0000${it.lengthMs}" }
        synchronized(LyricsService) {
            if (next == key && (current != null || System.currentTimeMillis() < retryAt)) return current
            key = next
            current = null
            retryAt = Long.MAX_VALUE
        }
        if (info != null) executor.execute {
            val (found, failed) = runCatching { search(info) { key == next } }.getOrDefault(null to true)
            synchronized(LyricsService) {
                if (key != next) return@execute
                current = found
                if (found == null && failed) retryAt = System.currentTimeMillis() + RETRY_MS
            }
        }
        return null
    }

    /** Providers to query, in order. Changing it starts a new lookup on the next [lyricsFor]. */
    @Volatile
    @JvmStatic
    var providers: List<String> = PROVIDERS.toList()
        set(value) {
            if (value == field) return
            field = value
            synchronized(LyricsService) {
                key = null
                current = null
            }
        }

    private fun search(info: MediaInfo, stillWanted: () -> Boolean): Pair<Lyrics?, Boolean> {
        val wanted = wantedTracks(info)
        if (wanted.isEmpty()) return null to false
        val (title, artist) = wanted.firstOrNull { it.second != wanted.first().second } ?: wanted.first()
        val clean = wantsClean(info.title)
        val prefer = { lyrics: Lyrics -> if (clean) !lyrics.explicit else lyrics.explicit || lyrics.wordSynced }
        fun rank(lyrics: Lyrics) = (if (prefer(lyrics)) 2 else 0) + (if (lyrics.wordSynced) 1 else 0)
        var best: Lyrics? = null
        var failed = false
        for (source in providers) {
            if (!stillWanted()) return null to false
            val found = runCatching {
                when (source) {
                    LRC_RED -> LrcRed.search(info, title, artist, prefer)
                    LRCLIB -> Lrclib.search(info, wanted, prefer)
                    KUGOU -> KuGou.search(info, title, artist, prefer)
                    else -> null
                }
            }.onFailure { failed = true }.getOrNull()?.from(source) ?: continue
            if (rank(found) == 3) return found to failed
            if (best == null || rank(found) > rank(best)) best = found
        }
        return best to failed
    }

    private fun wantedTracks(info: MediaInfo): List<Pair<String, String>> {
        val artist = info.artist.split(", ", " & ", " x ", " feat. ", " ft. ").first()
            .replace(TOPIC_SUFFIX, "").trim()
        val clean = cleanTitle(info.title)
        val out = linkedSetOf(clean to artist, info.title to artist)
        DASHED_TITLE.matchEntire(clean)?.let { out.add(it.groupValues[2].trim() to it.groupValues[1].trim()) }
        return out.filter { it.first.isNotBlank() }
    }
}

private val KRC_LINE = Regex("""^\[(\d+),(\d+)](.*)$""")
private val KRC_WORD = Regex("""<(\d+),(\d+),\d+>([^<]*)""")
private val CREDIT = Regex(
    """^\s*(?:作?词|作?曲|编曲|制作人?|混音|母带|和声|录音|监制|出品|发行|lyrics|lyricist|composer|composed|written|produced|producer|arranged|arranger|mixed|mastered)(?:\s*by)?\s*[:：]""",
    RegexOption.IGNORE_CASE,
)
private const val KRC_HEADER_LINES = 2

/** Parses KuGou KRC lyrics minus credit lines. With [title] and [artist], also drops KuGou's title header. Null if nothing is left. */
fun parseKrc(krc: String, title: String = "", artist: String = ""): Lyrics? {
    val wantedTitle = normalize(cleanTitle(title))
    val wantedArtist = normalize(artist)
    var index = 0
    val lines = krc.lineSequence().mapNotNull { line ->
        val match = KRC_LINE.matchEntire(line.trim()) ?: return@mapNotNull null
        val start = match.groupValues[1].toLong()
        val words = KRC_WORD.findAll(match.groupValues[3]).map {
            val from = start + it.groupValues[1].toLong()
            RawWord(it.groupValues[3], from, from + it.groupValues[2].toLong())
        }.filter { it.text.isNotEmpty() }.toList()
        val text = words.joinToString("") { it.text }.trim()
        val flat = normalize(text)
        val header = index++ < KRC_HEADER_LINES && wantedTitle.isNotEmpty() && wantedTitle in flat && (wantedArtist.isEmpty() || wantedArtist in flat || " - " in text)
        if (text.isEmpty() || header || CREDIT.containsMatchIn(text)) null
        else RawLine(start, start + match.groupValues[2].toLong(), text, words)
    }.toList()
    return build(lines)
}

private const val TITLE_NOISE =
    """remaster(?:ed)?|official|music|video|audio|lyrics?|visuali[sz]er|live|mono|stereo|version|radio|edit(?:ed)?|deluxe|bonus|explicit|clean|hd|hq|4k|mv|anniversary|edition|\d{4}"""
private const val ALL_NOISE = """(?:$TITLE_NOISE)(?:[\s,&/]+(?:$TITLE_NOISE))*"""
private const val FEAT = """(?:feat\.?|ft\.?|featuring)\s"""
private val BRACKETED_NOISE = Regex("""\s*[(\[]\s*(?:$ALL_NOISE|$FEAT[^)\]]*)\s*[)\]]""", RegexOption.IGNORE_CASE)
private val DASHED_NOISE = Regex("""\s+[-–—]\s+(?:$ALL_NOISE|$FEAT[^-–—]*)\s*$""", RegexOption.IGNORE_CASE)

/** Strips tags like `(Official Video)`, `[Remastered 2011]`, `- Radio Edit` and featured artists from [title]. Returns [title] if nothing would remain. */
fun cleanTitle(title: String): String =
    title.replace(BRACKETED_NOISE, "").replace(DASHED_NOISE, "").trim().ifEmpty { title }

private val LRC_TIME = Regex("""\[(\d+):(\d+(?:\.\d+)?)]""")
private val LRC_WORD_TIME = Regex("""<(\d+):(\d+(?:\.\d+)?)>""")
private val YAML_ENTRY = Regex("""^( *)(- )?([a-z_]+):(?: (.*))?$""")

private fun MatchResult.ms(): Long = groupValues[1].toLong() * 60_000L + (groupValues[2].toDouble() * 1000).toLong()

/** Parses LRC lyrics, including enhanced `<mm:ss.xx>` word timing. Returns null when no line has text. */
fun parseLrc(lrc: String): Lyrics? = build(lrc.lineSequence().flatMap { line ->
    val times = LRC_TIME.findAll(line).toList()
    val body = line.substring(times.lastOrNull()?.range?.last?.plus(1) ?: return@flatMap emptySequence())
    val tags = LRC_WORD_TIME.findAll(body).toList()
    val words = tags.mapIndexedNotNull { i, tag ->
        val text = body.substring(tag.range.last + 1, tags.getOrNull(i + 1)?.range?.first ?: body.length)
        if (text.isBlank()) null else RawWord(text.trimStart(), tag.ms())
    }
    val text = if (tags.isEmpty()) body.trim() else words.joinToString("") { it.text }.trim()
    val end = tags.lastOrNull()?.takeIf { body.substring(it.range.last + 1).isBlank() }?.ms()
    times.asSequence().map { RawLine(it.ms(), end, text, words) }
}.toList())

/** Parses the `lines` section of a Lyricsfile YAML document. Returns null when no line has text. */
fun parseLyricsfile(yaml: String): Lyrics? {
    val lines = ArrayList<RawLine>()
    var inLines = false
    var lineText = ""
    var lineStart = -1L
    var lineEnd: Long? = null
    var words = ArrayList<RawWord>()
    var wordText: String? = null

    fun flushLine() {
        if (lineStart >= 0) lines.add(RawLine(lineStart, lineEnd, lineText, words))
        lineText = ""
        lineStart = -1L
        lineEnd = null
        words = ArrayList()
    }

    var lineDepth = -1
    for (raw in yaml.lineSequence()) {
        val match = YAML_ENTRY.matchEntire(raw) ?: continue
        val (indent, dash, key, value) = match.destructured
        val depth = indent.length + dash.length
        if (depth == 0) {
            if (inLines) break
            inLines = key == "lines"
            continue
        }
        if (!inLines) continue
        if (lineDepth < 0 && key == "text") lineDepth = depth
        val word = depth > lineDepth
        when {
            key == "text" && !word -> {
                flushLine()
                lineText = unquote(value)
            }
            key == "start_ms" && !word -> lineStart = value.toLongOrNull() ?: continue
            key == "end_ms" && !word -> lineEnd = value.toLongOrNull()
            key == "text" -> wordText = unquote(value)
            key == "start_ms" -> {
                val start = value.toLongOrNull() ?: continue
                words.add(RawWord(wordText ?: continue, start))
                wordText = null
            }
            key == "end_ms" -> {
                val last = words.lastOrNull() ?: continue
                words[words.lastIndex] = RawWord(last.text, last.startMs, value.toLongOrNull())
            }
        }
    }
    flushLine()
    return build(lines)
}

private fun unquote(value: String): String = when {
    value.length >= 2 && value.startsWith('\'') && value.endsWith('\'') -> value.substring(1, value.length - 1).replace("''", "'")
    value.length >= 2 && value.startsWith('"') && value.endsWith('"') -> runCatching { JsonParser.parseString(value).asString }.getOrDefault(value)
    else -> value
}