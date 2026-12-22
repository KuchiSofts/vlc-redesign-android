package org.videolan.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** VLC Redesign: what the saved log leaves out. Every login and token here is made up. */
class LogSecretsTest {

    @Test
    fun loginsAndTokensGo() {
        for ((line, wanted) in listOf(
            "creating access 'http' location='tester:made-up-pw@127.0.0.1:8093/clip.wav'" to
                    "creating access 'http' location='*@127.0.0.1:8093/clip.wav'",
            "opening http://tester:made@up/pw@h:80/a.ts" to "opening http://*@h:80/a.ts",
            "http: server='h' port=8080 file='/live/user1/pass1/1.ts'" to "http: server='h' port=8080 file='/live/*/*/1.ts'",
            "http: server='h' port=8080 file='/user1/pass1/1.ts'" to "http: server='h' port=8080 file='/*/*/1.ts'",
            "http://h:8080/user1/pass1/123" to "http://h:8080/*/*/123",
            "http://h/player_api.php?username=u1&password=p1&action=x" to "http://h/player_api.php?username=*&password=*&action=*",
            "https://tv.example/pl/3/a1b2c3d4e5f6/list.m3u8" to "https://tv.example/pl/3/*/list.m3u8",
            "Authorization: Basic bWFkZTp1cA==" to "Authorization:*",
            "Set-Cookie: sid=abc; Path=/" to "Set-Cookie:*",
            "X-Emby-Token: 0123abc" to "X-Emby-Token:*",
            "option ftp-pwd=\"made up\" next" to "option ftp-pwd=* next",
            // as libvlc names an address without its scheme
            "creating access 'http' location='h:8080/user1/pass1/123', path='(null)'" to
                    "creating access 'http' location='h:8080/*/*/123', path='(null)'",
            "stream error: could not open path `h:8080/user1/pass1/123'" to "stream error: could not open path `h:8080/*/*/123'",
            "GET /user1/pass1/123 HTTP/1.1" to "GET /*/*/123 HTTP/1.1",
            "http://h/user1/pass1/123.ts?a=b" to "http://h/*/*/123.ts?a=*",
            "GET /pl/3/a1b2c3d4e5f6/list.m3u8 HTTP/1.1" to "GET /pl/3/*/list.m3u8 HTTP/1.1",
            "location='h/pl/3/a1b2c3d4e5f6/list.m3u8'" to "location='h/pl/3/*/list.m3u8'",
        )) assertEquals(wanted, LogSecrets.hide(line))
    }

    @Test
    fun theRestStays() {
        for (line in listOf(
            "", "12-22 09:12:33.120 D/VLC     (12345): [7f3a9c2110/3039] libvlc input: Buffering 0%",
            "creating access 'http' location='127.0.0.1:8093/Films/clip.wav', path='(null)'",
            "file:///storage/emulated/0/Movies/a%20b.mkv", "https://cdn.example/v/segment_00012.ts",
            "display 1920x1080@60", "using video decoder module \"mediacodec_ndk\"",
            "Caused by: android.view.WindowManager\$BadTokenException: Unable to add window",
            "GET /Films/2024/clip.mkv HTTP/1.1",
        )) assertEquals(line, LogSecrets.hide(line))
    }

    @Test
    fun aLinkIsNamedWithoutItsQuery() {
        val link = "http://u:pw@h:8099/a/My%20film.mp4?token=abc/de"
        for ((title, address, wanted) in listOf(
            Triple("de", link, "My film.mp4"),   // (all that follows the last "/")
            Triple("clip.mp4?token=abc", "http://h/clip.mp4?token=abc", "clip.mp4"),
            Triple("a b.mp4?t=x y", "http://h/a%20b.mp4?t=x%20y", "a b.mp4"),
            Triple("a%20b.mp4?t=x", "http://h/a%20b.mp4?t=x", "a b.mp4"),
            Triple("?token=abc", "http://u:pw@h:8099/?token=abc", "h:8099"),
            Triple("u:pw@h?token=abc", "http://u:pw@h?token=abc", "h"),
            Triple("100%?t=x", "http://h/100%?t=x", "100%"),
            // (no name in the path: the app's title was the address, cut at its last ".")
            Triple("http://u:pw@10.0.2", "http://u:pw@10.0.2.2:8099/", "10.0.2.2:8099"), Triple("rtsp://u:pw@cam", "rtsp://u:pw@cam", "cam"),
            // a name of its own, a file, a link without a query: as they are
            Triple("My film", link, "My film"), Triple("What? Where?", link, "What? Where?"),
            Triple("a?b.mp4", "file:///sdcard/a%3Fb.mp4", "a?b.mp4"), Triple("clip.mp4", "http://h/clip.mp4", "clip.mp4"),
        )) assertEquals(wanted, LogSecrets.nameOf(title, address))
        assertEquals(null, LogSecrets.nameOf(null, link))
    }

    @Test
    fun anOlderLogIsCleaned() {
        val file = java.io.File.createTempFile("vlc_logcat_", ".log")
        file.writeText("open http://u:pw@h/a?token=abc\né\n")
        LogSecrets.hideIn(file)
        assertEquals("open http://*@h/a?token=*\né\n", file.readText())
        file.delete()
    }

    @Test
    fun aLongLineIsRead() {
        for (piece in listOf("a:b ", "://", "@", "http://a:b@", "/live/", "?a=", "token", "&", "a1", "'", "(a:", "GET /", "location='", "a1b2c3d4e5/")) {
            val start = System.nanoTime()
            val hidden = LogSecrets.hide(piece.repeat(4096 / piece.length))
            assertFalse(hidden.isEmpty())
            assertTrue(piece, System.nanoTime() - start < 1_000_000_000L)
        }
    }
}
