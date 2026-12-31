package org.videolan.vlc.cast

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URL
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** VLC Redesign, casting to DLNA TVs. Every device, name and address here is made up. */
class DlnaTest {

    private val place = URI("http://192.0.2.7:9197/dmr")

    private fun description(control: String = "/control/av", type: String = "MediaRenderer:1", name: String = "Test TV", head: String = "") =
            "<?xml version=\"1.0\"?>$head<root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device>" +
                    "<deviceType>urn:schemas-upnp-org:device:$type</deviceType><friendlyName>$name</friendlyName><UDN>uuid:test-1</UDN>" +
                    "<serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>$control</controlURL></service>" +
                    "<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType><controlURL>control/rc</controlURL></service>" +
                    "</serviceList></device></root>"

    // ---- the search

    private fun answer(location: String) = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLocation: $location\r\nST: x\r\n\r\n"

    @Test
    fun theDeviceThatAnsweredDescribesItself() {
        assertEquals(place, Dlna.locationOf(answer("http://192.0.2.7:9197/dmr"), "192.0.2.7"))
        // another machine, another protocol, a sign-in in the address, something that is no answer
        assertNull(Dlna.locationOf(answer("http://192.0.2.8:9197/dmr"), "192.0.2.7"))
        assertNull(Dlna.locationOf(answer("https://192.0.2.7/dmr"), "192.0.2.7"))
        assertNull(Dlna.locationOf(answer("file:///etc/hosts"), "192.0.2.7"))
        assertNull(Dlna.locationOf(answer("http://a:b@192.0.2.7/dmr"), "192.0.2.7"))
        assertNull(Dlna.locationOf("NOTIFY * HTTP/1.1\r\nLOCATION: http://192.0.2.7/dmr\r\n\r\n", "192.0.2.7"))
        assertNull(Dlna.locationOf("", "192.0.2.7"))
    }

    // ---- the description

    @Test
    fun aRendererIsRead() {
        val d = Dlna.device(description(), place)!!
        assertEquals("Test TV", d.name)
        assertEquals("192.0.2.7", d.host)
        assertEquals(URI("http://192.0.2.7:9197/control/av"), d.transport.control)
        assertEquals(URI("http://192.0.2.7:9197/control/rc"), d.rendering!!.control)
        assertNull(d.connection)
    }

    @Test
    fun whatIsNoRendererIsLeftOut() {
        assertNull(Dlna.device(description(type = "MediaServer:1"), place))
        assertNull(Dlna.device(description(name = ""), place))
        assertNull(Dlna.device("not xml", place))
        // the commands would go to another machine
        assertNull(Dlna.device(description(control = "http://198.51.100.1/control"), place))
        assertNull(Dlna.device(description(control = "ftp://192.0.2.7/control"), place))
    }

    @Test
    fun documentTypesAreRefused() {
        assertNull(Dlna.device(description(head = "<!DOCTYPE root SYSTEM \"http://198.51.100.1/x\">"), place))
        assertNull(Dlna.parse("<!doctype a [<!entity b \"c\">]><a>&b;</a>"))
    }

    @Test
    fun aNameIsOneLineOfPlainText() {
        assertEquals("Test TV", Dlna.device(description(name = "\u202ETest\n TV\u200B"), place)!!.name)
        assertEquals(80, Dlna.device(description(name = "x".repeat(500)), place)!!.name.length)
    }

    // ---- commands

    @Test
    fun times() {
        assertEquals("0:00:00", Dlna.time(-5))
        assertEquals("1:02:03", Dlna.time(3723999))
        assertEquals(3723000L, Dlna.ms("1:02:03"))
        assertEquals(3723250L, Dlna.ms("01:02:03.25"))
        assertEquals(1000L, Dlna.ms("0:00:01.0/30"))
        assertEquals(-1L, Dlna.ms("NOT_IMPLEMENTED"))
        assertEquals(-1L, Dlna.ms(null))
        assertEquals(-1L, Dlna.ms(""))
    }

