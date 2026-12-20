package org.polyfrost.mediasession.internal.lyrics.format

import org.polyfrost.mediasession.lyrics.LyricLine
import org.polyfrost.mediasession.lyrics.LyricWord
import org.polyfrost.mediasession.lyrics.Lyrics

private const val LAST_LINE_MS = 5000L
private const val LAST_WORD_MS = 1000L

internal fun buildLyrics(raw: List<RawLine>): Lyrics? {
    val sorted = pairTranslations(raw.sortedBy { it.startMs })
    val pace = songPace(sorted)
    val out = ArrayList<LyricLine>()
    var next: Long? = null
    var multiWord = false
    var estimated = false
    for (i in sorted.indices.reversed()) {
        val line = sorted[i]
        if (i < sorted.lastIndex && sorted[i + 1].startMs > line.startMs) next = sorted[i + 1].startMs
        if (line.text.isBlank()) continue
        val end = lineEnd(line, next)
        val timed = timedWords(line.words, line.startMs, end).takeUnless { it.size == 1 && it[0].text.any(Char::isWhitespace) }.orEmpty()
        if (timed.size > 1) multiWord = true
        if (timed.isEmpty()) estimated = true
        val words = timed.ifEmpty { timedWords(estimatedWords(line.text, line.startMs, end, pace), line.startMs, end) }
        out.add(LyricLine(line.startMs, end, words, line.romanized, line.translated))
    }
    if (out.isEmpty()) return null
    return Lyrics(out.asReversed().toList(), wordSynced = multiWord || !estimated)
}

private fun lineEnd(line: RawLine, next: Long?): Long {
    val end = line.endMs?.takeIf { it > line.startMs }
    return when {
        end != null -> maxOf(end, line.words.maxOfOrNull { it.endMs ?: it.startMs } ?: end)
        next != null -> next
        else -> maxOf(line.startMs + LAST_LINE_MS, line.words.maxOfOrNull { it.endMs ?: (it.startMs + LAST_WORD_MS) } ?: 0L)
    }.coerceAtMost(next ?: Long.MAX_VALUE)
}

private fun timedWords(words: List<RawWord>, lineStart: Long, lineEnd: Long): List<LyricWord> {
    val starts = LongArray(words.size) { words[it].startMs.coerceIn(lineStart, lineEnd) }
    for (i in starts.size - 2 downTo 0) starts[i] = minOf(starts[i], starts[i + 1])
    val out = ArrayList<LyricWord>()
    var lead = ""
    for ((i, word) in words.withIndex()) {
        val next = starts.getOrElse(i + 1) { lineEnd }
        val last = out.lastOrNull()
        when {
            next > starts[i] && word.text.isNotBlank() -> {
                val end = word.endMs?.takeIf { it > starts[i] }?.coerceAtMost(next) ?: next
                out.add(LyricWord(if (last == null) (lead + word.text).trimStart() else word.text, starts[i], end))
            }
            last == null -> lead += word.text
            else -> out[out.lastIndex] = last.copy(text = last.text + word.text)
        }
    }
    out.lastOrNull()?.let { out[out.lastIndex] = it.copy(text = it.text.trimEnd()) }
    return out
}
