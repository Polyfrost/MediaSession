package org.polyfrost.mediasession

import org.polyfrost.mediasession.internal.backend.linux.LinuxMedia

/**
 * One snapshot of a player's state.
 *
 * @property player OS player id: MPRIS bus name, Windows app id or macOS bundle id.
 * @property artUrl Cover URL, if any. [MediaService.art] holds the loaded image.
 * @property positionMs Playback position at [sampledAtMs]. Use [positionAt] for a live value.
 * @property lengthMs Track length, or 0 if unknown.
 * @property artBytes Cover bytes, on backends that provide them directly.
 * @property sampledAtMs When the snapshot was taken, per [System.currentTimeMillis].
 * @property rate Playback speed, 1.0 being normal.
 */
data class MediaInfo(
    val player: String,
    val title: String,
    val artist: String,
    val artUrl: String?,
    val playing: Boolean,
    val positionMs: Long,
    val lengthMs: Long,
    val canPrevious: Boolean,
    val canNext: Boolean,
    val canToggle: Boolean,
    val artBytes: ByteArray? = null,
    val sampledAtMs: Long = System.currentTimeMillis(),
    val rate: Double = 1.0,
) {
    /** [positionMs] advanced to [nowMs] while playing, capped at [lengthMs]. */
    fun positionAt(nowMs: Long): Long {
        val elapsed = if (playing) ((nowMs - sampledAtMs).coerceAtLeast(0L) * rate).toLong() else 0L
        val position = positionMs + elapsed
        return if (lengthMs > 0) position.coerceAtMost(lengthMs) else position
    }

    /** App name for [player], like `Spotify` for `org.mpris.MediaPlayer2.spotify`. Empty for generic hosts like Chromium. */
    val playerName: String by lazy(LazyThreadSafetyMode.PUBLICATION) { prettyPlayer(player) }

    /** [title] without a leading `artist - ` prefix. Falls back to [playerName] when the title is blank. */
    val displayTitle: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val name = artist.trim()
        if (name.isNotEmpty()) {
            for (separator in TITLE_SEPARATORS) {
                val prefix = name + separator
                if (title.startsWith(prefix, ignoreCase = true)) {
                    val rest = title.substring(prefix.length).trim()
                    if (rest.isNotEmpty()) return@lazy rest
                }
            }
        }
        title.ifBlank { playerName }
    }

    override fun equals(other: Any?): Boolean =
        this === other || other is MediaInfo &&
            player == other.player && title == other.title && artist == other.artist && artUrl == other.artUrl &&
            playing == other.playing && positionMs == other.positionMs && lengthMs == other.lengthMs &&
            canPrevious == other.canPrevious && canNext == other.canNext && canToggle == other.canToggle &&
            artBytes.contentEquals(other.artBytes) && sampledAtMs == other.sampledAtMs && rate == other.rate

    override fun hashCode(): Int =
        listOf(player, title, artist, artUrl, playing, positionMs, lengthMs, canPrevious, canNext, canToggle, sampledAtMs, rate)
            .hashCode() * 31 + artBytes.contentHashCode()
}

/** Playback controls for [MediaService.send]. */
enum class MediaCommand { Previous, Toggle, Next }

private val TITLE_SEPARATORS = listOf(" - ", " – ", " — ")
private val PLAYER_NOISE = setOf("com", "org", "net", "io", "app", "apps", "client", "desktop", "player", "android", "media", "instance")
private val PLAYER_NAMES = mapOf(
    "spotify" to "Spotify",
    "spotifymusic" to "Spotify",
    "msedge" to "Edge",
    "edge" to "Edge",
    "chrome" to "Chrome",
    "chromium" to "",
    "cef" to "",
    "firefox" to "Firefox",
    "308046b0af4a39cb" to "Firefox",
    "brave" to "Brave",
    "opera" to "Opera",
    "vivaldi" to "Vivaldi",
    "vlc" to "VLC",
    "zunemusic" to "Media Player",
    "zunevideo" to "Movies & TV",
    "music" to "Music",
    "applemusic" to "Apple Music",
    "itunes" to "iTunes",
    "foobar2000" to "foobar2000",
    "aimp" to "AIMP",
    "mpv" to "mpv",
    "tidal" to "TIDAL",
    "deezer" to "Deezer",
    "youtubemusic" to "YouTube Music",
    "discord" to "Discord",
)

/** Raw player id to app name. Backs [MediaInfo.playerName]. */
fun prettyPlayer(raw: String): String {
    var id = raw.trim()
    if (id.isEmpty()) return ""
    id = id.substringAfterLast('!').substringAfterLast('/').substringAfterLast('\\')
    if (id.endsWith(".exe", ignoreCase = true)) id = id.dropLast(4)
    if (id.startsWith(LinuxMedia.PREFIX, ignoreCase = true)) id = id.substring(LinuxMedia.PREFIX.length)
    if (' ' !in id && '.' in id) {
        val parts = id.split('.').map { it.substringBefore('_') }.filter { it.isNotBlank() }
        val meaningful = parts.filter { it.lowercase() !in PLAYER_NOISE && !it.lowercase().startsWith("instance") && it.any(Char::isLetter) }
        id = meaningful.firstOrNull { it.lowercase() in PLAYER_NAMES }
            ?: meaningful.lastOrNull()
            ?: parts.firstOrNull()
            ?: id
    } else if (' ' !in id) {
        id = id.substringBefore('_')
    }
    PLAYER_NAMES[id.lowercase()]?.let { return it }
    val words = id.replace('_', ' ').replace('-', ' ').split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return raw.trim()
    return words.joinToString(" ") { word ->
        if (word.all { !it.isLetter() || it.isLowerCase() }) word.replaceFirstChar { it.titlecase() } else word
    }
}
