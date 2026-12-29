package org.videolan.vlc.livetv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.StringWriter

/**
 * VLC Redesign, Live TV accounts (TvAccounts): every type's Sign in / Test, channels and guide, its requests answered
 * from saved answers (test/fixtures/livetv/tvaccounts: the same fixtures as the Samsung TV app's, written from the
 * servers' API documents and what they answered), no network.
 */
class TvAccountsTest {

    private val calls = ArrayList<TvRequest>()
    private var routes: List<Pair<String, (TvRequest) -> TvAnswer>> = emptyList()

    private fun fixture(name: String): String = listOf("test/fixtures/livetv/tvaccounts/$name", "application/vlc-android/test/fixtures/livetv/tvaccounts/$name")
        .map { File(it) }.first { it.exists() }.readText()

    private fun ok(name: String): (TvRequest) -> TvAnswer = { TvAnswer(200, fixture(name)) }

    @Before
    fun setUp() {
        TvAccounts.http = { r ->
            calls.add(r)
            routes.firstOrNull { r.url.contains(it.first) }?.second?.invoke(r) ?: TvAnswer(404, "")
        }
        TvAccounts.deviceId = "test-device"
        TvAccounts.pollMs = 1
    }

    @After
    fun tearDown() {
        TvAccounts.http = { TvHttp.request(it) }
    }

    @Test
    fun theTypesAndTheirFields() {
        assertEquals(listOf("jellyfin", "emby", "tvheadend", "nextpvr", "channelsdvr", "hdhomerun", "schedulesdirect", "m3ulogin"), TvAccounts.TYPES.map { it.id })
        val sd = TvAccounts.type("schedulesdirect")!!
        assertTrue(sd.guideOnly)
        assertEquals(listOf("username", "password"), sd.fields.map { it.name })
        assertTrue(TvAccounts.type("jellyfin")!!.signsIn)
        assertFalse(TvAccounts.type("hdhomerun")!!.signsIn)
        assertTrue(TvAccounts.type("emby")!!.fields.first { it.name == "key" }.let { it.optional && it.secret })
    }

    @Test
    fun aTypedAddress() {
        assertEquals("http://192.168.1.5:8096", TvAccounts.address("192.168.1.5", "jellyfin"))
        assertEquals("http://nas.local:8920", TvAccounts.address("nas.local:8920/", "jellyfin"))
        // (the same as the Samsung TV app's)
        assertEquals("http://192.168.1.20:8089", TvAccounts.address("192.168.1.20", "channelsdvr"))
        assertEquals("http://tvh.home:9982", TvAccounts.address("tvh.home:9982/", "tvheadend"))
        assertEquals("http://192.168.1.30", TvAccounts.address("http://192.168.1.30", "hdhomerun"))
        assertEquals("https://media.example:8089", TvAccounts.address("https://media.example/", "channelsdvr"))
        assertEquals("http://192.168.1.30", TvAccounts.address("192.168.1.30", "hdhomerun"))
        assertEquals("http://box:9981", TvAccounts.address(" box ", "tvheadend"))
        assertEquals("http://box:8866", TvAccounts.address("box", "nextpvr"))
        assertEquals("http://[fe80::1]:8089", TvAccounts.address("http://[fe80::1]", "channelsdvr"))
        assertEquals("", TvAccounts.address("  ", "jellyfin"))
        // a login typed before the host: the type's port goes after the host
        assertEquals("http://bob:pw@192.0.2.5:8096", TvAccounts.address("http://bob:pw@192.0.2.5", "jellyfin"))
        assertEquals("http://bob:p@ss@tvh.home:9981", TvAccounts.address("bob:p@ss@tvh.home/", "tvheadend"))
        assertEquals("http://bob:pw@192.0.2.5:8000", TvAccounts.address("http://bob:pw@192.0.2.5:8000", "jellyfin"))
        // a password with a '/', a '?' or a '#' typed as it is: the port goes after the host all the same; no host, no port
        assertEquals("http://bob:pa/ss@192.0.2.5:8096", TvAccounts.address("http://bob:pa/ss@192.0.2.5", "jellyfin"))
        assertEquals("http://bob:pw?1@tvh.home:9981", TvAccounts.address("http://bob:pw?1@tvh.home", "tvheadend"))
        assertEquals("http://bob:pw#1@[fe80::1]:8089", TvAccounts.address("bob:pw#1@[fe80::1]", "channelsdvr"))
        assertEquals("http://bob:pw@", TvAccounts.address("http://bob:pw@", "tvheadend"))
        assertEquals("http://192.0.2.5:8089/web/user@mail.example", TvAccounts.address("http://192.0.2.5/web/user@mail.example", "channelsdvr"))
        // (a login behind a login: the port goes after the host, not inside the login)
        assertEquals("http://bob@mail.example:pa/ss@tv.example:8096", TvAccounts.address("http://bob@mail.example:pa/ss@tv.example", "jellyfin"))
        assertEquals("http://bob:p@ss:w/rd@tvh.home:9981", TvAccounts.address("bob:p@ss:w/rd@tvh.home", "tvheadend"))
    }

