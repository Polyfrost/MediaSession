package org.polyfrost.mediasession.lyrics

import org.polyfrost.mediasession.internal.lyrics.format.BOM
import org.polyfrost.mediasession.internal.lyrics.format.RawLine
import org.polyfrost.mediasession.internal.lyrics.format.RawWord
import org.polyfrost.mediasession.internal.lyrics.format.buildLyrics
import kotlin.math.abs

private val LRC_TIMES = Regex("""(?:\[\d{1,6}:\d{1,3}(?:[.:]\d+)?]\s*)+""")
private val LRC_TIME = Regex("""[<\[](\d{1,6}):(\d{1,3})(?:[.:](\d+))?[>\]]""")
private val LRC_OFFSET = Regex("""(?im)^\s*\[offset:\s*([+-]?\d{1,9})\s*]""")

private fun MatchResult.ms(): Long =
    groupValues[1].toLong() * 60_000L + groupValues[2].toLong() * 1000L + groupValues[3].take(3).padEnd(3, '0').toLong()

/** Parses LRC lyrics, including enhanced `<mm:ss.xx>` word timing. Returns null when no line has text. */
fun parseLrc(lrc: String): Lyrics? {
    val text = lrc.removePrefix(BOM)
    val offset = LRC_OFFSET.find(text)?.groupValues?.get(1)?.toLong() ?: 0L
    return buildLyrics(text.lineSequence().flatMap { lrcLines(it, offset) }.toList())
}

private fun lrcLines(line: String, offset: Long): List<RawLine> {
    val head = LRC_TIMES.find(line) ?: return emptyList()
    val times = LRC_TIME.findAll(head.value).map { it.ms() - offset }.distinct().toList()
    val body = line.substring(head.range.last + 1)
    val tags = LRC_TIME.findAll(body).toList()
    if (tags.isEmpty()) return times.map { RawLine(it, null, body.trim(), emptyList()) }
    val words = ArrayList<RawWord>()
    fun add(text: String, at: Long) {
        val last = words.lastOrNull()
        if (last != null && (text.isBlank() || text[0].isWhitespace())) {
            val space = if (text.isEmpty() || last.text.last().isWhitespace()) "" else " "
            words[words.lastIndex] = RawWord(last.text + space, last.startMs, at)
        }
        if (text.isNotBlank()) words.add(RawWord(text.trimStart(), at))
    }
    val first = body.substring(0, tags[0].range.first)
    val firstTag = tags[0].ms() - offset
    val base = times.minByOrNull { abs(it - firstTag) } ?: return emptyList()
    if (first.isNotBlank()) add(first, base)
    for ((i, tag) in tags.withIndex()) {
        add(body.substring(tag.range.last + 1, tags.getOrNull(i + 1)?.range?.first ?: body.length), tag.ms() - offset)
    }
    val end = tags.last().takeIf { body.substring(it.range.last + 1).isBlank() }?.let { it.ms() - offset }
    val text = words.joinToString("") { it.text }.trim()
    return times.map { time ->
        val shift = time - base
        RawLine(time, end?.plus(shift), text, words.map { RawWord(it.text, it.startMs + shift, it.endMs?.plus(shift)) })
    }
}
