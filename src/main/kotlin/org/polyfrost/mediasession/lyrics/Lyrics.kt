package org.polyfrost.mediasession.lyrics

private val PROFANITY = Regex("""(?i)fuck|shit|bitch|nigg|pussy|cunt|whore""")

/**
 * Synced lyrics for one track.
 *
 * @property wordSynced Whether the source timed each word. If not, word times are estimated from syllables.
 * @property source One of [LyricsProviders], or empty for lyrics you parsed.
 */
class Lyrics(val lines: List<LyricLine>, val wordSynced: Boolean, val source: String = "") {
    internal fun from(source: String): Lyrics = Lyrics(lines, wordSynced, source)

    /** Index into [lines] of the line playing at [positionMs], or -1 before the first line. */
    fun lineAt(positionMs: Long): Int {
        if (!ordered) return lines.indexOfLast { it.startMs <= positionMs }
        var low = 0
        var high = lines.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (lines[middle].startMs <= positionMs) low = middle + 1 else high = middle
        }
        return low - 1
    }

    private val ordered: Boolean = (1 until lines.size).all { lines[it - 1].startMs <= lines[it].startMs }

    internal val explicit: Boolean by lazy { lines.any { PROFANITY.containsMatchIn(it.text) } }
}