    @Test
    fun channelsDvr() {
        routes = listOf("/devices/ANY/channels.m3u" to ok("demo.m3u"))
        val a = TvAccount(address = "http://dvr:8089")
        assertEquals(TvCheckState.WORKS, TvAccounts.check("channelsdvr", a).state)
        val l = TvAccounts.load("channelsdvr", a)
        assertEquals(3, l.channels.size)
        assertEquals(listOf("http://dvr:8089/devices/ANY/guide/xmltv"), l.guides)
        assertFalse(l.jsonGuide)
        assertTrue(l.playlist.startsWith("#EXTM3U"))
    }

    @Test
    fun tvheadendWithTheAccount() {
        val m3u = "#EXTM3U\n#EXTINF:-1 tvg-id=\"one\",One\nhttp://tvh:9981/stream/channelid/1?profile=pass\n"
        routes = listOf("/playlist/channels" to { r -> if (r.auth?.password == "secret") TvAnswer(200, m3u) else TvAnswer(401, "") })
        val a = TvAccount(address = "http://tvh:9981", username = "demo", password = "secret")
        assertEquals(TvCheckState.SIGNED_IN, TvAccounts.check("tvheadend", a).state)
        val l = TvAccounts.load("tvheadend", a)
        // the player answers the server's sign-in from the address
        assertEquals("http://demo:secret@tvh:9981/stream/channelid/1?profile=pass", l.channels[0].url)
        assertEquals("http://tvh:9981/xmltv/channels", l.guides[0])
        assertEquals("demo", TvAccounts.authOf("tvheadend", a)!!.user)
        assertEquals(TvCheckState.WRONG, TvAccounts.check("tvheadend", TvAccount(address = "http://tvh:9981", username = "demo", password = "nope")).state)
        try { TvAccounts.load("tvheadend", TvAccount(address = "http://tvh:9981", username = "demo", password = "nope")); fail() } catch (e: TvAccountException) { assertTrue(e.refused) }
    }

    @Test
    fun tvheadendWithItsAccessCode() {
        routes = listOf("/playlist/auth/channels" to ok("demo.m3u"))
        val a = TvAccount(address = "http://tvh:9981", code = "ab c")
        val l = TvAccounts.load("tvheadend", a)
        assertEquals("http://tvh:9981/playlist/auth/channels?auth=ab%20c&profile=pass", calls.last().url)
        assertEquals("http://tvh:9981/xmltv/channels?auth=ab%20c", l.guides[0])
        assertEquals(null, calls.last().auth)
        assertEquals(null, TvAccounts.authOf("tvheadend", a))
    }

    @Test
    fun hdhomerun() {
        routes = listOf("/discover.json" to ok("hdhr-discover.json"), "/lineup.json" to ok("hdhr-lineup.json"), "api.hdhomerun.com/api/guide" to ok("hdhr-guide.json"))
        val a = TvAccount(address = "http://192.168.1.30")
        val c = TvAccounts.check("hdhomerun", a)
        assertEquals(TvCheckState.WORKS, c.state)
        assertEquals("Demo Tuner", c.user)
        val l = TvAccounts.load("hdhomerun", a)
        // (a DRM channel left out)
        assertTrue(l.channels.isNotEmpty())
        assertTrue(l.channels.none { it.name.isEmpty() })
        assertEquals("hdhr:2.1", l.channels[0].tvgId)
        assertEquals("http://192.168.1.30:5004/auto/v2.1", l.channels[0].url)
        assertEquals("HD", l.channels[0].group)
        assertEquals(2, l.channels[0].number)
        assertTrue(l.jsonGuide)
        assertEquals("demo-auth-123", l.token)
        a.token = l.token
        val g = TvAccounts.guide("hdhomerun", a, l.channels, 0, Long.MAX_VALUE)
        assertTrue(calls.last().url.endsWith("DeviceAuth=demo-auth-123"))
        assertEquals("hdhr:2.1", g[0].channel)
        assertEquals(1794124800L, g[0].start)
        assertEquals("Open Movie Night", g[0].title)
        val lineup = JSONArray(fixture("hdhr-lineup.json"))
        assertEquals((0 until lineup.length()).count { lineup.getJSONObject(it).optInt("DRM") != 1 }, l.channels.size)
    }

    @Test
    fun m3uWithASignIn() {
        val m3u = "#EXTM3U\n#EXTINF:-1,Demo One\nhttps://iptv.example/live/1.ts\n"
        routes = listOf("/get.php" to { r -> if (r.auth?.user == "me") TvAnswer(200, m3u) else TvAnswer(401, "") })
        val a = TvAccount(url = "https://iptv.example/get.php", guide = "https://iptv.example/xmltv.php", username = "me", password = "pw")
        assertEquals(TvCheckState.SIGNED_IN, TvAccounts.check("m3ulogin", a).state)
        // (a Test reads the list's start only: a 60 MB list read whole crashed the app with an OutOfMemoryError)
        assertTrue(calls.last().truncate)
        assertEquals(64 shl 10, calls.last().limit)
        val l = TvAccounts.load("m3ulogin", a)
        assertEquals("https://me:pw@iptv.example/live/1.ts", l.channels[0].url)
        assertEquals(listOf("https://iptv.example/xmltv.php"), l.guides)
        assertEquals(TvCheckState.WRONG, TvAccounts.check("m3ulogin", TvAccount(url = a.url, username = "else", password = "pw")).state)
    }

