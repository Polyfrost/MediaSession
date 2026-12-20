package org.polyfrost.mediasession.internal.lyrics.format

import org.polyfrost.mediasession.lyrics.Lyrics

/** Parses the `lines` section of a Lyricsfile YAML document. Returns null when no line has text. */
internal fun parseLyricsfile(yaml: String): Lyrics? = LyricsfileReader(yaml).read()?.let(::buildLyrics)

private class LyricsfileReader(yaml: String) {
    private class Item {
        var text = ""
        var startMs: Long? = null
        var endMs: Long? = null
        val words = ArrayList<Item>()
    }

    private val rows = yaml.removePrefix(BOM).lines()
    private var row = 0
    private var broken = false

    fun read(): List<RawLine>? {
        val items = ArrayList<Item>()
        var inLines = false
        var lineDepth = -1
        while (row < rows.size && !broken) {
            val match = ENTRY.matchEntire(rows[row++]) ?: continue
            val (indent, dash, key, value) = match.destructured
            val depth = indent.length + dash.length
            if (depth == 0) {
                if (inLines) break
                inLines = key == "lines"
            }
            if (!inLines) {
                if (BLOCK.matches(value)) block(indent.length)
                continue
            }
            if (dash.isNotEmpty()) {
                if (lineDepth < 0) lineDepth = depth
                if (depth == lineDepth) items += Item() else if (depth > lineDepth) items.last().words += Item()
            }
            val line = items.lastOrNull() ?: continue
            val item = if (depth > lineDepth) line.words.lastOrNull() ?: continue else line
            when (key) {
                "text" -> item.text = scalar(value, depth)
                "start_ms" -> item.startMs = scalar(value, depth).toLongOrNull()
                "end_ms" -> item.endMs = scalar(value, depth).toLongOrNull()
            }
        }
        if (broken) return null
        return items.mapNotNull { line ->
            RawLine(line.startMs?.takeIf { it >= 0 } ?: return@mapNotNull null, line.endMs, line.text, line.words.mapNotNull(::word))
        }
    }

    private fun word(item: Item): RawWord? = item.startMs?.let { RawWord(item.text, it, item.endMs) }

    private fun scalar(raw: String, depth: Int): String {
        val value = raw.trim()
        return when {
            value.startsWith('\'') || value.startsWith('"') -> quoted(value)
            BLOCK.matches(value) -> block(depth)
            else -> plain(value, depth)
        }
    }

    private fun plain(value: String, depth: Int): String {
        val text = StringBuilder(value.replace(COMMENT, ""))
        while (row < rows.size && rows[row].isNotBlank() && indentOf(rows[row]) > depth && !ENTRY.matches(rows[row])) {
            text.append(' ').append(rows[row++].trim().replace(COMMENT, ""))
        }
        return text.toString().trim().takeUnless { it == "~" || it == "null" }.orEmpty()
    }

    private fun block(depth: Int): String {
        val text = StringBuilder()
        while (row < rows.size && (rows[row].isBlank() || indentOf(rows[row]) > depth)) text.append(rows[row++].trim()).append(' ')
        return text.toString().trim()
    }

    private fun quoted(first: String): String {
        val quote = first[0]
        val text = StringBuilder()
        var part = first
        var at = 1
        while (true) {
            var joined = false
            while (at < part.length) {
                val char = part[at++]
                when {
                    char == quote && quote == '\'' && part.getOrNull(at) == quote -> {
                        text.append(quote)
                        at++
                    }
                    char == quote -> return text.toString()
                    char == '\\' && quote == '"' -> if (at < part.length) at = escape(part, at, text) else joined = true
                    else -> text.append(char)
                }
            }
            if (row >= rows.size) {
                broken = true
                return ""
            }
            part = rows[row++].trim()
            at = 0
            if (!joined && text.isNotEmpty() && !text.last().isWhitespace()) text.append(' ')
        }
    }

    private fun escape(part: String, at: Int, text: StringBuilder): Int {
        val char = part[at]
        val digits = when (char) {
            'x' -> 2
            'u' -> 4
            'U' -> 8
            else -> {
                text.append(ESCAPES[char] ?: char)
                return at + 1
            }
        }
        val end = at + 1 + digits
        val code = if (end <= part.length) part.substring(at + 1, end).toIntOrNull(16) else null
        if (code == null || !Character.isValidCodePoint(code)) {
            broken = true
            return part.length
        }
        text.appendCodePoint(code)
        return end
    }

    private fun indentOf(text: String): Int = text.length - text.trimStart(' ').length

    private companion object {
        val ENTRY = Regex("""^( *)(- +)?([a-z_]+):(?:[ \t]+(.*))?$""")
        val BLOCK = Regex("""[|>][+-]?\d?[+-]?(?:\s+#.*)?""")
        val COMMENT = Regex("""(?:^|\s+)#.*$""")
        val ESCAPES = mapOf(
            '0' to '\u0000', 'a' to '\u0007', 'b' to '\b', 't' to '\t', 'n' to '\n', 'v' to '\u000B', 'f' to '\u000C', 'r' to '\r',
            'e' to '\u001B', 'N' to '\u0085', '_' to '\u00A0', 'L' to '\u2028', 'P' to '\u2029',
        )
    }
}
