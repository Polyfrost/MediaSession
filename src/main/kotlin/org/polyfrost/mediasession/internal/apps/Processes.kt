package org.polyfrost.mediasession.internal.apps

import java.io.File

internal object Processes {
    private const val MAX_PARENTS = 4
    private const val MAX_NAME_CHARS = 48
    private val EMBEDDED = setOf(
        "msedgewebview2", "cefsharp.browsersubprocess", "qtwebengineprocess", "webkitwebprocess", "plasma-browser-integration-host",
    )
    private val NAMELESS = setOf(
        "java", "javaw", "electron", "node", "gjs", "gjs-console", "bash", "sh", "bwrap", "xdg-dbus-proxy", "explorer", "svchost",
        "sihost", "dllhost", "runtimebroker", "applicationframehost",
    )
    private val PYTHON = Regex("""pythonw?[\d.]*""")

    fun owner(processId: Long, nativePath: (Long) -> String? = { null }): File? {
        if (processId <= 0L) return null
        var handle = ProcessHandle.of(processId).orElse(null) ?: return null
        repeat(MAX_PARENTS) {
            val path = handle.info().command().orElse(null) ?: nativePath(handle.pid()) ?: return null
            val file = File(path.removeSuffix(" (deleted)"))
            val name = stem(file).lowercase()
            if (name !in EMBEDDED) return file.takeUnless { name in NAMELESS || PYTHON.matches(name) }
            val parent = handle.parent().orElse(null) ?: return null
            val started = handle.info().startInstant().orElse(null)
            val parentStarted = parent.info().startInstant().orElse(null)
            if (started != null && parentStarted != null && parentStarted > started) return null
            handle = parent
        }
        return null
    }

    fun appName(file: File, descriptions: List<String> = emptyList()): String? {
        val stem = stem(file)
        val stated = descriptions.map { it.trim() }.filter { it.isNotEmpty() && it.length <= MAX_NAME_CHARS && "Operating System" !in it }
        val known = stated.mapNotNull(AppNames::canonical)
        known.firstOrNull { !AppNames.isHost(it) }?.let { return it }
        val byFile = AppNames.canonical(stem)
        if (known.isNotEmpty() && AppNames.isBrowser(byFile)) return known.first()
        if (byFile != null) return byFile
        val named = stated.filter { AppNames.canonical(it) == null }
        return named.firstOrNull { name -> named.all { it.contains(name, ignoreCase = true) } }
            ?: named.firstOrNull()
            ?: AppNames.pretty(stem).ifEmpty { null }
    }

    private fun stem(file: File): String =
        if (file.name.endsWith(".exe", ignoreCase = true)) file.name.dropLast(4) else file.name
}
