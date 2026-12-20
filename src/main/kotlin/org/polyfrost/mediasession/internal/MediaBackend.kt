package org.polyfrost.mediasession.internal

import org.polyfrost.mediasession.MediaCommand
import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.linux.LinuxMedia
import org.polyfrost.mediasession.internal.macos.MacMedia
import org.polyfrost.mediasession.internal.windows.WindowsMedia

internal interface MediaBackend {
    fun poll(): List<MediaInfo>

    fun art(session: String): ByteArray? = null

    fun appName(info: MediaInfo): String?

    fun send(session: String, command: MediaCommand)

    fun seek(session: String, positionMs: Long)

    fun close()

    companion object {
        fun detect(): MediaBackend? = runCatching {
            val os = System.getProperty("os.name").orEmpty().lowercase()
            when {
                "linux" in os -> LinuxMedia.takeIf { it.isAvailable() }
                os.startsWith("windows") -> WindowsMedia.takeIf { it.isAvailable() }
                os.startsWith("mac") -> MacMedia.takeIf { it.isAvailable() }
                else -> null
            }
        }.getOrNull()
    }
}
