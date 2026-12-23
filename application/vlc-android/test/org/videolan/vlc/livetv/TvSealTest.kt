package org.videolan.vlc.livetv

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** VLC Redesign: a source's secrets on the disk: what an older version kept is read, what cannot be read is not lost */
class TvSealTest {

    @Test
    fun olderValuesReadAsTheyAre() {
        for (old in listOf("https://epg.example/x.xml.gz?token=t1", "http://user:pass@tv.example:8080", "192.0.2.7", ""))
            assertEquals(old, TvNet.unseal(old))
        assertEquals("", TvNet.seal(""))
    }

    @Test
    fun aValueNotReadIsWrittenBack() {
        val s = SourceConfig()
        assertEquals("", s.read("url", "iv:data") { "" })
        assertEquals("", s.read("epg", "e:1") { "" })
        assertEquals("ok", s.read("epg", "e:2") { "ok" })
        assertEquals("", s.read("epg", "e:3") { "" })
        assertEquals("", s.read("pin", "") { "" })
        assertEquals("iv:data", s.write("url", "") { "new" })
        assertEquals("", s.write("pin", "") { "new" })
        // typed again: the newer one
        assertEquals("[http://a]", s.write("url", "http://a") { "[$it]" })
        assertEquals(listOf("e:1", "e:3"), s.unread["epg"])
    }

    @Test
    fun theAccountsAnswerKeptWithoutItsLogin() {
        val answer = """{"user_info":{"username":"me","password":"pw77","auth":1,"status":"Active"},"server_info":{"timestamp_now":5}}"""
        val kept = Xtream.withoutLogin(answer)
        assertFalse(kept.contains("pw77") || kept.contains("\"me\""))
        assertEquals("Active", JSONObject(kept).getJSONObject("user_info").getString("status"))
        assertEquals(true, Xtream.parseAccountInfo(kept).authenticated)
    }
}
