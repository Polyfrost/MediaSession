package org.polyfrost.mediasession.internal.lyrics.format

internal const val BOM = "\uFEFF"
private val LRC_TAG = Regex("""(?i)^\[(?:ti|ar|al|au|by|lr|length|offset|re|tool|ve|id|hash|total|sign|qq|kana|language|la|#):.*]$""")

internal fun parsePlain(text: String): List<String> {
    val out = ArrayList<String>()
    for (raw in text.removePrefix(BOM).lines()) {
        val line = raw.trim()
        if (LRC_TAG.matches(line)) continue
        if (line.isNotEmpty() || out.lastOrNull()?.isNotEmpty() == true) out.add(line)
    }
    if (out.lastOrNull()?.isEmpty() == true) out.removeAt(out.lastIndex)
    return out
}
