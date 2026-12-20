package org.polyfrost.mediasession

private val TITLE_SEPARATORS = listOf(" - ", " – ", " — ")

/**
 * One snapshot of a player's state.
 *
 * @property player OS player id: MPRIS bus name, Windows app id or macOS bundle id.
 * @property appName App name for [player], like `Spotify` for `org.mpris.MediaPlayer2.spotify`. Empty for generic hosts like Chromium.
 * @property artUrl Cover URL, if any. [MediaWatcher.art] holds the loaded image.
 * @property positionMs Playback position at [sampledAtMs]. Use [positionAt] for a live value.
 * @property lengthMs Track length, or 0 if unknown.
 * @property sampledAtMs When the snapshot was taken, per [System.currentTimeMillis].
 * @property rate Playback speed, 1.0 being normal.
 */
@ConsistentCopyVisibility
data class MediaInfo internal constructor(
    val player: String,
    val session: String = player,
    val appName: String = "",
    val processId: Long = 0L,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artUrl: String? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0L,
    val positionEstimated: Boolean = false,
    val lengthMs: Long = 0L,
    val rate: Double = 1.0,
    val sampledAtMs: Long = System.currentTimeMillis(),
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
    val canToggle: Boolean = false,
    val canPlay: Boolean = false,
    val canPause: Boolean = false,
    val canSeek: Boolean = false,
    internal val timelineAtMs: Long = 0L,
) {
    /** [title] without a leading `artist - ` prefix. Falls back to [appName] when the title is blank. */
    val displayTitle: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val name = artist.trim()
        val prefix = TITLE_SEPARATORS.map { name + it }.firstOrNull { name.isNotEmpty() && title.startsWith(it, ignoreCase = true) }
        val rest = prefix?.let { title.substring(it.length).trim() }.orEmpty()
        rest.ifEmpty { title.ifBlank { appName } }
    }

    /** [positionMs] advanced to [nowMs] while playing, capped at [lengthMs]. */
    fun positionAt(nowMs: Long): Long {
        val elapsed = if (playing) ((nowMs - sampledAtMs).coerceAtLeast(0L) * rate).toLong() else 0L
        val position = positionMs + elapsed
        return if (lengthMs > 0) position.coerceAtMost(lengthMs) else position
    }

    class Builder(private val player: String) {
        var session: String = player
        var appName: String = ""
        var processId: Long = 0L
        var title: String = ""
        var artist: String = ""
        var album: String = ""
        var artUrl: String? = null
        var playing: Boolean = false
        var positionMs: Long = 0L
        var positionEstimated: Boolean = false
        var lengthMs: Long = 0L
        var rate: Double = 1.0
        var sampledAtMs: Long = System.currentTimeMillis()
        var canPrevious: Boolean = false
        var canNext: Boolean = false
        var canToggle: Boolean = false
        var canPlay: Boolean = false
        var canPause: Boolean = false
        var canSeek: Boolean = false
        internal var timelineAtMs: Long = 0L

        fun build(): MediaInfo = MediaInfo(
            player, session, appName, processId, title, artist, album, artUrl, playing, positionMs, positionEstimated, lengthMs, rate,
            sampledAtMs, canPrevious, canNext, canToggle, canPlay, canPause, canSeek, timelineAtMs,
        )
    }
}

inline fun mediaInfo(player: String, setup: MediaInfo.Builder.() -> Unit): MediaInfo = MediaInfo.Builder(player).apply(setup).build()
