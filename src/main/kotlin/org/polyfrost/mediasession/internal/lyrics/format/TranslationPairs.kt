package org.polyfrost.mediasession.internal.lyrics.format

import java.lang.Character.UnicodeScript

internal fun pairTranslations(sorted: List<RawLine>): List<RawLine> {
    val groups = ArrayList<MutableList<RawLine>>()
    for (line in sorted) {
        val group = groups.lastOrNull()?.takeIf { it[0].startMs == line.startMs } ?: ArrayList<RawLine>().also(groups::add)
        group.add(line)
    }
    val merged = groups.map { group ->
        if (group.size == 1) group else group.filter { it.text.isNotBlank() }.distinctBy { it.text }.ifEmpty { group.take(1) }
    }
    val shared = merged.filter { it.size > 1 }
    if (shared.count { scriptsDiffer(it[0].text, it[1].text) } * 2 < shared.size) return merged.flatten()
    return merged.map { group ->
        val line = group[0]
        val others = group.drop(1)
        val romanized = others.takeIf { it.size > 1 && scriptOf(line.text) != UnicodeScript.LATIN }?.firstOrNull { scriptOf(it.text) == UnicodeScript.LATIN }
        RawLine(
            line.startMs,
            group.mapNotNull { it.endMs }.maxOrNull(),
            line.text,
            line.words,
            line.romanized ?: romanized?.text,
            line.translated ?: others.firstOrNull { it !== romanized }?.text,
        )
    }
}

private fun scriptsDiffer(first: String, second: String): Boolean {
    val script = scriptOf(first) ?: return false
    return script != (scriptOf(second) ?: return false)
}

private fun scriptOf(text: String): UnicodeScript? {
    val scripts = text.filter { it.isLetter() }.map { UnicodeScript.of(it.code) }.filter { it != UnicodeScript.COMMON && it != UnicodeScript.INHERITED }
    return when {
        UnicodeScript.HIRAGANA in scripts || UnicodeScript.KATAKANA in scripts -> UnicodeScript.HIRAGANA
        UnicodeScript.HANGUL in scripts -> UnicodeScript.HANGUL
        UnicodeScript.HAN in scripts -> UnicodeScript.HAN
        else -> scripts.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }
}
