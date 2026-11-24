package org.polyfrost.mediasession.internal.backend

import org.polyfrost.mediasession.MediaCommand
import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.backend.linux.LinuxMedia
import org.polyfrost.mediasession.internal.backend.macos.MacMedia
import org.polyfrost.mediasession.internal.backend.windows.WindowsMedia
import org.polyfrost.mediasession.MediaService
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal interface MediaBackend {
    fun poll(): MediaInfo?

    fun send(player: String, command: MediaCommand)

    fun close() {}

    companion object {
        fun get(): MediaBackend? {
            val os = System.getProperty("os.name").orEmpty().lowercase()
            return when {
                "linux" in os -> LinuxMedia.takeIf { it.isAvailable() }
                os.startsWith("windows") -> WindowsMedia.takeIf { it.isAvailable() }
                os.startsWith("mac") -> MacMedia.takeIf { it.isAvailable() }
                else -> null
            }
        }
    }
}

internal fun List<MediaInfo>.pickActive(lastActive: String?): MediaInfo? = filter { it.matchesSource() }.run {
    firstOrNull { it.playing } ?: firstOrNull { it.player == lastActive } ?: firstOrNull()
}

internal fun runProcess(command: List<String>, timeoutSeconds: Long = 3L): String? = runCatching {
    val process = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    process.outputStream.close()
    val out = StringBuffer()
    val reader = thread(isDaemon = true) { runCatching { out.append(process.inputStream.bufferedReader().readText()) } }
    if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return null
    }
    reader.join(1000L)
    if (process.exitValue() == 0) out.toString() else null
}.getOrNull()

internal fun MediaInfo.matchesSource(): Boolean {
    val sources = MediaService.sources
    return sources.isEmpty() || sources.any { player.contains(it, ignoreCase = true) }
}
