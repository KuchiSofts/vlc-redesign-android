package org.videolan.vlc.gui.livetv

import org.junit.Assert.assertEquals
import org.junit.Test

/** VLC Redesign: which pages a bar with few places holds */
class TvNavigationTest {

    private fun fit(keys: String, places: Int, placed: Boolean = false) =
        TvNavigation.fit(keys.split(' ').map { k -> TvNavigation.pages.first { it.key == k } }, places, placed).joinToString(" ") { it.key }

    @Test
    fun radioPushesNoPageOutOfABarUntilTheUserPlacesIt() {
        assertEquals("home video music tv", fit("home video music tv radio network", 4))
        assertEquals("home tv video network", fit("home tv radio video network", 4))
        assertEquals("home video music network playlists tv", fit("home video music network playlists tv radio", 6))
        assertEquals("home tv radio video", fit("home tv radio video network", 4, true))
        assertEquals("home tv radio network", fit("home tv radio network", 4))
    }
}
