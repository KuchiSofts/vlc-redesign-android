package org.videolan.vlc.livetv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun aKindOfMusicIsNotAdultAndTheCountryIsNoGroup() {
        val il = RadioBrowser.entries(Locale.ENGLISH).single { it.getString("id") == "radio-browser-il" }.getString("url")
        val list = RadioBrowser.parse(("stationuuid,name,url,tags\n" +
            "u1,Beam FM - Adult Hits,http://a.example/1,\"israel,adult contemporary\"\n" +
            "u2,Two,http://a.example/2,\"Israel,il,adult contemporary\"\n" +
            "u3,Three,http://a.example/3,xxx\n").reader(), il).channels
        assertEquals(listOf(false, false, true), list.map { it.adult })
        assertEquals(listOf("u1", "u2", "u3"), list.map { it.tvgId })
        assertEquals("Adult contemporary", list[0].group)
        assertFalse(list.any { it.group == "Israel" })
    }

    @Test
    fun onlyAnIdOfACountryNamesAFolder() {
        assertTrue(RadioBrowser.isId(RadioBrowser.idOf("IL")))
        assertFalse(listOf("", "../..", "radio-browser-il/..", "radio-browser-").any { RadioBrowser.isId(it) })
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
        // (the Radio page adds the same source, so each sees what the other added)
        val source = RadioBrowser.source("IL")
        assertEquals(e.getString("url") to "radio-browser-il", source.url to source.catalogId)
        assertTrue(TvCatalogRules.recommended(e, "IL", listOf("he"), false))
    }
}
