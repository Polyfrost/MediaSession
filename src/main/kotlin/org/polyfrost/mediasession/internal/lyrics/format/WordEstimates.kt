package org.polyfrost.mediasession.internal.lyrics.format

private const val DEFAULT_BEAT_MS = 260.0
private const val MIN_BEAT_MS = 110.0
private const val MAX_BEAT_MS = 650.0
private const val PACE_PERCENTILE = 0.3
private const val SLACK_SUNG = 0.35
private const val MAX_SUNG_FRACTION = 0.92
private const val COMMA_PAUSE = 0.8
private const val STOP_PAUSE = 1.3
private const val FINAL_HOLD = 1.0
private val VOWEL_GROUP = Regex("""[aeiouyàáâãäåæèéêëìíîïòóôõöøœùúûüý]+""")
private val WORD_SPLIT = Regex("""\S+\s*""")

private class Beat(val text: String, val length: Double, val pauseAfter: Double)

internal fun syllables(word: String): Int {
    val letters = word.filter { it.isLetterOrDigit() }.lowercase()
    if (letters.isEmpty()) return 1
    val latin = letters.filter { it.isLetter() && it.code < 0x250 }
    if (latin.isEmpty()) return letters.length
    var count = VOWEL_GROUP.findAll(latin).count()
    if (latin.length > 2 && latin.endsWith('e') && !latin.endsWith("le") && count > 1) count--
    return count.coerceAtLeast(1) + letters.count { it.isDigit() }
}

private fun beats(text: String): List<Beat> {
    val pieces = WORD_SPLIT.findAll(text).map { it.value }.toList()
    return pieces.mapIndexed { i, piece ->
        val bare = piece.trimEnd()
        val last = i == pieces.lastIndex
        val pause = when {
            last -> 0.0
            bare.last() in ",;:-–—" -> COMMA_PAUSE
            bare.last() in ".!?…" -> STOP_PAUSE
            else -> 0.0
        }
        Beat(piece, syllables(bare) + if (last) FINAL_HOLD else 0.0, pause)
    }
}

private fun List<Beat>.units(): Double = sumOf { it.length + it.pauseAfter }.coerceAtLeast(1.0)

internal fun songPace(lines: List<RawLine>): Double {
    val rates = lines.zipWithNext { line, next ->
        if (line.words.isNotEmpty() || line.text.isBlank()) null else (next.startMs - line.startMs) / beats(line.text).units()
    }.filterNotNull().filter { it > 0.0 }.sorted()
    if (rates.isEmpty()) return DEFAULT_BEAT_MS
    return rates[(rates.size * PACE_PERCENTILE).toInt().coerceAtMost(rates.lastIndex)].coerceIn(MIN_BEAT_MS, MAX_BEAT_MS)
}

internal fun estimatedWords(text: String, start: Long, end: Long, pace: Double): List<RawWord> {
    val beats = beats(text)
    val units = beats.units()
    val span = (end - start).toDouble().coerceAtLeast(1.0)
    val natural = units * pace
    val sung = minOf(span * MAX_SUNG_FRACTION, natural + (span - natural).coerceAtLeast(0.0) * SLACK_SUNG).coerceAtLeast(1.0)
    val unit = sung / units
    var at = start.toDouble()
    return beats.map { beat ->
        val from = at.toLong()
        at += beat.length * unit
        val word = RawWord(beat.text, from, at.toLong())
        at += beat.pauseAfter * unit
        word
    }
}
