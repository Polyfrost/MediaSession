package org.polyfrost.mediasession.internal.lyrics.matching

import java.text.Normalizer

private val ACCENTS = Regex("""[\u0300-\u036f]""")
private val LETTER_FOLDS = mapOf(
    'ø' to "o", 'ł' to "l", 'đ' to "d", 'ð' to "d", 'þ' to "th", 'ß' to "ss", 'æ' to "ae", 'œ' to "oe", 'ı' to "i",
    '$' to "s", '&' to "and", '+' to "and",
)
private val LEADING_THE = Regex("""^the\s+(?=\S)""", RegexOption.IGNORE_CASE)
private val ARTIST_SEPARATOR = Regex(
    """\s*[,;/、•·|~+&×]\s*|\s+(?:x|vs\.?|and|with|feat\.?|ft\.?|featuring|[-–—])\s+""",
    RegexOption.IGNORE_CASE,
)
private val INNER_BANG = Regex("""(?<=\p{L})!(?=\p{L})""")

internal fun normalize(text: String): String {
    val bare = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(ACCENTS, "")
    val folded = Normalizer.normalize(bare, Normalizer.Form.NFC).lowercase().replace(INNER_BANG, "i")
    return buildString(folded.length) {
        for (char in folded) {
            val fold = LETTER_FOLDS[char]
            if (fold != null) append(fold) else if (char.isLetterOrDigit()) append(char)
        }
    }
}

internal fun titleKey(text: String): String = normalize(text).ifEmpty { text.lowercase().filterNot(Char::isWhitespace) }

internal fun artistKey(text: String): String = titleKey(text.trim().replace(LEADING_THE, ""))

internal fun splitArtists(artist: String): List<String> =
    Normalizer.normalize(artist, Normalizer.Form.NFKC).split(ARTIST_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }

internal fun Char.isForeignLetter(): Boolean = isLetter() && Character.UnicodeScript.of(code) != Character.UnicodeScript.LATIN
