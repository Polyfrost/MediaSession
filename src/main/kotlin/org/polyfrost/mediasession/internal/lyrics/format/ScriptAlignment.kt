package org.polyfrost.mediasession.internal.lyrics.format

import org.polyfrost.mediasession.lyrics.Lyrics
import kotlin.math.abs

private const val SCRIPT_TOLERANCE_MS = 200L

internal fun Lyrics.withScripts(romanized: Lyrics?, translated: Lyrics?): Lyrics {
    if (romanized == null && translated == null) return this
    return Lyrics(
        lines.mapIndexed { i, line ->
            line.copy(
                romanized = matching(i, romanized) ?: line.romanized,
                translated = matching(i, translated) ?: line.translated,
            )
        },
        wordSynced,
        source,
    )
}

private fun Lyrics.matching(index: Int, script: Lyrics?): String? {
    val line = lines[index]
    val found = script?.lines?.getOrNull(script.nearest(line.startMs)) ?: return null
    if (abs(found.startMs - line.startMs) > SCRIPT_TOLERANCE_MS || nearest(found.startMs) != index) return null
    return found.text.trim().takeIf { it.isNotEmpty() && it != line.text }
}

private fun Lyrics.nearest(timeMs: Long): Int {
    val before = lineAt(timeMs)
    val after = lines.getOrNull(before + 1) ?: return before
    return if (before < 0 || after.startMs - timeMs < timeMs - lines[before].startMs) before + 1 else before
}
