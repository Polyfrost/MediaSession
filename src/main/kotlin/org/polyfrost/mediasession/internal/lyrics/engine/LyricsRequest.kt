package org.polyfrost.mediasession.internal.lyrics.engine

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.lyrics.LyricsScript
import kotlin.math.abs

private const val LENGTH_WOBBLE_MS = 2000L

internal fun sameLength(first: Long, second: Long): Boolean = first > 0 && second > 0 && abs(first - second) < LENGTH_WOBBLE_MS

internal class LyricsRequest(val info: MediaInfo, val providers: List<String>, val script: LyricsScript) {
    fun covers(info: MediaInfo, providers: List<String>, script: LyricsScript): Boolean {
        if (providers !== this.providers || script != this.script) return false
        if (info === this.info) return true
        return info.title == this.info.title && info.artist == this.info.artist && info.album == this.info.album &&
            (info.lengthMs <= 0 || sameLength(info.lengthMs, this.info.lengthMs))
    }

    fun sameTrack(info: MediaInfo): Boolean = info.title == this.info.title && info.artist == this.info.artist &&
        (info.album == this.info.album || info.album.isBlank() || this.info.album.isBlank())
}
