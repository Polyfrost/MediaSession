package org.polyfrost.mediasession.internal.lyrics.format

import org.polyfrost.mediasession.lyrics.Lyrics

private val YRC_LINE = Regex("""^\[(\d{1,12}),(\d{1,12})](.*)$""")
private val YRC_WORD = Regex("""\((\d{1,12}),(\d{1,12}),\d+\)""")

internal fun parseYrc(yrc: String, title: String): Lyrics? {
    val lines = yrc.lineSequence().mapNotNull { YRC_LINE.matchEntire(it.trim()) }.map { line ->
        val (start, length, body) = line.destructured
        val tags = YRC_WORD.findAll(body).toList()
        val words = tags.mapIndexed { i, tag ->
            val from = tag.groupValues[1].toLong()
            val text = body.substring(tag.range.last + 1, tags.getOrNull(i + 1)?.range?.first ?: body.length)
            RawWord(text, from, from + tag.groupValues[2].toLong())
        }.filter { it.text.isNotEmpty() }
        RawLine(start.toLong(), start.toLong() + length.toLong(), words.joinToString("") { it.text }.trim(), words)
    }.toList()
    return buildLyrics(withoutCredits(lines, title) { it.text })
}
