package org.videolan.vlc.livetv

import org.junit.Assert.assertEquals
import org.junit.Test

/** VLC Redesign, Live TV: the channels gone through with up and down, and shown in the list over the video */
class TvZapListTest {

    private fun ch(key: String, radio: Boolean = false, adult: Boolean = false) =
        TvChannel(key, "s", Channel().also { it.name = key; it.radio = radio; it.adult = adult }, 0, null, "")

    private val state = TvState(channels = listOf(ch("a"), ch("b"), ch("x", adult = true), ch("r", radio = true), ch("c"), ch("q", radio = true)))

    private fun zap(key: String, vararg chosen: String, adult: Boolean = false, of: TvState = state) =
        of.zapList(key, chosen.toList(), adult).joinToString(" ") { it.key }

    @Test
    fun theListTheChannelWasChosenInKeepsItsOrder() {
        assertEquals("c a", zap("a", "c", "a"))
        assertEquals("c x a", zap("a", "c", "x", "a"))
    }

    @Test
    fun aChannelGoneFromTheSourcesIsLeftOut() {
        assertEquals("c a", zap("a", "c", "gone", "a"))
        assertEquals("a b c", zap("gone", "gone", "a"))
    }

    @Test
    fun aChannelOutsideThatListGoesThroughAllOfItsKind() {
        assertEquals("a b c", zap("b", "c", "a"))
        assertEquals("a b x c", zap("b", adult = true))
        assertEquals("r q", zap("r", "c", "a"))
        assertEquals("", zap("a", "a", of = TvState()))
    }
}
