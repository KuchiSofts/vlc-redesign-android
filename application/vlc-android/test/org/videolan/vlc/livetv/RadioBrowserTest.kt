package org.videolan.vlc.livetv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** VLC Redesign: the stations of Radio Browser read as channels */
class RadioBrowserTest {

    @Test
    fun stationsReadAsRadioChannels() {
        val list = RadioBrowser.parse(("changeuuid,name,url,url_resolved,favicon,tags\r\n" +
            "1,\"One, \"\"the\"\" first\nline\",https://a.example/1.pls,https://a.example/1,https://a.example/1.png,\"jazz,smooth jazz\"\n" +
            "2,Two,http://b.example/2,null,null,\"pop,news\"\n" +
            "3,Bad,file:///sdcard/x,,,\n" +
            "4,,https://c.example/4,,,news").reader()).channels
        assertEquals(listOf("One, \"the\" first line", "Two", "c.example"), list.map { it.name })
        assertEquals(listOf("https://a.example/1", "http://b.example/2", "https://c.example/4"), list.map { it.url })
        assertEquals(listOf("", "News", "News"), list.map { it.group })
        assertEquals("", list[1].logo)
        assertTrue(list.all { it.radio })
    }

    @Test
    fun nothingThereIsSaid() {
        assertEquals("no channels", RadioBrowser.parse("".reader()).error)
        assertEquals("no channels", RadioBrowser.parse("changeuuid,name,url\n".reader()).error)
    }

    @Test
    fun aCountryIsAnEntryOfTheCatalog() {
        val e = RadioBrowser.entries(Locale.ENGLISH).single { it.getString("id") == "radio-browser-il" }
        assertEquals("Radio Browser: Israel", e.getString("name"))
        assertTrue(RadioBrowser.isRadio(e.getString("url")))
        assertTrue(TvCatalogRules.recommended(e, "IL", listOf("he"), false))
    }
}
