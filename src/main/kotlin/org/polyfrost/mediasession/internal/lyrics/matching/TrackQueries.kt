package org.polyfrost.mediasession.internal.lyrics.matching

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.cleanTitle
import java.text.Normalizer

private const val ALBUM_SEPARATOR = " — "
private val CHANNEL_SUFFIX = Regex("""\s*(?:-\s*topic|\bofficial|vevo)$""", RegexOption.IGNORE_CASE)
private val CAMEL_HUMP = Regex("""(?<=\p{Ll})(?=\p{Lu})""")
private val UNKNOWN_ARTIST = Regex("""[<\[(]?\s*(?:unknown(?:\sartist)?|various(?:\sartists)?|n/?a)\s*[>\])]?""", RegexOption.IGNORE_CASE)
private val UPLOADER = Regex(
    """\b(?:lyrics?|channel|records|recordings|music|nation|sounds?|playlists?|uploads?|videos?|tv|hd|hq|nightcore|karaoke|radio|mix(?:es)?)\b""",
    RegexOption.IGNORE_CASE,
)
private val FILE_NAME = Regex("""(?:\d{1,3}[\s.-]+)?(.+)\.(?:mp3|flac|m4a|ogg|opus|wav|aac|wma|mp4|mkv|webm)""", RegexOption.IGNORE_CASE)
private val QUOTED_TITLE = Regex("""^(.*?)\s*[「『](.+?)[」』]""")
private val CLEAN_TITLE = Regex("""(?i)\b(?:clean|edited|radio edit)\b""")

internal fun trackQuery(info: MediaInfo): TrackQuery? {
    val raw = Normalizer.normalize(info.title, Normalizer.Form.NFKC).trim()
    if (raw.isEmpty()) return null
    val file = FILE_NAME.matchEntire(raw)?.groupValues?.get(1)
    val clean = cleanTitle(file ?: raw)
    val field = info.artist.trim()
    val credited = field.substringBefore(ALBUM_SEPARATOR)
    val artist = credited.replace(CHANNEL_SUFFIX, "").trim()
        .let { if (credited.endsWith("vevo", ignoreCase = true)) it.replace(CAMEL_HUMP, " ") else it }
        .takeUnless { UNKNOWN_ARTIST.matches(it) }.orEmpty()
    val uploader = UPLOADER.containsMatchIn(artist) && splitArtists(artist).size == 1
    val album = info.album.ifBlank { field.substringAfter(ALBUM_SEPARATOR, "") }

    val names = LinkedHashSet<Pair<String, String>>()
    val quoted = QUOTED_TITLE.find(clean)?.destructured
    val split = artist.takeIf { it.isNotEmpty() }?.let { splitByArtist(clean, it) }
    val title = quoted?.let { (before, inside) -> inside.takeIf { before.isBlank() || artist.isNotEmpty() && namesArtist(before, artist) } }
        ?: split?.first
        ?: clean
    val halves = DASH.split(clean, 2).map { it.trim() }
        .takeIf { it.size == 2 && title == clean && it.all(String::isNotEmpty) && versionsOf(it[1]).isEmpty() }
    val swapped = quoted?.takeIf { title == clean }?.let { (before, inside) -> inside to before } ?: halves?.let { (left, right) -> right to left }

    if (swapped != null && (artist.isEmpty() || uploader)) names += swapped
    if (artist.isNotEmpty()) {
        names += title to artist
        if (split != null && !split.second.equals(artist, ignoreCase = true)) names += title to split.second
        names += shortTitle(title) to artist
        splitArtists(artist).firstOrNull()?.let { names += shortTitle(title) to it }
    }
    if (swapped != null) names += swapped
    if (swapped == null && (artist.isEmpty() || uploader)) names += title to ""
    return TrackQuery(
        names = names.filter { it.first.isNotBlank() }.map { (name, by) -> TrackName(name, by) },
        album = album,
        lengthMs = info.lengthMs,
        clean = CLEAN_TITLE.containsMatchIn(info.title),
    )
}
