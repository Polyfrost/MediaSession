package org.polyfrost.mediasession.internal.apps

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.linux.MPRIS_PREFIX

internal object AppNames {
    private const val WEB_APP = "_crx_"

    private val MAC_WEB_APP = Regex("""com\.apple\.safari\.webapp\..+|.+\.app\.[a-p]{32}""")

    fun isHost(name: String?): Boolean = name in AppCatalog.HOSTS

    fun isBrowser(name: String?): Boolean = name in AppCatalog.BROWSERS

    private fun isWebApp(raw: String): Boolean = WEB_APP in raw || MAC_WEB_APP.matches(raw.trim().lowercase())

    private fun isFirefoxBus(raw: String): Boolean = raw.startsWith("${MPRIS_PREFIX}firefox", ignoreCase = true)

    private fun isSharedChromium(raw: String): Boolean = withoutPrefix(raw.trim()).startsWith("${AppCatalog.CHROMIUM}.", ignoreCase = true)

    private fun withoutPrefix(raw: String): String =
        if (raw.startsWith(MPRIS_PREFIX, ignoreCase = true)) raw.substring(MPRIS_PREFIX.length) else raw

    fun canonical(name: String): String? {
        val id = withoutExe(name.trim())
        AppCatalog.IDS[id.lowercase()]?.let { return it }
        var key = squash(id)
        AppCatalog.NAMES[key]?.let { return it }
        while (true) {
            val suffix = AppCatalog.BROWSER_SUFFIXES.firstOrNull { key.length > it.length && key.endsWith(it) } ?: return null
            key = key.dropLast(suffix.length)
            AppCatalog.NAMES[key]?.let { known -> return known.takeIf(::isBrowser) }
        }
    }

    fun known(raw: String): String? {
        val id = raw.trim()
        AppCatalog.IDS[withoutPrefix(id).lowercase()]?.let { return it }
        return knownPart(id.substringAfterLast('!')) ?: if ('!' in id) knownPart(id.substringBeforeLast('!')) else null
    }

    fun certain(raw: String): String? = known(raw)?.takeUnless { isHost(it) || isWebApp(raw) || isFirefoxBus(raw) }

    fun pretty(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        known(trimmed)?.let { return if (isHost(it)) "" else it }
        val app = trimmed.substringAfterLast('!')
        val part = if ('!' in trimmed && app.lowercase() in AppCatalog.NOISE) trimmed.substringBeforeLast('!') else app
        val words = token(part).replace('_', ' ').replace('-', ' ').split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return trimmed
        return words.joinToString(" ") { word ->
            if (word.all { !it.isLetter() || it.isLowerCase() }) word.replaceFirstChar { it.titlecase() } else word
        }
    }

    fun matches(info: MediaInfo, source: String): Boolean {
        val text = source.trim()
        if (text.none { it.isLetterOrDigit() }) return false
        if (info.player.contains(text, ignoreCase = true) || info.appName.contains(text, ignoreCase = true)) return true
        if (containsWords(withoutPrefix(info.player), text)) return true
        val names = listOf(info.appName, pretty(info.player)).filter { it.isNotBlank() }
        val wanted = canonical(text)
        return names.any { containsWords(it, text) || wanted != null && canonical(it) == wanted }
    }

    fun isBrowser(info: MediaInfo): Boolean {
        val id = known(info.player)
        if (info.appName.isBlank()) return isBrowser(id) && !isWebApp(info.player) && !isSharedChromium(info.player)
        val name = canonical(info.appName)
        if (name != null) return isBrowser(name)
        return isBrowser(id) && !isHost(id) && !isWebApp(info.player)
    }

    private fun containsWords(text: String, words: String): Boolean {
        val key = squash(withoutExe(words))
        if (key.isEmpty()) return false
        val squashed = StringBuilder()
        val starts = ArrayList<Int>()
        var inWord = false
        for (char in text) {
            if (char.isLetterOrDigit()) {
                if (!inWord) starts += squashed.length
                squashed.append(char.lowercaseChar())
            }
            inWord = char.isLetterOrDigit()
        }
        return starts.any { squashed.startsWith(key, it) }
    }

    private fun knownPart(part: String): String? {
        val id = fileName(part)
        canonical(id)?.let { return it }
        if (' ' in id) return null
        if ('.' !in id) return canonical(id.substringBefore('_'))
        val names = tokens(id).filter(::isMeaningful).mapNotNull { token -> canonical(token)?.let { token to it } }
        return (names.lastOrNull { it.first.lowercase() !in AppCatalog.WEAK } ?: names.firstOrNull())?.second
    }

    private fun token(part: String): String {
        val id = fileName(part)
        if (' ' in id) return id
        if ('.' !in id) return id.substringBefore('_')
        val tokens = tokens(id)
        val meaningful = tokens.filter(::isMeaningful)
        return meaningful.lastOrNull { !isHash(it) } ?: meaningful.lastOrNull() ?: tokens.firstOrNull() ?: id
    }

    private fun tokens(id: String): List<String> = id.split('.').map { it.substringBefore('_') }.filter { it.isNotBlank() }

    private fun isMeaningful(token: String): Boolean {
        val lower = token.lowercase()
        return lower !in AppCatalog.NOISE && !lower.startsWith("instance") && token.any(Char::isLetter)
    }

    private fun isHash(token: String): Boolean =
        token.length >= 10 && token.any(Char::isDigit) && token.all { it in '0'..'9' || it in 'A'..'F' }

    private fun fileName(part: String): String =
        withoutPrefix(withoutExe(part.substringAfterLast('/').substringAfterLast('\\')))

    private fun withoutExe(name: String): String = if (name.endsWith(".exe", ignoreCase = true)) name.dropLast(4) else name

    private fun squash(text: String): String = text.filter { it.isLetterOrDigit() }.lowercase()
}
