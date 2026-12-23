package org.videolan.vlc.livetv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** VLC Redesign: the guides a playlist names: web addresses always, the device's files only for a list of the device */
class M3uGuideTest {

    @Test
    fun webGuidesAlways() {
        for (local in listOf(false, true)) {
            assertTrue(M3u.guideAllowed("https://epg.example/g.xml", local))
            assertTrue(M3u.guideAllowed(" HTTP://EPG.Example/g.xml.gz ", local))
            assertFalse(M3u.guideAllowed("https:///etc/hosts", local))
            assertFalse(M3u.guideAllowed("https://", local))
            assertFalse(M3u.guideAllowed("ftp://epg.example/g.xml", local))
            assertFalse(M3u.guideAllowed("smb://server/share/g.xml", local))
            // (no other scheme, with or without its //; nothing that is not a full path)
            for (other in listOf("javascript:alert(1)", "data:text/xml,x", "http:g.xml", "TV/guide.xml", ""))
                assertFalse(other, M3u.guideAllowed(other, local))
        }
    }

    @Test
    fun deviceFilesOnlyForAListOfTheDevice() {
        for (guide in listOf("/sdcard/TV/guide.xml", "file:///sdcard/TV/guide.xml", "file:/sdcard/TV/guide.xml",
                             "content://com.android.externalstorage.documents/document/primary%3ATV%2Fguide.xml",
                             "/data/data/org.example.app/shared_prefs/x.xml")) {
            assertFalse(guide, M3u.guideAllowed(guide, false))
            assertTrue(guide, M3u.guideAllowed(guide, true))
        }
    }

    @Test
    fun catchupPlaceholdersWithADollar() {
        val list = M3u.parse(("#EXTM3U\n#EXTINF:-1 catchup-days=\"1\" catchup-source=\"https://a.example/?s=\${start}&e=\${end}&t=\${timestamp}&n=\${now}&d=\${duration}&o=\${offset}&b={timestamp}\",A\n"
                + "https://live.example/a.ts\n"))
        assertEquals("https://a.example/?s=1000000&e=1003600&t=1007200&n=1007200&d=3600&o=7200&b=1000000", M3u.catchupUrl(list.channels[0], 1000000, 3600, 1007200))
    }

    @Test
    fun catchupTypeIsReadAsCatchup() {
        fun url(header: String, attrs: String) = M3u.catchupUrl(M3u.parse("#EXTM3U$header\n#EXTINF:-1 $attrs catchup-days=\"1\",A\nhttps://live.example/a.ts\n").channels[0], 1000000, 3600, 1007200)
        val appended = "https://live.example/a.ts?utc=1000000"
        val source = "catchup-source=\"?utc={utc}\""
        assertEquals(appended, url("", "catchup-type=\"append\" $source"))
        assertEquals(appended, url(" catchup-type=\"append\"", source))
        // (the channel's own before the header's)
        assertEquals(appended, url(" catchup=\"default\"", "catchup-type=\"append\" $source"))
        // a whole address is none to append
        assertEquals("https://b.example/3600", url("", "catchup-type=\"append\" catchup-source=\"https://b.example/{duration}\""))
        assertEquals("RTSP://b.example/3600", url("", "catchup-type=\"append\" catchup-source=\"RTSP://b.example/{duration}\""))
    }
}
