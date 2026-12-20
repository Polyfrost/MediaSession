package org.polyfrost.mediasession

import org.polyfrost.mediasession.internal.MediaBackend
import org.polyfrost.mediasession.internal.session.MediaPoller

object MediaService {
    internal val poller = MediaPoller(MediaBackend.detect())

    val sessions: List<MediaInfo> get() = poller.sessions

    /** Whether this OS has a backend. Without one, every other call is a no-op. */
    fun isSupported(): Boolean = poller.isSupported

    fun send(info: MediaInfo, command: MediaCommand) = poller.send(info, command)

    fun seek(info: MediaInfo, positionMs: Long) = poller.seek(info, positionMs)
}
