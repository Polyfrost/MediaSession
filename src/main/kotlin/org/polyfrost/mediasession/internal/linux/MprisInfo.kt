package org.polyfrost.mediasession.internal.linux

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.mediaInfo

internal const val MPRIS_PREFIX = "org.mpris.MediaPlayer2."

internal fun mprisInfo(
    player: String,
    props: Map<*, *>,
    appName: String,
    processId: Long,
    timelineAtMs: Long,
    sampledAtMs: Long,
): MediaInfo? {
    val meta = props["Metadata"] as? Map<*, *>
    val title = meta?.get("xesam:title") as? String ?: ""
    val artist = when (val value = meta?.get("xesam:artist")) {
        is List<*> -> value.joinToString(", ")
        is String -> value
        else -> ""
    }
    if (title.isEmpty() && artist.isEmpty()) return null

    val isPlaying = props["PlaybackStatus"] == "Playing"
    val length = micros(meta?.get("mpris:length")) / 1000L
    val position = props["Position"]
    val hasPosition = position is Number || position is String && position.toLongOrNull() != null
    val rawPosition = micros(position).coerceAtLeast(0L)
    val estimated = !hasPosition || (rawPosition == 0L && length == 0L && isPlaying)
    val control = props["CanControl"] as? Boolean ?: true
    val canPlay = control && props["CanPlay"] as? Boolean ?: true
    val canPause = control && props["CanPause"] as? Boolean ?: true

    return mediaInfo(player) {
        this.appName = appName
        this.processId = processId
        this.title = title.ifEmpty { player.removePrefix(MPRIS_PREFIX) }
        this.artist = artist
        album = meta?.get("xesam:album") as? String ?: ""
        artUrl = (meta?.get("mpris:artUrl") as? String)?.takeIf { it.isNotEmpty() }
        playing = isPlaying
        positionMs = if (estimated) 0L else rawPosition / 1000L
        positionEstimated = estimated
        lengthMs = length
        this.sampledAtMs = sampledAtMs
        this.timelineAtMs = timelineAtMs
        canPrevious = props["CanGoPrevious"] as? Boolean ?: false
        canNext = props["CanGoNext"] as? Boolean ?: false
        this.canPlay = canPlay
        this.canPause = canPause
        canToggle = control && (canPause || canPlay)
        this.canSeek = control && props["CanSeek"] as? Boolean ?: false
        rate = (props["Rate"] as? Number)?.toDouble()?.takeIf { it > 0.0 } ?: 1.0
    }
}

internal fun micros(value: Any?): Long = when (value) {
    is Number -> value.toLong()
    is String -> value.toLongOrNull() ?: 0L
    else -> 0L
}