    @Test
    fun aTitleCannotBreakOut() {
        val didl = Dlna.metadata("http://192.0.2.1/x?a=1&b=2", "A <b> & \"c\"\u0001", "video/mp4", 5, 61000)
        val root = Dlna.parse(didl)!!
        assertEquals("A <b> & \"c\"", root.getElementsByTagNameNS("*", "title").item(0).textContent.trim())
        assertEquals("http://192.0.2.1/x?a=1&b=2", root.getElementsByTagNameNS("*", "res").item(0).textContent)
        assertTrue(didl.contains("duration=\"0:01:01\""))
        assertNotNull(Dlna.parse(Dlna.envelope("urn:x:service:AVTransport:1", "SetAVTransportURI", listOf("CurrentURIMetaData" to didl))))
    }

    @Test
    fun theKindTheDeviceListsIsTheOneAnnounced() {
        val sink = "http-get:*:audio/mpeg:*,http-get:*:video/x-mkv:DLNA.ORG_PN=X, http-get:*:video/mp4:*"
        assertEquals("video/x-mkv", Dlna.kind(Dlna.kinds("a.b.MKV"), sink))
        assertEquals("video/x-matroska", Dlna.kind(Dlna.kinds("a.mkv"), ""))
        assertEquals("video/x-matroska", Dlna.kind(Dlna.kinds("a.mkv"), null))
        assertTrue(Dlna.kinds("no extension").isEmpty())
    }

