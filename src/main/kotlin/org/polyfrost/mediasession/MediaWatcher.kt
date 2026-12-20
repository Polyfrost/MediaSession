package org.polyfrost.mediasession

import org.polyfrost.mediasession.internal.session.MediaPoller

class MediaWatcher {
    private val poller: MediaPoller = MediaService.poller

    @Volatile
    var filter: MediaFilter = MediaFilter()
        set(value) {
            if (field == value) return
            field = value
            poller.settingsChanged(this)
        }

    @Volatile
    var fastUpdates: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            poller.settingsChanged(this)
        }

    /** Player from the last poll, preferring one that is playing. Null when none matches [filter] or polling is off. */
    @Volatile
    var current: MediaInfo? = null
        internal set

    /**
     * Cover image (PNG or JPEG) for [current], or null. The array only changes with the cover, so it can key a cache.
     * Loaded from http, https or file URLs, up to 4 MiB.
     */
    @Volatile
    var art: ByteArray? = null
        internal set

    /** Starts polling, or adds a user if it's running. Pair with [release]. */
    fun acquire() = poller.acquire(this)

    /** Drops a user. The last one stops polling and clears [current] and [art]. */
    fun release() = poller.release(this)

    /** Sends [command] to the [current] player in the background, then polls. No-op without a player. */
    fun send(command: MediaCommand) {
        poller.send(current ?: return, command)
    }

    fun seek(positionMs: Long) {
        poller.seek(current ?: return, positionMs)
    }
}
