package org.polyfrost.mediasession.internal.lyrics.matching

import org.polyfrost.mediasession.cleanTitle
import java.text.Normalizer

private val WORD = Regex("""[^\s\-–—/|,.()\[\]]+""")
private const val MIN_ALIAS = 3
private val NAME_SEPARATOR = Regex("""\s+[-–—/|]\s+""")
internal val DASH = Regex("""\s+[-–—]\s+""")
private val BRACKETS = Regex("""\s*[(\[{【]([^)\]}】]*)[)\]}】]""")
private val OPEN_BRACKET = Regex("""\s*[(\[{【][^)\]}】]*$""")
private val INLINE_FEAT = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE)
private val GUEST = Regex("""(?:feat\.?|ft\.?|featuring|with)\s+([^)\]]+)""", RegexOption.IGNORE_CASE)

internal class ParsedTitle(
    val full: String,
    val forms: Set<String>,
    val words: List<String>,
    val versions: Set<Version>,
    val remixer: String,
    val guests: List<String>,
)

internal fun versionsOf(segment: String): List<Version> = Version.values().filter { it.regex.containsMatchIn(segment) }

internal fun parseTitle(raw: String, artist: String = ""): ParsedTitle {
    val folded = Normalizer.normalize(raw, Normalizer.Form.NFKC)
    val guests = GUEST.findAll(folded).flatMap { splitArtists(it.groupValues[1]) }.toList()
    val versions = LinkedHashSet<Version>()
    var remixer = ""
    var title = cleanTitle(folded)

    fun take(segment: String, rest: String): Boolean {
        val found = versionsOf(segment)
        if (found.isEmpty() || rest.isBlank()) return false
        versions += found
        if (Version.Remix in found || Version.Cover in found) {
            remixer = normalize(found.fold(segment) { text, version -> text.replace(version.regex, "") })
        }
        return true
    }

    for (match in BRACKETS.findAll(title).toList().asReversed()) {
        val rest = title.removeRange(match.range)
        if (take(match.groupValues[1].trim(), rest)) title = rest.trim()
    }
    while (true) {
        val dash = DASH.findAll(title).lastOrNull() ?: break
        if (!take(title.substring(dash.range.last + 1).trim(), title.substring(0, dash.range.first))) break
        title = title.substring(0, dash.range.first).trim()
    }
    for (version in Version.values().filter { it.inline }) {
        val match = version.regex.find(title) ?: continue
        if (match.range.first == 0) continue
        versions += version
        title = title.substring(0, match.range.first).trim()
    }
    title = title.replace(INLINE_FEAT, "").trim().ifEmpty { folded }
    if (artist.isNotBlank()) splitByArtist(title, artist)?.let { title = it.first }

    val full = titleKey(title)
    val forms = linkedSetOf(full)
    val short = shortTitle(title)
    forms += titleKey(short)
    for (match in BRACKETS.findAll(title)) normalize(match.groupValues[1]).takeIf { it.length >= MIN_ALIAS }?.let(forms::add)
    return ParsedTitle(full, forms, WORD.findAll(title).map { normalize(it.value) }.filter { it.isNotEmpty() }.toList(), versions, remixer, guests)
}

internal fun shortTitle(title: String): String {
    val bare = title.replace(BRACKETS, "").replace(OPEN_BRACKET, "").trim().ifEmpty { title }
    return DASH.split(bare, 2).first().trim().ifEmpty { bare }
}

internal fun splitByArtist(title: String, artist: String): Pair<String, String>? {
    for (separator in NAME_SEPARATOR.findAll(title)) {
        val left = title.substring(0, separator.range.first).trim()
        val right = title.substring(separator.range.last + 1).trim()
        if (left.isEmpty() || right.isEmpty()) continue
        if (namesArtist(left, artist)) return right to left
        if (namesArtist(right, artist)) return left to right
    }
    return null
}

internal fun namesArtist(side: String, artist: String): Boolean {
    val wanted = artistKey(artist)
    return artistKey(side) == wanted || splitArtists(side).any { artistKey(it) == wanted } ||
        splitArtists(artist).map(::artistKey).let { members -> splitArtists(side).all { artistKey(it) in members } }
}
