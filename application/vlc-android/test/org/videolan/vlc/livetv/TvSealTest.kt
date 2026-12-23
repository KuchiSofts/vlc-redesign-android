package org.videolan.vlc.livetv

import org.junit.Assert.assertEquals
import org.junit.Test

/** VLC Redesign: the links of guides an older version kept as they are stay readable */
class TvSealTest {

    @Test
    fun olderValuesReadAsTheyAre() {
        for (old in listOf("https://epg.example/x.xml.gz?token=t1", "http://user:pass@tv.example:8080", "192.0.2.7", ""))
            assertEquals(old, TvNet.unseal(old))
        assertEquals("", TvNet.seal(""))
    }
}
