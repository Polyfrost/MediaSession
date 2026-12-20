package org.polyfrost.mediasession.internal.lyrics.format

import org.polyfrost.mediasession.internal.lyrics.matching.isForeignLetter
import org.polyfrost.mediasession.lyrics.Lyrics
import org.polyfrost.mediasession.lyrics.LyricsScript

private const val NATIVE_SHARE = 0.1
private const val KANA_SHARE = 0.75
private const val HANGUL_SHARE = 0.04
private const val PINYIN_SHARE = 0.08
private const val MIN_WORDS = 12
private val LATIN_WORD = Regex("""[a-zāīūēōâîûêô]+""")
private val ROMAJI = Regex(
    """(?:(?:[kstpgzdbhmnrywfj]|kk|ss|tt|pp|ch|tch|sh|ssh|ts|ky|gy|ny|hy|by|py|my|ry)?[aiueoāīūēōâîûêô]|n(?![aiueo]))+""",
)
private val ROMANIZED_HANGUL = Regex("""eo""")
private val PINYIN = Regex("""^zh[aeiou]|^x[iu]|^q[iu]""")

internal fun Lyrics.writing(): Writing {
    val text = lines.joinToString("\n") { it.text }
    val letters = text.count(Char::isLetter)
    if (letters == 0) return Writing.Latin
    if (text.count(Char::isForeignLetter) >= letters * NATIVE_SHARE) return Writing.Native
    val words = LATIN_WORD.findAll(text.lowercase()).map { it.value }.toList()
    if (words.size < MIN_WORDS) return Writing.Latin
    fun share(matches: (String) -> Boolean) = words.count(matches).toDouble() / words.size
    val transcribed = share(ROMAJI::matches) >= KANA_SHARE ||
        share(ROMANIZED_HANGUL::containsMatchIn) >= HANGUL_SHARE ||
        share(PINYIN::containsMatchIn) >= PINYIN_SHARE
    return if (transcribed) Writing.Transcribed else Writing.Latin
}

internal fun Lyrics.suits(script: LyricsScript): Boolean = when (script) {
    LyricsScript.Any -> true
    LyricsScript.Original -> writing() != Writing.Transcribed
    LyricsScript.Romanized -> writing() != Writing.Native || lines.any { it.romanized != null }
}