    @Test
    fun theHashesTheSignInsAskFor() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", TvHttp.md5(""))
        assertEquals("9e107d9d372bb6826bd81d3542a419d6", TvHttp.md5("The quick brown fox jumps over the lazy dog"))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", TvHttp.sha1("abc"))
        assertEquals(TvHttp.md5(":" + TvHttp.md5("1234") + ":np-salt"), TvAccounts.npLoginHash("1234", "np-salt"))
        // no PIN: NextPVR's default
        assertEquals(TvAccounts.npLoginHash("0000", "s"), TvAccounts.npLoginHash("", "s"))
    }

    @Test
    fun jellyfin() {
        routes = listOf(
            "/Users/AuthenticateByName" to { r -> if (JSONObject(r.body!!).optString("Pw") == "right") TvAnswer(200, fixture("jellyfin-auth.json")) else TvAnswer(401, "") },
            "/LiveTv/Channels" to ok("jellyfin-channels.json"),
            "/LiveTv/Programs" to ok("jellyfin-programs.json"))
        val a = TvAccount(address = "http://jf:8096", username = "demo", password = "right")
        val c = TvAccounts.check("jellyfin", a)
        assertEquals(TvCheckState.SIGNED_IN, c.state)
        assertEquals("Demo User", c.user)
        assertEquals("jf-token-abc", c.token)
        assertEquals("u-1234", c.userId)
        val auth = calls.last().headers["Authorization"]!!
        assertTrue(auth, auth.startsWith("MediaBrowser Client=\"Juxto%20Media%20Player\"") && auth.contains("DeviceId=\"test-device\""))
        val l = TvAccounts.load("jellyfin", a)
        assertEquals(listOf("jf:c1", "jf:c2"), l.channels.map { it.tvgId })
        assertEquals("http://jf:8096/Videos/c1/stream?static=true&ApiKey=jf-token-abc", l.channels[0].url)
        assertEquals("http://jf:8096/Items/c1/Images/Primary?tag=tag1&maxHeight=120", l.channels[0].logo)
        assertEquals("", l.channels[1].logo)
        assertEquals(101, l.channels[0].number)
        assertTrue(l.jsonGuide)
        assertTrue(calls.last().url.contains("userId=u-1234"))
        val g = TvAccounts.guide("jellyfin", a, l.channels, 1794124800, 1794211200)
        val body = JSONObject(calls.last().body!!)
        assertEquals("c1", body.getJSONArray("ChannelIds").getString(0))
        assertEquals("2026-11-08T08:00:00Z", body.getString("MinEndDate"))
        assertEquals("2026-11-09T08:00:00Z", body.getString("MaxStartDate"))
        assertEquals("u-1234", body.getString("UserId"))
        assertEquals("jf:c1", g[0].channel)
        assertEquals(TvAccounts.isoSeconds("2026-11-08T10:00:00Z"), g[0].start)
        assertEquals("Part One", g[0].subtitle)
        assertEquals(TvCheckState.WRONG, TvAccounts.check("jellyfin", TvAccount(address = "http://jf:8096", username = "demo", password = "wrong")).state)
    }

    @Test
    fun jellyfinQuickConnect() {
        var polls = 0
        routes = listOf(
            "/QuickConnect/Initiate" to ok("jellyfin-quickconnect-initiate.json"),
            "/QuickConnect/Connect" to { _ -> TvAnswer(200, JSONObject().put("Authenticated", ++polls >= 3).toString()) },
            "/Users/AuthenticateWithQuickConnect" to ok("jellyfin-auth.json"))
        val steps = ArrayList<TvCheck>()
        val c = TvAccounts.check("jellyfin", TvAccount(address = "http://jf:8096"), progress = { steps.add(it) })
        assertEquals(TvCheckState.CODE, steps.single().state)
        assertEquals("123456", steps.single().code)
        assertEquals(TvCheckState.SIGNED_IN, c.state)
        assertEquals("jf-token-abc", c.token)
        assertEquals(3, polls)
        assertTrue(calls.any { it.url.endsWith("/QuickConnect/Connect?secret=s3cr3t") })
    }

    /** the dialog closed while Quick Connect waits for its code: it stops asking (it asked for 5 minutes, holding it) */
    @Test
    fun jellyfinQuickConnectStoppedWhenTheDialogCloses() {
        var polls = 0
        val closing = java.util.concurrent.atomic.AtomicBoolean(false)
        routes = listOf(
            "/QuickConnect/Initiate" to ok("jellyfin-quickconnect-initiate.json"),
            "/QuickConnect/Connect" to { _ -> if (++polls == 2) closing.set(true); TvAnswer(200, JSONObject().put("Authenticated", false).toString()) })
        val c = TvAccounts.check("jellyfin", TvAccount(address = "http://jf:8096"), cancel = closing)
        assertEquals(TvCheckState.NO_ANSWER, c.state)
        assertEquals(2, polls)
    }

    @Test
    fun emby() {
        routes = listOf(
            "/emby/System/Info" to { r -> if (r.url.contains("api_key=good")) TvAnswer(200, fixture("emby-system.json")) else TvAnswer(401, "") },
            "/emby/Users/AuthenticateByName" to ok("emby-auth.json"),
            "/emby/LiveTv/Channels" to ok("emby-channels.json"),
            "/emby/LiveTv/Programs" to ok("emby-programs.json"))
        val byKey = TvAccount(address = "http://emby:8096", key = "good")
        val c = TvAccounts.check("emby", byKey)
        assertEquals(TvCheckState.WORKS, c.state)
        assertEquals("Demo Emby", c.user)
        assertEquals(TvCheckState.REFUSED, TvAccounts.check("emby", TvAccount(address = "http://emby:8096", key = "bad")).state)
        val signed = TvAccounts.check("emby", TvAccount(address = "http://emby:8096", username = "demo", password = "x"))
        assertEquals(TvCheckState.SIGNED_IN, signed.state)
        assertEquals("emby-token", signed.token)
        val l = TvAccounts.load("emby", byKey)
        assertEquals("http://emby:8096/emby/videos/e1/stream?static=true&api_key=good", l.channels[0].url)
        assertEquals("emby:e1", l.channels[0].tvgId)
        assertEquals("good", calls.last().headers["X-Emby-Token"])
        val g = TvAccounts.guide("emby", byKey, l.channels, 1794124800, 1794211200)
        assertTrue(calls.last().url.contains("ChannelIds=e1&MinEndDate="))
        assertEquals("Late Picture Show", g[0].title)
        assertEquals(7200L, g[0].stop - g[0].start)
    }

    @Test
    fun nextpvr() {
        routes = listOf(
            "method=session.initiate" to ok("nextpvr-initiate.json"),
            "method=session.login" to { r -> if (r.url.endsWith("md5=" + TvAccounts.npLoginHash("1234", "np-salt"))) TvAnswer(200, fixture("nextpvr-login-ok.json")) else TvAnswer(200, "{\"stat\":\"fail\"}") },
            // (channel.listings first: it starts as channel.list does)
            "method=channel.listings" to ok("nextpvr-listings.json"),
            "method=channel.list" to ok("nextpvr-channels.json"))
        val a = TvAccount(address = "http://npvr:8866", pin = "1234")
        assertEquals(TvCheckState.WORKS, TvAccounts.check("nextpvr", a).state)
        assertEquals(TvCheckState.WRONG, TvAccounts.check("nextpvr", TvAccount(address = "http://npvr:8866", pin = "9999")).state)
        val l = TvAccounts.load("nextpvr", a)
        assertEquals("npvr:7148", l.channels[0].tvgId)
        assertEquals("Llama Toons", l.channels[0].name)
        assertEquals("http://npvr:8866/live?channeloid=7148&client=juxto-test-device&sid=np-sid-1", l.channels[0].url)
        assertTrue(l.channels[0].logo.contains("method=channel.icon&channel_id=7148"))
        val g = TvAccounts.guide("nextpvr", a, l.channels, 1794124800, 1794211200)
        assertEquals("Toon Time", g[0].title)
        assertEquals("npvr:7148", g[0].channel)
        // (its answers in XML too)
        assertEquals("abc", TvAccounts.npValue("<rsp stat=\"ok\"><sid>abc</sid></rsp>", "sid"))
    }

    @Test
    fun schedulesDirect() {
        routes = listOf(
            "20141201/token" to { r -> if (JSONObject(r.body!!).optString("password") == TvHttp.sha1("pass")) TvAnswer(200, fixture("sd-token.json")) else TvAnswer(400, fixture("sd-invalid-user.json")) },
            "20141201/lineups/" to ok("sd-lineup.json"),
            "20141201/lineups" to ok("sd-lineups.json"),
            "20141201/schedules" to ok("sd-schedules.json"),
            "20141201/programs" to ok("sd-programs.json"))
        val a = TvAccount(username = "demo", password = "pass")
        val c = TvAccounts.check("schedulesdirect", a)
        assertEquals(TvCheckState.SIGNED_IN, c.state)
        assertEquals("f3fca79eb2f1c4b5a5e3a6f2c5d8e9a1", c.token)
        assertEquals(1794210000L, c.tokenUntil)
        assertTrue(calls.last().headers["User-Agent"]!!.startsWith("JuxtoMediaPlayer/"))
        assertEquals(TvCheckState.WRONG, TvAccounts.check("schedulesdirect", TvAccount(username = "demo", password = "nope")).state)
        val channels = listOf(Channel().also { it.name = "Demo Open Movies" }, Channel().also { it.name = "KBNY" }, Channel().also { it.name = "Elsewhere" })
        val g = TvAccounts.guide("schedulesdirect", a, channels, 1794124800, 1794211200)
        assertEquals(listOf("Open Movie Night", "Sintel"), g.map { it.title })
        assertEquals("Demo Open Movies", g[0].channel)
        assertEquals("The Second Hour", g[0].subtitle)
        assertEquals("A Blender open movie.", g[1].desc)
        assertEquals(5400L, g[1].stop - g[1].start)
        // (the stations of the channels by name and callsign)
        val m = TvAccounts.sdMatch(channels, JSONObject(fixture("sd-lineup.json")).getJSONArray("stations"))
        assertEquals(setOf("11111", "22222"), m.keys)
        assertEquals("KBNY", m["22222"]!![0].name)
        // its token kept: no sign-in again while it lasts
        calls.clear()
        TvAccounts.guide("schedulesdirect", TvAccount(username = "demo", password = "pass", token = "kept", tokenUntil = System.currentTimeMillis() / 1000 + 86400), channels, 1794124800, 1794211200)
        assertTrue(calls.none { it.url.endsWith("/token") })
        assertEquals("kept", calls.first().headers["token"])
    }

    @Test
    fun aGuideGivenAsJsonWrittenAsXmltv() {
        val out = StringWriter()
        TvAccounts.writeXmltv(listOf(TvProg("jf:c1", 1794124800, 1794128400, "News & <Weather>", "Part \"One\"", "Today.", "E2"),
            TvProg("jf:c1", 0, 0, "dropped")), out)
        val x = out.toString()
        assertTrue(x, x.contains("<channel id=\"jf:c1\">"))
        assertTrue(x, x.contains("<programme start=\"20261108080000 +0000\" stop=\"20261108090000 +0000\" channel=\"jf:c1\">"))
        assertTrue(x, x.contains("<title>News &amp; &lt;Weather&gt;</title>"))
        assertTrue(x, x.contains("<sub-title>Part &quot;One&quot;</sub-title>"))
        assertFalse(x.contains("dropped"))
    }

    @Test
    fun timesOfTheJsonApis() {
        assertEquals(1794168000L, TvAccounts.isoSeconds("2026-11-08T20:00:00.0000000Z"))
        assertEquals(1794168000L - 7200, TvAccounts.isoSeconds("2026-11-08T20:00:00+02:00"))
        assertEquals(0L, TvAccounts.isoSeconds("soon"))
        assertEquals("2026-11-08T20:00:00Z", TvAccounts.iso(1794168000L))
    }

    @Test
    fun tokenOnlyForItsOwnLogin() {
        val a = TvAccount(address = "http://jf:8096", username = "ann", password = "p", token = "t")
        assertTrue(a.sameLogin(TvAccount(address = "http://jf:8096", username = "ann", password = "p")))
        assertFalse(a.sameLogin(TvAccount(address = "http://other:8096", username = "ann", password = "p")))
        assertFalse(a.sameLogin(TvAccount(address = "http://jf:8096", username = "bob", password = "p")))
        assertFalse(a.sameLogin(TvAccount(address = "http://jf:8096", username = "ann", password = "p", pin = "1")))
    }

    @Test
    fun failuresTold() {
        routes = listOf("/discover.json" to { _ -> TvAnswer(0, "", "ConnectException") })
        assertEquals(TvCheckState.NO_ANSWER, TvAccounts.check("hdhomerun", TvAccount(address = "http://x")).state)
        assertEquals(TvCheckState.BUSY, TvAccounts.stateOf(TvAnswer(429, "")))
        assertEquals(TvCheckState.REFUSED, TvAccounts.stateOf(TvAnswer(403, "")))
        try { TvAccounts.load("jellyfin", TvAccount(address = "http://jf")); fail() } catch (e: TvAccountException) { assertTrue(e.refused) }
        assertNotNull(TvAccounts.withCredentials("http://a/b", "u@x", "p:w").let { assertEquals("http://u%40x:p%3Aw@a/b", it); it })
    }

    /** What a sign out leaves of an address: no login typed inside it, and nothing else of it changed. */
    @Test
    fun anAddressWithoutItsLogin() {
        for ((typed, left) in listOf(
            "http://bob:hunter22@tv.example:9981" to "http://tv.example:9981", "bob:hunter22@192.0.2.5:8096/x" to "192.0.2.5:8096/x",
            "http://bob:p@ss@tv.example/" to "http://tv.example/", "http://bob:pw?34@tv.example" to "http://tv.example",
            "http://bob:pw#34@tv.example/a" to "http://tv.example/a", "http://tv.example:9981/path?mail=a@b" to "http://tv.example:9981/path?mail=a@b",
            // digits after the ':' are a port: an address with no login keeps its host, whatever follows
            "http://tv.example:9981?x@y" to "http://tv.example:9981?x@y", "http://tv.example:9981#a@b" to "http://tv.example:9981#a@b",
            "http://tv.example:8080#a=b?c@d" to "http://tv.example:8080#a=b?c@d", "http://[::1]:8080?x@y" to "http://[::1]:8080?x@y",
            // a password with a '/' typed as it is; an empty user; only an '@'; a login before an IPv6 host; a scheme in capitals
            "http://bob:pa/ss@tv.example/x" to "http://tv.example/x", "http://@tv.example" to "http://tv.example", "@" to "",
            "http://bob:pw@[2001:db8::1]:8080/x" to "http://[2001:db8::1]:8080/x", "HTTP://bob:pw@tv.example" to "HTTP://tv.example",
            "http://bob%40mail:pw@tv.example" to "http://tv.example",
            // a password that starts with digits and holds a '?' typed as it is cannot be told from a port and a query:
            // a kept address is never cut on a guess
            "http://bob:12?34@tv.example" to "http://bob:12?34@tv.example",
            "http://tv.example?x@y" to "http://tv.example?x@y", "http://bob:hunter22@tv.example?mail=a@b" to "http://tv.example?mail=a@b",
            "http://[2001:db8::1]:8080" to "http://[2001:db8::1]:8080", "" to "",
            // a password that holds a '?' or a '#', with a '=' behind it too; an '@' of the query after a login or a port
            "http://bob:pw?a=b@tv.example" to "http://tv.example", "http://bob:pw#a=b@tv.example" to "http://tv.example",
            "http://bob:hunter22@tv.example?x@y" to "http://tv.example?x@y", "http://tv.example:9981?mail=a@b" to "http://tv.example:9981?mail=a@b",
            "http://[::1]?x@y" to "http://[::1]?x@y", "http://[2001:db8::1]:8080/x@y" to "http://[2001:db8::1]:8080/x@y",
            "http://tv.example:9981/live/bob@mail.example/1.ts" to "http://tv.example:9981/live/bob@mail.example/1.ts"))
            assertEquals(typed, left, TvAccounts.withoutLogin(typed))
        // a sign out cuts the query and the fragment too: a login can be typed there
        for ((typed, left) in listOf(
            "http://tv.example/get.php?username=bob&password=hunter22" to "http://tv.example/get.php",
            "http://bob:hunter22@tv.example:9981?token=abc" to "http://tv.example:9981", "http://tv.example:9981?x=1" to "http://tv.example:9981",
            // (a port for sure: the login stood before the host, or no '@' follows it)
            "http://bob:hunter22@tv.example:9981?x@y" to "http://tv.example:9981", "http://bob:pa/ss@tv.example:9981/x" to "http://tv.example:9981/x",
            "http://tv.example:9981/web/#/home" to "http://tv.example:9981/web/",
            "http://tv.example:9981" to "http://tv.example:9981", "http://bob:pw?a=b@tv.example" to "http://tv.example", "" to "",
            // digits, then a '/', a '?' or a '#', and an '@' behind them: a port and a path or a query, or the start of
            // a password. No part of a secret stays after a sign out: the host alone is kept in both readings
            "http://bob:12?34@tv.example" to "http://bob", "http://bob:2024#Summer@tv.example" to "http://bob",
            "http://bob:12/34@tv.example" to "http://bob", "bob:12/34@tv.example" to "bob",
            "http://tv.example:9981?x@y" to "http://tv.example", "http://tv.example:9981#x@y" to "http://tv.example",
            "http://tv.example:9981/path?mail=a@b" to "http://tv.example", "http://tv.example:9981/live/bob@mail.example" to "http://tv.example",
            "http://[::1]:8080?x@y" to "http://[::1]", "http://host:?x@y" to "http://host",
            // (the '//' of a scheme is no path behind an empty port; a ':' inside a path is no port)
            "http://tv.example?x@y" to "http://tv.example", "http://h/a:80?x@y" to "http://h/a:80",
            // (a '//' behind the digits is the same doubt)
            "http://bob:12//34@tv.example" to "http://bob",
            // a login before the host and a path with an '@' behind the port: the port is one for sure and stays, the
            // path goes (it would be the doubtful shape from then on); with no port the path is no doubt and stays
            "http://bob:pw@tv.example:9981/live/a@b" to "http://tv.example:9981", "http://bob:pw@tv.example/live/a@b" to "http://tv.example/live/a@b",
            // (no host: left as it was typed)
            "http://:80/x@y" to "http://:80/x@y",
            // (a login behind a login; brackets that are no IPv6 host: a '?' inside them starts the query)
            "http://bob:p@ss:w/rd@tv.example" to "http://tv.example", "http://[x?pw]:80/a@b" to "http://[x",
            // (a user's name that is an e-mail address, the password with a '/' or a '?' typed as it is; a second port)
            "http://bob@mail.example:pa/ss@tv.example:8096" to "http://tv.example:8096", "http://bob@mail.example:pa?ss@tv.example" to "http://tv.example",
            "http://bob:pw@tv.example:9981:1/x@y" to "http://y",
            // (a name alone before the host, digits and a path with an '@': the digits can be the start of its
            // password, so they go too)
            "http://bob@mail.example:2024/Summer@tv.example:8096" to "http://mail.example", "http://bob@tv.example:9981/live/a@b" to "http://tv.example",
            // (the '@' further on can stand behind a '?' or a '#' as well; after a login with a password the port
            // stays and the path goes)
            "http://bob@mail.example:2024?Summer@tv.example" to "http://mail.example", "http://bob@mail.example:2024#Summer@tv.example" to "http://mail.example",
            "http://bob@mail.example:7741/Sx1?Sx2@tv.example" to "http://mail.example", "http://bob:pw@tv.example:8096/a?x=b@c" to "http://tv.example:8096",
            "http://tv.example:9981" to "http://tv.example:9981", "" to "")) {
            assertEquals(typed, left, TvAccounts.signedOut(typed))
            // what it leaves is left as it is by a second sign out, and is no address to sign out of (the button goes)
            assertEquals(typed, left, TvAccounts.signedOut(left))
            assertFalse(typed, TvAccounts.holdsLogin(left))
        }
        // a kept address is never cut on that guess
        assertEquals("http://bob:12/34@tv.example", TvAccounts.withoutLogin("http://bob:12/34@tv.example"))
        // an address to sign out of: a login before the host, the doubtful shape, a query (a login, a token or a code
        // under any name), a login or a secret named in the fragment. A fragment of another kind is none, a '?' inside it too
        for ((typed, holds) in listOf(
            "http://bob:pw@tv.example" to true, "http://bob:12?34@tv.example" to true, "http://bob:12/34@tv.example" to true, "http://tv.example:9981?x@y" to true,
            "http://bob:12//34@tv.example" to true,
            "http://tv.example/get.php?username=bob&password=pw" to true, "http://tv.example:9981?token=abc" to true, "http://tv.example/#key=abc" to true,
            "http://tv.example/x?a=1&pass%77ord=pw" to true, "http://tv.example?pin=1234" to true, "http://tv.example/x?sid=abc#/home" to true,
            "http://tv.example:9981/path?page=2" to true, "http://tv.example/#/x?token=abc" to true, "http://tv.example/#a=%zz&token=abc" to true,
            // (an escape cut short before a '&': the fragment is read as typed, the '&' is not taken for a part of it)
            "http://tv.example/#x=%z&token=abc" to true,
            "http://192.0.2.4:8096/web/#/home" to false, "http://192.0.2.4:8096/web/#/home?tab=2" to false, "http://tv.example:9981" to false,
            "http://tv.example/live/a@b" to false, "http://:80/x@y" to false,
            "http://[2001:db8::1]:8080/x" to false, "" to false))
            assertEquals(typed, holds, TvAccounts.holdsLogin(typed))
        // an answer asked for before a sign out is not the account's own afterwards, also with no password to tell them apart
        val before = TvAccount(address = "http://tv.example", username = "bob")
        assertTrue(before.sameLogin(TvAccount(address = "http://tv.example", username = "bob")))
        assertFalse(before.sameLogin(TvAccount(address = "http://tv.example", username = "bob", signOuts = 1)))
    }

    @Test
    fun theHostIsReadBehindTheLogin() {
        // the host that names an account and that says which channel links get its sign-in: never a part of a password
        for ((url, host) in listOf(
            "http://bob:p@ssw0rd@tvh.home:9981" to "tvh.home", "http://bob:pw@TVH.home:9981/x" to "tvh.home",
            "http://bob:p@ss:w/rd@tvh.home" to "tvh.home", "http://tvh.home:9981/live/a@b" to "tvh.home",
            "http://tvh.home" to "tvh.home", "http://bob@tvh.home/playlist" to "tvh.home",
            // (an IPv6 host whole: two of them are not the same host)
            "http://[2001:db8::1]:9981/x" to "[2001:db8::1]", "http://bob:pw@[2001:db8::2]/x" to "[2001:db8::2]",
            "tvh.home:9981" to "", "" to ""))
            assertEquals(url, host, TvAccounts.hostOf(url))
        // the name the form made up to 0.9.19 of an address whose password holds an '@': the end of the password out of it
        for ((name, left) in listOf(
            "Tvheadend \u00b7 ssw0rd@tvh.home" to "Tvheadend \u00b7 tvh.home", "Tvheadend \u00b7 tvh.home" to "Tvheadend \u00b7 tvh.home",
            // (a name the user typed is theirs, also one that ends in the host)
            "Tvheadend \u00b7 kids@tvh.home" to "Tvheadend \u00b7 kids@tvh.home", "Tvheadend \u00b7 p@ssw0rd@tvh.home" to "Tvheadend \u00b7 p@ssw0rd@tvh.home",
            "Tvheadend \u00b7 SSW0RD@tvh.home" to "Tvheadend \u00b7 SSW0RD@tvh.home",
            "Den" to "Den", "bob@tvh.home" to "bob@tvh.home", "ssw0rd@tvh.home" to "ssw0rd@tvh.home", "Den \u00b7 upstairs" to "Den \u00b7 upstairs", "" to ""))
            assertEquals(name, left, TvAccounts.nameWithoutLogin(name, "http://bob:p@Ssw0rd@TVH.home:9981"))
        // (a password with an '@' and a ':' behind it: what stood before the ':' was the name's host)
        assertEquals("Tvheadend \u00b7 tvh.home", TvAccounts.nameWithoutLogin("Tvheadend \u00b7 ss", "http://bob:p@ss:w/rd@tvh.home"))
        // (an address with no login, or a login without an '@' in it, made no such name)
        for (server in listOf("http://tvh.home:9981", "http://bob:pw@tvh.home:9981", ""))
            assertEquals(server, "Tvheadend \u00b7 ssw0rd@tvh.home", TvAccounts.nameWithoutLogin("Tvheadend \u00b7 ssw0rd@tvh.home", server))
        // the form's port buttons: the port behind the host, a login before it and a path behind it kept
        for ((typed, left) in listOf(
            "192.0.2.5" to "http://192.0.2.5:8096", "http://192.0.2.5:8920/web" to "http://192.0.2.5:8096/web",
            "http://bob:hunter22@192.0.2.5" to "http://bob:hunter22@192.0.2.5:8096", "https://bob:p@ss@[2001:db8::1]:1/x" to "http://bob:p@ss@[2001:db8::1]:8096/x",
            " tvh.home:9981 " to "http://tvh.home:8096", "" to "http://192.168.1.20:8096"))
            assertEquals(typed, left, TvAccounts.withPort(typed, 8096))
        assertEquals("https://bob:pw@tvh.home:8920/jellyfin", TvAccounts.withPort("http://bob:pw@tvh.home/jellyfin", 8920))
    }

    @Test
    fun whatASourceSavedAgainForgets() {
        fun jf() = TvAccount(address = "http://jf:8096", username = "ann", password = "p", pin = "1", key = "k", code = "c", url = "http://lists.example/a.m3u",
            guide = "http://epg.example/a.xml", token = "t0", userId = "u", tokenUntil = 5, signOuts = 2)
        // a name typed again (nothing of the sign-in is another): nothing goes, whatever its token or its sign outs
        for (kind in listOf("account", "xtream", "m3u"))
            assertEquals(kind, TvForget.NOTHING, TvAccounts.forgets(kind, jf(), jf().apply { token = "t1"; userId = "v"; tokenUntil = 9; signOuts = 3 }))
        assertEquals(TvForget.NOTHING, TvAccounts.forgets("account", jf().apply { address = " http://jf:8096 "; url = "http://lists.example/a.m3u "; guide = " http://epg.example/a.xml" }, jf()))
        assertEquals(TvForget.NOTHING, TvAccounts.forgets("account", TvAccount(), TvAccount()))
        // another address, list, user name, password, PIN, key or code: all its server gave
        val others = listOf<(TvAccount) -> Unit>({ it.address = "http://other:8096" }, { it.url = "http://lists.example/b.m3u" }, { it.username = "bob" }, { it.username = "" },
            { it.password = "q" }, { it.password = "" }, { it.pin = "2" }, { it.key = "l" }, { it.code = "d" })
        for ((i, change) in others.withIndex()) for (kind in listOf("account", "xtream"))
            assertEquals("$kind $i", TvForget.ALL, TvAccounts.forgets(kind, jf().apply(change), jf()))
        // (also with another guide link in the same save)
        assertEquals(TvForget.ALL, TvAccounts.forgets("account", jf().apply { password = "q"; guide = "" }, jf()))
        // another guide link alone: an account's guide links; an Xtream source has no such field
        assertEquals(TvForget.GUIDES, TvAccounts.forgets("account", jf().apply { guide = "http://epg.example/b.xml" }, jf()))
        assertEquals(TvForget.GUIDES, TvAccounts.forgets("account", jf().apply { guide = "" }, jf()))
        assertEquals(TvForget.NOTHING, TvAccounts.forgets("xtream", jf().apply { guide = "http://epg.example/b.xml" }, jf()))
        // a playlist, a radio country: its list is its link's (LiveTv.putSource lets the copy of another link go)
        for ((i, change) in others.withIndex())
            assertEquals("m3u $i", TvForget.NOTHING, TvAccounts.forgets("m3u", jf().apply(change), jf()))
        // another kind (the form's switch between a list and an Xtream account): all of it, with every field as it was too
        assertEquals(TvForget.ALL, TvAccounts.forgets("m3u", jf(), jf(), "xtream"))
        assertEquals(TvForget.ALL, TvAccounts.forgets("xtream", jf(), jf(), "m3u"))
        assertEquals(TvForget.NOTHING, TvAccounts.forgets("m3u", jf(), jf(), "m3u"))
    }

    @Test
    fun theSwitchesOfGuidesThatStay() {
        val own = "account:a1"
        val added = "http://bob:pw@epg.example/own.xml"
        val typed = "http://bob:pw@lists.example/xmltv.php"
        val gavePlain = "http://192.0.2.5:9981/xmltv/channels"
        val gaveLogin = "http://192.0.2.5:9981/xmltv/channels?auth=c0de"
        val strayLogin = "http://old.example/xmltv.php?username=bob&password=pw"
        val strayPlain = "http://epg.example/guide.xml"
        val off = listOf(own, added, typed, gavePlain, gaveLogin, strayLogin, strayPlain)
        val mine = listOf(added, typed, own)
        // a sign out, another address: what its server gave is forgotten, the switches of those links with it, and
        // of any link with a login that is not its own
        assertEquals(listOf(own, added, typed, strayPlain), TvAccounts.guidesOffKept(off, mine, listOf(gavePlain, gaveLogin)))
        // the start: the links its server gave are its own while they are kept
        assertEquals(listOf(own, added, typed, gavePlain, gaveLogin, strayPlain), TvAccounts.guidesOffKept(off, mine + gavePlain + gaveLogin, emptyList()))
        // (called with neither: a link with a login that is not its own goes all the same)
        assertEquals(listOf(own, added, typed, gavePlain, strayPlain), TvAccounts.guidesOffKept(off, mine, emptyList()))
        assertEquals(emptyList<String>(), TvAccounts.guidesOffKept(emptyList(), mine, emptyList()))
    }
}
