package org.polyfrost.mediasession.internal.macos

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.apps.AppNames
import org.polyfrost.mediasession.internal.apps.Processes
import org.polyfrost.mediasession.internal.process.runProcess
import java.io.File

internal object MacApps {
    private const val MDFIND = "/usr/bin/mdfind"
    private const val DEFAULTS = "/usr/bin/defaults"
    private const val SAFARI = "com.apple.Safari"
    private val BUNDLE_ID = Regex("""[A-Za-z0-9._-]+""")

    fun name(info: MediaInfo): String? {
        val bundle = bundle(info) ?: return Processes.owner(info.processId)?.let { Processes.appName(it) }
        return property(bundle, "CFBundleDisplayName") ?: property(bundle, "CFBundleName") ?: bundle.name.removeSuffix(".app")
    }

    private fun bundle(info: MediaInfo): File? {
        val path = if (info.processId > 0L) ProcessHandle.of(info.processId).flatMap { it.info().command() }.orElse(null) else null
        return path?.let(::enclosing) ?: find(if (AppNames.known(info.player) == "Safari") SAFARI else info.player.trim())
    }

    private fun enclosing(path: String): File? {
        val end = path.indexOf(".app/")
        return if (end < 0) null else File(path.substring(0, end + 4)).takeIf { it.isDirectory }
    }

    private fun find(id: String): File? {
        if (!BUNDLE_ID.matches(id)) return null
        val found = runProcess(listOf(MDFIND, "kMDItemCFBundleIdentifier == '$id'")) ?: return null
        val bundles = found.lines().filter { it.endsWith(".app") && File(it).isDirectory }
        return (bundles.firstOrNull { it.startsWith("/Applications/") || it.startsWith("/System/") } ?: bundles.firstOrNull())?.let(::File)
    }

    private fun property(bundle: File, key: String): String? =
        runProcess(listOf(DEFAULTS, "read", bundle.resolve("Contents/Info").path, key))?.trim()?.ifEmpty { null }
}
