package org.polyfrost.mediasession

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MediaInfoTest {

    private fun info(player: String, title: String, artist: String) =
        MediaInfo(player, title, artist, null, false, 0L, 0L, false, false, false)

    @Test
    fun prettifiesPlayerIds() {
        assertEquals("Spotify", prettyPlayer("org.mpris.MediaPlayer2.spotify"))
        assertEquals("Firefox", prettyPlayer("org.mpris.MediaPlayer2.firefox.instance_1_42"))
        assertEquals("Spotify", prettyPlayer("com.spotify.client"))
        assertEquals("Spotify", prettyPlayer("Spotify.exe"))
        assertEquals("Media Player", prettyPlayer("Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic"))
        assertEquals("Strawberry", prettyPlayer("org.mpris.MediaPlayer2.strawberry"))
    }

    @Test
    fun stripsArtistFromTitle() {
        assertEquals("Song", info("p", "Band - Song", "Band").displayTitle)
        assertEquals("Other - Song", info("p", "Other - Song", "Band").displayTitle)
        assertEquals("VLC", info("vlc", "", "").displayTitle)
    }
}
