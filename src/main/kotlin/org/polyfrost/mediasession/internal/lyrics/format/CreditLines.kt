package org.polyfrost.mediasession.internal.lyrics.format

import org.polyfrost.mediasession.internal.lyrics.matching.normalize

private val CREDIT = Regex(
    """^\s*(?:作?[词詞]|作?曲|原唱|[编編]曲|[制製]作人?|混音|母带|和声|录音|监制|出品|发行|lyrics|lyricist|composer|composed|written|produced|producer|arranged|arranger|mixed|mastered)(?:\s*by)?\s*[:：]""",
    RegexOption.IGNORE_CASE,
)
private val LEADING_ROLE = Regex("""^\s*(?=[^:：]*\p{IsHan})[^:：]{2,12}\s?[:：]|^\s*(?:artist|title|album|song)\s*[:：]""", RegexOption.IGNORE_CASE)
private val PLACEHOLDER = Regex("""暂无歌词|纯音乐""")

internal fun isCredit(text: String): Boolean = CREDIT.containsMatchIn(text)

internal fun <T> withoutCredits(lines: List<T>, title: String, text: (T) -> String): List<T> {
    var leading = true
    return lines.filter { line ->
        val body = text(line)
        val header = leading && (LEADING_ROLE.containsMatchIn(body) || " - " in body && title.isNotEmpty() && title in normalize(body))
        val credit = header || isCredit(body) || PLACEHOLDER.containsMatchIn(body) ||
            body.isNotBlank() && body.none(Char::isLetterOrDigit)
        if (!credit && body.isNotBlank()) leading = false
        !credit
    }
}