    /** answers one request with [answer], gives what was asked */
    private fun once(answer: String, block: (URI) -> Unit): String {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        var asked = ""
        val t = thread {
            server.accept().use { s ->
                val input = s.getInputStream()
                val text = StringBuilder()
                while (!text.endsWith("\r\n\r\n")) text.append(input.read().toChar())
                val size = Regex("(?i)content-length: (\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: 0
                repeat(size) { text.append(input.read().toChar()) }
                asked = text.toString()
                try { s.getOutputStream().write(answer.toByteArray()) } catch (_: IOException) {}
            }
        }
        try { block(URI("http://127.0.0.1:${server.localPort}/c")) } finally { t.join(5000); server.close() }
        return asked
    }

    private fun reply(status: String, body: String) = "HTTP/1.1 $status\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"

    @Test
    fun aCommandAndItsAnswer() {
        val asked = once(reply("200 OK", "<s:Envelope xmlns:s=\"e\"><s:Body><u:GetTransportInfoResponse xmlns:u=\"t\">" +
                "<CurrentTransportState>PLAYING</CurrentTransportState></u:GetTransportInfoResponse></s:Body></s:Envelope>")) {
            assertEquals("PLAYING", Dlna.call(DlnaService("urn:schemas-upnp-org:service:AVTransport:1", it), "GetTransportInfo")["CurrentTransportState"])
        }
        assertTrue(asked.startsWith("POST /c "))
        assertTrue(asked.contains("\"urn:schemas-upnp-org:service:AVTransport:1#GetTransportInfo\""))
        assertTrue(asked.contains("<InstanceID>0</InstanceID>"))
    }

    @Test
    fun aRefusalSaysItsNumber() {
        var code = 0
        once(reply("500 Internal Server Error", "<e><detail><UPnPError xmlns=\"c\"><errorCode>701</errorCode></UPnPError></detail></e>")) {
            try { Dlna.call(DlnaService("urn:x:service:AVTransport:1", it), "Pause") } catch (e: DlnaRefusal) { code = e.code }
        }
        assertEquals(701, code)
    }

    @Test
    fun aRedirectIsNotFollowedAndAFloodEnds() {
        var code = 0
        once("HTTP/1.1 302 Found\r\nLocation: http://198.51.100.1/\r\nContent-Length: 0\r\n\r\n") {
            try { Dlna.http(it) } catch (e: DlnaRefusal) { code = e.code }
        }
        assertEquals(302, code)
        var ended = false
        once(reply("200 OK", "x".repeat(300 * 1024))) { try { Dlna.http(it) } catch (e: IOException) { ended = true } }
        assertTrue(ended)
    }

    @Test
    fun answersOfEveryShapeAndNoEndlessOne() {
        once("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n2;x=y\r\nde\r\n0\r\n\r\n") { assertEquals("abcde", Dlna.http(it)) }
        once("HTTP/1.0 200 OK\r\n\r\nto the end") { assertEquals("to the end", Dlna.http(it)) }
        for (bad in listOf("HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nshort", "HTTP/1.1 200 OK\r\nX: " + "x".repeat(20_000) + "\r\n\r\n", "hello\r\n\r\n")) {
            var ended = false
            once(bad) { try { Dlna.http(it) } catch (e: IOException) { ended = true } }
            assertTrue(bad.take(40), ended)
        }
        // a device that never finishes its headers
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) { try { server.accept().getOutputStream().let { o -> while (true) { o.write('x'.code); Thread.sleep(50) } } } catch (_: IOException) {} }
            val from = System.nanoTime()
            var ended = false
            try { Dlna.http(URI("http://127.0.0.1:${server.localPort}/"), limit = 500L) } catch (e: IOException) { ended = true }
            assertTrue(ended && System.nanoTime() - from < 3_000_000_000L)
        }
    }

    @Test
    fun xmlOfTooManyElementsIsNotRead() {
        assertNull(Dlna.parse("<a>".repeat(3000) + "</a>".repeat(3000)))
        assertNull(Dlna.device(description(control = "http://192.0.2.7:70000/c"), place))
    }

    // ---- the file

    @Test
    fun ranges() {
        assertEquals(0L..99L, DlnaFileServer.range("bytes=0-", 100))
        assertEquals(10L..19L, DlnaFileServer.range("bytes=10-19", 100))
        assertEquals(10L..99L, DlnaFileServer.range("bytes=10-5000", 100))
        assertEquals(95L..99L, DlnaFileServer.range("bytes=-5", 100))
        assertEquals(0L..99L, DlnaFileServer.range("bytes=-500", 100))
        for (out in listOf("bytes=100-", "bytes=-0")) assertTrue(out, DlnaFileServer.range(out, 100)!!.isEmpty())
        for (bad in listOf("bytes=20-10", "bytes=-", "bytes=0-1,5-6", "items=0-1", "bytes=a-b", "bytes=99999999999999999999-"))
            assertNull(bad, DlnaFileServer.range(bad, 100))
    }

    private val bytes = ByteArray(200_000) { (it * 31 + it / 256).toByte() }
    private val file = object : DlnaFileServer.Source {
        override val size = bytes.size.toLong()
        override fun open(from: Long) = ByteArrayInputStream(bytes, from.toInt(), bytes.size - from.toInt())
    }

    private fun get(address: String, method: String = "GET", range: String? = null): HttpURLConnection =
            (URL(address).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 3000
                readTimeout = 3000
                if (range != null) setRequestProperty("Range", range)
            }

    @Test
    fun theFileAndNothingElse() {
        val s = DlnaFileServer(file, "video/mp4", "mp4", InetAddress.getLoopbackAddress()) { it.isLoopbackAddress }
        s.use {
            val at = "http://127.0.0.1:${s.port}"
            assertTrue(s.path.matches(Regex("/[0-9a-f]{32}\\.mp4")))
            get(at + s.path).let {
                assertEquals(200, it.responseCode)
                assertEquals("video/mp4", it.contentType)
                assertEquals(Dlna.FEATURES, it.getHeaderField("contentFeatures.dlna.org"))
                assertArrayEquals(bytes, it.inputStream.readBytes())
            }
            get(at + s.path, range = "bytes=1000-1999").let {
                assertEquals(206, it.responseCode)
                assertEquals("bytes 1000-1999/200000", it.getHeaderField("Content-Range"))
                assertArrayEquals(bytes.copyOfRange(1000, 2000), it.inputStream.readBytes())
            }
            get(at + s.path, "HEAD").let {
                assertEquals(200, it.responseCode)
                assertEquals("200000", it.getHeaderField("Content-Length"))
            }
            assertEquals(416, get(at + s.path, range = "bytes=200000-").responseCode)
            assertEquals(200, get(at + s.path, range = "bytes=0-1,5-6").responseCode)
            assertEquals(404, get("$at/").responseCode)
            assertEquals(404, get("$at/../../etc/hosts").responseCode)
            assertEquals(404, get(at + s.path + "x").responseCode)
            assertEquals(405, get(at + s.path, "DELETE").responseCode)
        }
        // the cast is over: nobody answers
        var gone = false
        try { get("http://127.0.0.1:${s.port}${s.path}").responseCode } catch (e: IOException) { gone = true }
        assertTrue(gone)
        s.close()
    }

    @Test
    fun anotherMachineGetsNothing() {
        DlnaFileServer(file, "video/mp4", "mp4", InetAddress.getLoopbackAddress()) { false }.use { s ->
            var refused = false
            try { get("http://127.0.0.1:${s.port}${s.path}").responseCode } catch (e: IOException) { refused = true }
            assertTrue(refused)
        }
    }

    // ---- a stream

    /** a channel: endless, and only its newest reader gets it */
    private class Channel : DlnaFileServer.Source {
        val opened = java.util.concurrent.atomic.AtomicInteger()
        @Volatile var closed = false
        override val size = -1L
        override fun open(from: Long): java.io.InputStream {
            val n = opened.incrementAndGet()
            return object : java.io.InputStream() {
                override fun read() = n
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (closed) return -1
                    Thread.sleep(2)
                    b.fill(n.toByte(), off, off + minOf(len, 500))
                    return minOf(len, 500)
                }
            }
        }
        override fun close() { closed = true }
    }

    @Test
    fun aStreamHasNoPlacesAndOneReader() {
        val channel = Channel()
        DlnaFileServer(channel, "video/mpeg", "", InetAddress.getLoopbackAddress()) { it.isLoopbackAddress }.use { s ->
            val at = "http://127.0.0.1:${s.port}${s.path}"
            get(at, "HEAD").let {
                assertEquals(200, it.responseCode)
                assertNull(it.getHeaderField("Content-Length"))
                assertNull(it.getHeaderField("Accept-Ranges"))
                assertEquals(Dlna.FEATURES_STREAM, it.getHeaderField("contentFeatures.dlna.org"))
            }
            assertEquals("asking about it does not start it", 0, channel.opened.get())
            val first = get(at, range = "bytes=0-").also { assertEquals(200, it.responseCode) }.inputStream
            assertEquals(1, first.read())
            // the TV asks again: the connection before ends, the stream begins again
            val second = get(at).inputStream
            assertEquals(2, second.read())
            var over = false
            try { while (first.read() >= 0) Unit; over = true } catch (e: IOException) { over = true }
            assertTrue(over)
        }
        assertTrue(channel.closed)
    }

    @Test
    fun aStreamThatEndsStaysOpenForWhatTheTvStillShows() {
        val film = object : DlnaFileServer.Source {
            override val size = -1L
            override fun open(from: Long) = ByteArrayInputStream(ByteArray(3) { 7 })
        }
        DlnaFileServer(film, "video/mpeg", "", InetAddress.getLoopbackAddress()) { it.isLoopbackAddress }.use { s ->
            val input = get("http://127.0.0.1:${s.port}${s.path}").inputStream
            repeat(3) { assertEquals(7, input.read()) }
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (s.streamEnded == null) { assertTrue(System.nanoTime() < until); Thread.sleep(5) }
            val end = java.util.concurrent.CompletableFuture.supplyAsync { input.read() }
            Thread.sleep(300)
            assertFalse("the end waits for the TV to be through", end.isDone)
            s.endStream()
            assertEquals(-1, end.get(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun aStreamIsAnnouncedWithoutASize() {
        val didl = Dlna.metadata("http://192.0.2.1/x", "News", "video/mpeg", -1L, 0L)
        assertFalse(didl, didl.contains("size="))
        assertFalse(didl, didl.contains("duration="))
        assertTrue(didl, didl.contains("http-get:*:video/mpeg:DLNA.ORG_OP=00"))
    }

    @Test
    fun aChannelIsStoppedByAPauseAndBegunAgain() {
        // (a TV that never says where it is in it)
        val tv = Tv(still = true); val heard = Heard(); val s = session(tv, heard)
        s.open(DlnaPlayback.Media("News", "", null, 0L, true) { Channel() }, 0L, false)
        heard.wait("playing")
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (heard.all.toList().none { it.startsWith("time ") && it.substring(5).toLong() >= 300L }) { assertTrue("the time stands still", System.nanoTime() < until); Thread.sleep(5) }
        val first = tv.address
        s.seek(42_000L)
        s.pause()
        heard.wait("paused")
        assertEquals("STOPPED", tv.state)
        assertFalse("Pause" in tv.asked)
        Thread.sleep(300)
        assertFalse("a pause is not its end", "ended" in heard.all)
        heard.all.clear()
        s.play()
        heard.wait("playing")
        assertTrue(first != tv.address)
        s.close()
    }

    @Test
    fun anotherPlaceInAStreamIsAnotherStartOfIt() {
        val tv = Tv(length = "0:00:00"); val heard = Heard(); val s = session(tv, heard)
        val from = Collections.synchronizedList(ArrayList<Long>())
        val film = DlnaPlayback.Media("Film", "", null, 0L, true) { from.add(it); Channel() }
        s.open(film, 5_000L, false)
        heard.wait("time 6000")
        film.length = 90_000L
        heard.wait("length 90000")
        s.seek(60_000L)
        heard.wait("time 61000")
        assertEquals(listOf(5_000L, 60_000L), from.toList())
        assertTrue(tv.asked.toList().none { it.startsWith("Seek") })
        // (a film is paused by the TV itself, and stays paused at another place)
        s.pause()
        heard.wait("paused")
        assertTrue("Pause" in tv.asked)
        Thread.sleep(60)
        val plays = tv.asked.toList().count { it == "Play" }
        // (a dragged bar asks more than once, and the TV has said STOPPED in between)
        s.seek(40_000L)
        Thread.sleep(200)
        s.seek(30_000L)
        Thread.sleep(200)
        assertEquals(plays, tv.asked.toList().count { it == "Play" })
        s.play()
        heard.wait("time 31000")
        s.close()
    }

    @Test
    fun aStreamPlayedPastItsLengthIsAChannel() {
        val tv = Tv(length = "0:00:00"); val heard = Heard(); val s = session(tv, heard)
        val live = DlnaPlayback.Media("Live", "", null, 20_000L, true) { Channel() }
        s.open(live, 30_000L, false)
        heard.wait("length 0")
        assertTrue(live.endless)
        assertEquals(0L, live.length)
        s.pause()
        heard.wait("paused")
        assertTrue("Pause" !in tv.asked.toList())
        s.close()
    }

    @Test
    fun aStreamThatEndedClosesWhenTheTvIsThrough() {
        // the TV says PLAYING with a still time; TRANSITIONING; no time at all; a time that runs past the length
        for (kind in listOf("still", "loading", "no time", "past")) {
            val tv = Tv(reads = true).apply {
                dryAt = if (kind == "past") 17 else 10
                if (kind == "loading") dryState = "TRANSITIONING"
                noTime = kind == "no time"
            }
            val heard = Heard(); val s = session(tv, heard)
            val film = DlnaPlayback.Media("Film", "", null, if (kind == "no time") 600_000L else 10_000L, true) {
                object : DlnaFileServer.Source {
                    override val size = -1L
                    override fun open(from: Long) = ByteArrayInputStream(ByteArray(3) { 7 })
                }
            }
            s.open(film, 0L, false)
            heard.wait("ended")
            assertFalse("$kind: ${heard.all}", "length 0" in heard.all)
            assertFalse(kind, film.endless)
            s.close()
        }
    }

    // ---- the session, with a made-up TV

    private class Tv(val length: String = "0:01:00", val still: Boolean = false, val reads: Boolean = false) {
        /** it has no more to show from this second on (-1: never), what it says then, and whether it says a time */
        @Volatile var dryAt = -1
        @Volatile var dryState = "PLAYING"
        @Volatile var noTime = false
        @Volatile var state = "STOPPED"
        @Volatile var at = 0
        @Volatile var refuse = emptySet<String>()
        @Volatile var gone = false
        @Volatile var broken = false
        @Volatile var address = ""
        @Volatile var busyPlays = 0
        var loseSeeks = 0
        val asked: MutableList<String> = Collections.synchronizedList(ArrayList())

        fun call(service: DlnaService, action: String, args: Array<out Pair<String, String>>): Map<String, String> {
            if (gone) throw IOException("no answer")
            val a = args.toMap()
            asked.add(action + (a["Target"]?.let { " $it" } ?: ""))
            if (broken && action == "Stop") throw IllegalStateException("not an I/O fault")
            if (action in refuse) throw DlnaRefusal(701, action)
            return when (action) {
                "SetAVTransportURI" -> emptyMap<String, String>().also { at = 0; address = a["CurrentURI"]!! }
                "Play" -> if (busyPlays > 0) { busyPlays--; throw DlnaRefusal(705, action) } else emptyMap<String, String>().also {
                    state = "PLAYING"
                    // (it takes the stream, and stops when the connection ends)
                    if (reads) kotlin.concurrent.thread {
                        try { java.net.URL(address).openStream().use { while (it.read() >= 0) Unit } } catch (_: IOException) {}
                        state = "STOPPED"
                    }
                }
                "Pause" -> emptyMap<String, String>().also { state = "PAUSED_PLAYBACK" }
                "Stop" -> emptyMap<String, String>().also { state = "STOPPED" }
                "Seek" -> emptyMap<String, String>().also { if (loseSeeks > 0) loseSeeks-- else at = (Dlna.ms(a["Target"]) / 1000).toInt() }
                "GetTransportInfo" -> mapOf("CurrentTransportState" to if (state == "PLAYING" && dryAt in 0..at) dryState else state)
                "GetPositionInfo" -> { if (state == "PLAYING" && !still && at != dryAt) at++; mapOf("TrackDuration" to length, "RelTime" to Dlna.time(if (noTime) 0L else at * 1000L)) }
                else -> emptyMap()
            }
        }
    }

    private class Heard : DlnaPlayback.Listener {
        val all: MutableList<String> = Collections.synchronizedList(ArrayList())
        override fun playing() { all.add("playing") }
        override fun paused() { all.add("paused") }
        override fun time(ms: Long) { all.add("time $ms") }
        override fun length(ms: Long) { all.add("length $ms") }
        override fun ended() { all.add("ended") }
        override fun lost() { all.add("lost") }
        fun wait(what: String) {
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (what !in all.toList()) {
                assertTrue("$what never came: $all", System.nanoTime() < until)
                Thread.sleep(5)
            }
        }
    }

    private val device = DlnaDevice("uuid:test-1", "Test TV", "127.0.0.1", true,
            DlnaService("urn:schemas-upnp-org:service:AVTransport:1", place), null, null)
    private val media = DlnaPlayback.Media("Test", "test.mp4", null, 60_000L) { file }

    private fun session(tv: Tv, heard: Heard) = DlnaPlayback(device, heard, null, 20L) { s, a, p -> tv.call(s, a, p) }

    @Test
    fun playPauseSeekStop() {
        val tv = Tv(); val heard = Heard(); val s = session(tv, heard)
        s.open(media, 0L, false)
        heard.wait("playing")
        heard.wait("length 60000")
        heard.wait("time 3000")
        s.pause()
        heard.wait("paused")
        heard.all.clear()
        s.play()
        heard.wait("playing")
        s.seek(42_000L)
        heard.wait("time 42000")
        assertTrue("Seek 0:00:42" in tv.asked)
        s.stop()
        Thread.sleep(150)
        assertEquals("STOPPED", tv.state)
        assertFalse("a stop asked for here is not the end of the media", "ended" in heard.all)
        s.close()
    }

    @Test
    fun itGoesOnWhereThePhoneWas() {
        val tv = Tv(); val heard = Heard(); val s = session(tv, heard)
        s.open(media, 30_000L, false)
        heard.wait("time 31000")
        // (the TV's own start is never shown: the bar does not jump back to 0)
        assertTrue(heard.all.toString(), heard.all.filter { it.startsWith("time ") }.all { it.substring(5).toLong() >= 30_000L })
        // Play first: a TV refuses to seek before it plays
        assertTrue(tv.asked.indexOf("Play") < tv.asked.indexOf("Seek 0:00:30"))
        s.close()
    }

    @Test
    fun aPlaceTheTvLosesIsAskedForOnceMore() {
        for (lost in listOf(1, 9)) {
            val tv = Tv(still = true).apply { loseSeeks = lost }; val heard = Heard(); val s = session(tv, heard)
            s.open(media, 30_000L, false)
            heard.wait("time 30000")
            Thread.sleep(500)
            assertEquals(2, tv.asked.toList().count { it == "Seek 0:00:30" })
            assertEquals(if (lost == 1) "time 30000" else "time 0", heard.all.toList().last { it.startsWith("time ") })
            s.close()
        }
    }

    @Test
    fun openedPausedItWaitsForPlay() {
        val tv = Tv(); val heard = Heard(); val s = session(tv, heard)
        s.open(media, 0L, true)
        heard.wait("paused")
        Thread.sleep(400)
        assertFalse("Play" in tv.asked)
        assertFalse("ended" in heard.all)
        s.play()
        heard.wait("playing")
        s.close()
    }

    @Test
    fun aTvThatIsBusyWithTheAddressIsAskedAgain() {
        val tv = Tv().apply { busyPlays = 3 }; val heard = Heard(); val s = session(tv, heard)
        s.open(media, 0L, false)
        heard.wait("playing")
        s.close()
    }

    @Test
    fun theEndAndARefusalAndAGoneTv() {
        Tv().let { tv ->
            val heard = Heard(); val s = session(tv, heard)
            s.open(media, 0L, false)
            heard.wait("playing")
            tv.state = "STOPPED"
            heard.wait("ended")
            Thread.sleep(100)
            assertEquals("the end is said once", 1, heard.all.count { it == "ended" })
            s.close()
        }
        Tv().apply { refuse = setOf("SetAVTransportURI") }.let { tv ->
            val heard = Heard(); val s = session(tv, heard)
            s.open(media, 0L, false)
            heard.wait("ended")
            assertFalse("Play" in tv.asked)
            s.close()
        }
        Tv().let { tv ->
            val heard = Heard(); val s = session(tv, heard)
            s.open(media, 0L, false)
            heard.wait("playing")
            tv.gone = true
            heard.wait("lost")
            s.close()
        }
        Heard().let { heard ->
            val s = session(Tv(), heard)
            s.open(DlnaPlayback.Media("Test", "gone.mp4", null, 0L) { throw IOException("no such file") }, 0L, false)
            heard.wait("ended")
            s.close()
        }
    }

    @Test
    fun theFileIsServedForTheTimeOfTheCast() {
        val tv = Tv(); val heard = Heard(); val s = session(tv, heard)
        s.open(media, 0L, false)
        heard.wait("playing")
        assertArrayEquals(bytes, get(tv.address).inputStream.readBytes())
        // (also when the TV's Stop goes wrong in a way nobody expects)
        tv.broken = true
        s.close()
        var gone = false
        for (i in 0..100) if (!gone) try { get(tv.address).responseCode; Thread.sleep(20) } catch (e: IOException) { gone = true }
        assertTrue(gone)
    }

    @Test
    fun aTvThatNeverSaysWhereItIsPlaysAndOneThatOnlyRefusesIsGone() {
        val tv = Tv().apply { refuse = setOf("GetPositionInfo") }; val heard = Heard(); val s = session(tv, heard)
        s.open(media, 0L, false)
        heard.wait("playing")
        Thread.sleep(300)
        val counted = heard.all.last { it.startsWith("time ") }.substring(5).toLong()
        assertTrue("counted $counted", counted in 150L..1500L)
        tv.refuse = setOf("GetPositionInfo", "GetTransportInfo")
        heard.wait("lost")
        s.close()
    }

    @Test
    fun theNextMediaIsNotEndedByTheOneBefore() {
        val tv = Tv(); val heard = Heard(); val s = session(tv, heard)
        s.open(media, 0L, false)
        heard.wait("playing")
        heard.all.clear()
        s.open(media, 0L, false)
        heard.wait("playing")
        heard.wait("time 2000")
        assertFalse("ended" in heard.all)
        s.close()
        // (nothing after the cast is over, and no fault)
        s.play()
        s.seek(5L)
    }
}
