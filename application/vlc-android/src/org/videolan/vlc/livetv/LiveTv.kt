/*
 * VLC Redesign, Live TV (IPTV): the add-on's service, as the desktop's modules/misc/iptv/service.cpp. The
 * sources (M3U playlists and Xtream Codes accounts) with their guides, kept and read on a worker thread of its
 * own: the playlists and guides cached on disk, a guide indexed once (ready in a fraction of a second at the next
 * start), the channels with their guide matched by tvg-id then by name. Off (Settings > General), nothing of it
 * is loaded and what it held is let go. The accounts of TV servers and paid guides (TvAccounts) are sources too; a
 * source's channels without a guide find one by themselves (EpgMatch, the free guides of the catalog), and the
 * catalog's entries keep what the app saw of them (works, its channels; not answering after two failures).
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.livetv

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import org.videolan.vlc.BuildConfig
import org.videolan.vlc.R
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import org.videolan.tools.Settings
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "VLC/LiveTv"

/** what a programme kept in memory takes, about (its entry, its texts shared with the others, its list's slot) */
private const val BYTES_PER_PROGRAMME = 110L

/** the longest a guide is read (a guide of gigabytes on a slow TV): what was read by then is kept */
private const val READ_SECONDS = 600L
/** the guide of an account given as JSON, read by TvAccounts.guide: "account:<source id>" */
private const val ACCOUNT_GUIDE = "account:"
/** what a source's server gave it, as its folder keeps it: its lists, its guide links, its films' categories */
private val GIVEN_FILES = listOf("channels.json", "playlist.m3u", "account.json", "live.json", "categories.json", "library.json",
    "vod.json", "vod-categories.json", "series.json", "series-categories.json")

const val KEY_IPTV_ENABLED = "iptv_enabled"
const val KEY_IPTV_REFRESH = "iptv_refresh"
const val KEY_IPTV_GUIDE_DAYS = "iptv_guide_days"
const val KEY_IPTV_GUIDE_HOURS = "iptv_guide_hours"
const val KEY_IPTV_LANGUAGES = "iptv_languages"
const val KEY_IPTV_BANNER = "iptv_banner"
const val KEY_IPTV_DESCRIPTIONS = "iptv_descriptions"
const val KEY_IPTV_PROGRESS = "iptv_progress"
const val KEY_IPTV_NEXT = "iptv_next"
const val KEY_IPTV_START_LAST = "iptv_start_last"
const val KEY_IPTV_ADULT = "iptv_adult"

/** What the interface shows: the channels in their order, the sources, the languages of the guides. */
data class TvState(
    val revision: Int = 0,
    val loaded: Boolean = false,
    val channels: List<TvChannel> = emptyList(),
    val sources: List<SourceStatus> = emptyList(),
    val languages: Set<String> = emptySet(),
) {
    val byKey: Map<String, TvChannel> by lazy { channels.associateBy { it.key } }

    /**
     * The channels up and down go through while [key] plays: the list it was chosen in ([chosen], keys), or every
     * one when it is not in it (a channel among the channels, a station among the stations; [adult]: those too).
     */
    fun zapList(key: String, chosen: List<String>, adult: Boolean): List<TvChannel> {
        val list = chosen.mapNotNull { byKey[it] }
        if (list.any { it.key == key }) return list
        val radio = byKey[key]?.channel?.radio == true
        return channels.filter { it.channel.radio == radio && (adult || !it.channel.adult) }
    }
}

object LiveTv {

    private lateinit var app: Context
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences("livetv", Context.MODE_PRIVATE) }
    private val settings: SharedPreferences get() = Settings.getInstance(app)

    @Volatile private var worker: ScheduledExecutorService? = null
    /** the flag of the worker started last; a job checks its own worker's (below) */
    @Volatile private var current = AtomicBoolean(false)

    /** a worker's thread, with its worker's stop flag */
    private class Worker(r: Runnable, val stopped: AtomicBoolean) : Thread(r, "LiveTv") {
        init { priority = NORM_PRIORITY - 1 }
    }

    /** the stop flag of the job running: its worker's (one turned off and on again doesn't revive an old job) */
    private val quit: AtomicBoolean get() = (Thread.currentThread() as? Worker)?.stopped ?: current
    private val lock = Any()

    private class SourceState {
        var channels: List<Channel> = emptyList()
        var headerGuides: List<String> = emptyList()
        var playlistUpdated = 0L
        var error = ""
        var stage = ""
        var received = 0L
        /** the channels with programmes so far, while a guide is read */
        var matched = 0
        var busy = false
        var hasVod = false
        var hasSeries = false
        /** an account's sign-in refused (an update), its last Sign in / Test */
        var refused = false
        var check: TvCheck? = null
        /** what that Sign in / Test was asked with */
        var checkAsked: TvAccount? = null
        var checking = false
        /** its account gives its guide as JSON (read by TvAccounts.guide) */
        var jsonGuide = false
        /** the automatic guide: looking, none found, when it was last looked for */
        var autoBusy = false
        var autoNone = false
        var autoTried = 0L
        /** the guide keys found for its channels (by ident: its tvg-id, else its name) and their "+1" */
        var autoKeys: Map<String, Pair<List<String>, Int>> = emptyMap()
    }

    private class GuideData(val url: String, val sourceId: String) {
        var descPath = ""
        val byKey = HashMap<String, List<Entry>>()
        val idByName = HashMap<String, String>()
        val languages = HashSet<String>()
        var updated = 0L
        var signature = ByteArray(0)
        var programmes = 0
        var error = ""
        /** the reading failed (the file didn't read, an error page, the download failed with no file) */
        var failed = false
        /** the device could not hold all of it: what was kept (said on its row) */
        var note = ""
    }

    /** the guides whose downloads came cut short in a row (GuideUpdate) */
    private val cutTries = GuideUpdate.CutTries()

    private val sources = ArrayList<SourceConfig>()
    private val states = HashMap<String, SourceState>()
    /** the sources saved with another address, list or user (true), or another guide link alone (false): forgetMoved */
    private val moved = HashMap<String, Boolean>()
    private val guides = HashMap<String, GuideData>()
    private var revision = 0

    private val _state = MutableStateFlow(TvState())
    val state: StateFlow<TvState> get() = _state

    private val _favorites = MutableStateFlow<List<String>>(emptyList())
    val favorites: StateFlow<List<String>> get() = _favorites

    /** A message for the interface ("this channel cannot be played"), its id and its text. */
    val messages = MutableStateFlow<Pair<Long, String>?>(null)

    private val dataDir get() = File(app.filesDir, "livetv")
    private val cacheDir get() = File(app.cacheDir, "livetv")
    private fun sourceDir(id: String) = File(dataDir, "sources/$id")

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        // the favourites read off the main thread (this runs in Application.onCreate, Live TV used or not)
        Thread({ loadFavorites() }, "LiveTv-init").start()
        // the app left (Home, another app): the update running stops (the last guides kept) and none starts by itself
        // (a TV went on reading a guide of 500 MB behind another app); back: what is due is updated
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                    if (appShown) return
                    appShown = true
                    if (worker != null) post { refreshDue() }
                }
                override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                    appShown = false
                    stopUpdate()
                }
            })
        }
    }

    /** the app is in front (its updates by age wait while it isn't) */
    @Volatile private var appShown = true

    val isInitialized get() = ::app.isInitialized

    /** The add-on is on (Settings > General, and the first-run setup); on by default as the desktop's. */
    val enabled get() = ::app.isInitialized && settings.getBoolean(KEY_IPTV_ENABLED, true)

    fun setEnabled(on: Boolean) {
        settings.edit { putBoolean(KEY_IPTV_ENABLED, on) }
        if (on) start() else stop()
    }

    /** Starts the service once (the TV page, the player of a channel): what is cached first, then the updates. */
    @Synchronized
    fun start() {
        if (!enabled || worker != null) return
        val q = AtomicBoolean(false)
        current = q
        val w = Executors.newSingleThreadScheduledExecutor { r -> Worker(r, q) }
        worker = w
        // (an exception there stopped the start, or every later update, silently: "Loading channels" for ever)
        w.execute { guarded { startup() } }
        // the updates of the sources, by the interval of Settings > TV
        w.scheduleWithFixedDelay({ guarded { refreshDue() } }, 30, 30, TimeUnit.MINUTES)
    }

    /** The add-on switched off: its thread stops, what it held is let go (the cache stays on disk). */
    @Synchronized
    fun stop() {
        val w = worker ?: return
        worker = null
        current.set(true)
        updateFlag.set(true)
        configLoaded = false
        w.shutdownNow()
        synchronized(lock) {
            sources.clear(); states.clear(); guides.clear(); moved.clear()
            // (the channels and their guide let go too: they were kept until the next start)
            lastChannels = emptyList(); isLoaded = false
            _state.value = TvState(revision = ++revision)
        }
        synchronized(matchTables) { matchTables.clear() }
        descriptions.evictAll()
    }

    /** a job of the worker: its failure (an OutOfMemoryError of a huge list too) logged, never the worker's end */
    private fun guarded(job: () -> Unit) {
        try { job() } catch (e: CancelledException) { } catch (e: Throwable) { Log.w(TAG, "a job failed", e) }
    }

    private fun post(job: () -> Unit) {
        val w = worker ?: return
        try {
            w.execute { guarded(job) }
        } catch (e: Exception) { }
    }

    /* The configuration */

    private fun loadConfig() {
        val file = File(dataDir, "sources.json")
        val list = ArrayList<SourceConfig>()
        val twice = ArrayList<String>()
        var clear = false
        if (file.exists()) try {
            val root = JSONObject(file.readText())
            val a = root.optJSONArray("sources") ?: JSONArray()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val s = SourceConfig()
                s.id = o.optString("id")
                s.name = o.optString("name")
                s.kind = o.optString("kind", "m3u")
                s.url = s.read("url", o.optString("url"), TvNet::decrypt)
                o.optJSONArray("epg")?.let { e -> for (j in 0 until e.length()) { clear = clear || !TvNet.sealed(e.optString(j)); s.read("epg", e.optString(j), TvNet::unseal).let { if (it.isNotEmpty() && it !in s.epg) s.epg.add(it) } } }
                s.server = s.read("server", o.optString("server"), TvNet::unseal)
                val serverRead = s.server
                // (signed out of while it could not be read: the login goes now that it can; kept for the next start else)
                val gone = o.optJSONArray("loginGone")?.let { g -> (0 until g.length()).map { g.optString(it) } } ?: emptyList()
                if ("server" in gone) {
                    if (s.unread.containsKey("server")) s.loginGone.add("server")
                    else { s.server = TvAccounts.signedOut(s.server); clear = true }
                }
                clear = clear || (holdsLogin(s.server) && !TvNet.sealed(o.optString("server")))
                s.username = o.optString("username")
                s.password = s.read("password", o.optString("password"), TvNet::decrypt)
                s.catalogId = o.optString("catalogId")
                s.enabled = o.optBoolean("enabled", true)
                s.useHeaderGuides = o.optBoolean("useHeaderGuides", true)
                s.accountType = o.optString("accountType")
                s.pin = s.read("pin", o.optString("pin"), TvNet::decrypt)
                s.key = s.read("key", o.optString("key"), TvNet::decrypt)
                s.code = s.read("code", o.optString("code"), TvNet::decrypt)
                s.guideUrl = s.read("guideUrl", o.optString("guideUrl"), TvNet::decrypt)
                s.token = s.read("token", o.optString("token"), TvNet::decrypt)
                s.userId = o.optString("userId")
                s.tokenUntil = o.optLong("tokenUntil")
                o.optJSONArray("guidesOff")?.let { e -> for (j in 0 until e.length()) { clear = clear || !TvNet.sealed(e.optString(j)); s.read("guidesOff", e.optString(j), TvNet::unseal).let { if (it.isNotEmpty() && it !in s.guidesOff) s.guidesOff.add(it) } } }
                // (signed out of on an earlier version: a guide of its server that was switched off kept its link, the
                // login in it. A switch stays only for a link the account still has, or one that holds no login)
                if (s.kind == "account" && s.id.isNotEmpty() && s.guidesOff.isNotEmpty()) {
                    val gave = try {
                        JSONObject(File(sourceDir(s.id), "account.json").readText()).optJSONArray("guides")?.let { a -> (0 until a.length()).map { TvNet.unseal(a.optString(it)) } }
                    } catch (e: Exception) { null } ?: emptyList()
                    val kept = TvAccounts.guidesOffKept(s.guidesOff, s.epg + gave + s.guideUrl + (ACCOUNT_GUIDE + s.id), emptyList())
                    if (kept.size != s.guidesOff.size) { s.guidesOff.clear(); s.guidesOff.addAll(kept); clear = true }
                }
                if (s.kind == "account") {
                    // (signed out of while its list's or its guide's link could not be read: as its address above)
                    if ("url" in gone) { if (s.unread.containsKey("url")) s.loginGone.add("url") else { s.url = TvAccounts.signedOut(s.url); clear = true } }
                    if ("guideUrl" in gone) { if (s.unread.containsKey("guideUrl")) s.loginGone.add("guideUrl") else { s.guideUrl = TvAccounts.signedOut(s.guideUrl); clear = true } }
                    // (by the address as it was stored: the login that name was made of is cut by now)
                    TvAccounts.nameWithoutLogin(s.name, serverRead).let { if (it != s.name) { s.name = it; clear = true } }
                }
                o.optJSONObject("autoGuide")?.let { a ->
                    val g = a.optJSONArray("guides")?.let { e -> (0 until e.length()).map { e.optString(it) } } ?: emptyList()
                    s.autoGuide = AutoGuide(a.optInt("found"), a.optInt("total"), g, a.optLong("at"))
                }
                s.autoGuideOff = o.optBoolean("autoGuideOff")
                // (the same catalog source added again and again while an update ran: once)
                if (s.id.isNotEmpty() && list.none { sameSource(it, s) }) list.add(s) else if (s.id.isNotEmpty()) twice.add(s.id)
            }
        } catch (e: Exception) {
            // (its text would have the whole file in it)
            Log.w(TAG, "the sources could not be read: ${e.javaClass.simpleName}")
        }
        synchronized(lock) {
            sources.clear()
            sources.addAll(list)
        }
        configLoaded = true
        if (twice.isNotEmpty()) {
            Log.i(TAG, "${twice.size} sources added twice were let go")
            saveConfig()
            for (id in twice) sourceDir(id).deleteRecursively()
        } else if (clear) saveConfig() // (links an older version kept as they are; no room for it: the next start)
    }

    /** the sources are read (a source added or changed goes in the list at once, before the worker gets to it) */
    @Volatile private var configLoaded = false

    /** an address with a login in it: http://user:password@host, http://host/get.php?username=...&password=... */
    private fun holdsLogin(address: String) = '@' in address || '?' in address || '#' in address

    /** (a full storage must not close the app, whichever thread saves: the file of before stays) */
    private fun saveConfig() = guarded { synchronized(configFile) { writeConfig() } }

    /** (one writer at a time: the interface's thread and the worker both save) */
    private val configFile = Any()

    private fun writeConfig() {
        val a = JSONArray()
        synchronized(lock) {
            // (the add-on switched off meanwhile: its list is empty by now, and a job that still ran wrote that over
            // every source the user has)
            if (!configLoaded) return
            for (s in sources) a.put(JSONObject().apply {
                put("id", s.id); put("name", s.name); put("kind", s.kind)
                // the secrets encrypted by the keystore: a playlist's or a guide's link often holds a token, a server's
                // address can hold a login (one without stays readable, should the keystore's key be lost)
                put("url", s.write("url", s.url, TvNet::encrypt))
                put("epg", JSONArray(s.epg.map { TvNet.seal(it) } + (s.unread["epg"] ?: emptyList())))
                put("server", s.write("server", s.server) { if (holdsLogin(it)) TvNet.seal(it) else it }); put("username", s.username); put("password", s.write("password", s.password, TvNet::encrypt))
                put("catalogId", s.catalogId); put("enabled", s.enabled); put("useHeaderGuides", s.useHeaderGuides)
                // an account's secrets as the password: encrypted, never in the settings' copy
                put("accountType", s.accountType); put("pin", s.write("pin", s.pin, TvNet::encrypt)); put("key", s.write("key", s.key, TvNet::encrypt))
                put("code", s.write("code", s.code, TvNet::encrypt)); put("guideUrl", s.write("guideUrl", s.guideUrl, TvNet::encrypt)); put("token", s.write("token", s.token, TvNet::encrypt))
                put("userId", s.userId); put("tokenUntil", s.tokenUntil); put("guidesOff", JSONArray(s.guidesOff.map { TvNet.seal(it) } + (s.unread["guidesOff"] ?: emptyList())))
                s.autoGuide?.let { a -> put("autoGuide", JSONObject().put("found", a.found).put("total", a.total).put("guides", JSONArray(a.guides)).put("at", a.at)) }
                put("autoGuideOff", s.autoGuideOff)
                // (signed out of while a link could not be read: for as long as that one is in the file. A link typed
                // anew since was written above, and is not the one the sign out meant: its login was cut at the next
                // start, a sign-in just typed)
                s.loginGone.retainAll(s.unread.keys)
                if (s.loginGone.isNotEmpty()) put("loginGone", JSONArray(s.loginGone.sorted()))
            })
        }
        dataDir.mkdirs()
        val file = File(dataDir, "sources.json")
        val tmp = File(dataDir, "sources.json.tmp")
        tmp.writeText(JSONObject().put("version", 1).put("sources", a).toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    /** A copy of a source's configuration (the dialog of the sources edits it). */
    fun source(id: String): SourceConfig? = synchronized(lock) { sources.firstOrNull { it.id == id }?.let { copyOf(it) } }

    private fun copyOf(s: SourceConfig) = SourceConfig().also { c ->
        c.id = s.id; c.name = s.name; c.kind = s.kind; c.url = s.url; c.epg.addAll(s.epg); c.server = s.server
        c.username = s.username; c.password = s.password; c.catalogId = s.catalogId; c.enabled = s.enabled
        c.useHeaderGuides = s.useHeaderGuides; c.accountType = s.accountType; c.pin = s.pin; c.key = s.key; c.code = s.code
        c.guideUrl = s.guideUrl; c.token = s.token; c.userId = s.userId; c.tokenUntil = s.tokenUntil; c.guidesOff.addAll(s.guidesOff)
        c.autoGuide = s.autoGuide; c.autoGuideOff = s.autoGuideOff; c.unread.putAll(s.unread); c.loginGone.addAll(s.loginGone); c.signOuts = s.signOuts
    }

    /**
     * Adds a source (id empty) or saves one edited; its channels and guides are read at once. It is in the list at
     * once, while an update may still run (a catalog's Add pressed again and again during a long guide's reading added
     * the same source five times); the same source is never added twice.
     */
    fun saveSource(config: SourceConfig) {
        start()
        if (configLoaded) {
            if (!putSource(config)) return
            publish()
            // (kept on disk now, not once the update under way is done)
            Thread({ saveConfig() }, "LiveTv-save").start()
            post { forgetMoved(config.id); refreshNow(listOf(config.id), true) }
        } else post {
            if (!putSource(config)) return@post
            forgetMoved(config.id)
            saveConfig()
            publish()
            refreshNow(listOf(config.id), true)
        }
    }

    /** the same source: the same catalog entry, or the same address and account (not known of one not read) */
    private fun sameSource(a: SourceConfig, b: SourceConfig) = (a.catalogId.isNotEmpty() && a.catalogId == b.catalogId) ||
        (a.unread.isEmpty() && b.unread.isEmpty() && a.kind == b.kind && a.url == b.url && a.server == b.server && a.username == b.username && a.accountType == b.accountType)

    /** the source in the list (false: it is there already) */
    private fun putSource(config: SourceConfig): Boolean {
            synchronized(lock) {
                if (config.id.isEmpty()) {
                    if (sources.any { sameSource(it, config) }) return false
                    // (a country of Radio keeps one id: added again, its favorite stations are there; several are added at once)
                    config.id = if (RadioBrowser.isId(config.catalogId)) config.catalogId else "s" + System.currentTimeMillis().toString(36)
                    sources.add(config)
                } else {
                    val i = sources.indexOfFirst { it.id == config.id }
                    if (i >= 0) {
                        val old = sources[i]
                        if (config.kind != old.kind) {
                            // another kind (the form's switch between a list and an Xtream account): what the kind
                            // before was signed in with is not this one's. The server, user name and password of the
                            // Xtream account stayed in the file for as long as the source was there, and so did the
                            // list's link, often with a token, under the account. No field left empty takes a kept one
                            if (config.kind == "m3u") { config.server = ""; config.username = ""; config.password = ""; config.unread.remove("server"); config.unread.remove("password") }
                            if (config.kind == "xtream") { config.url = ""; config.unread.remove("url") }
                            config.token = ""; config.userId = ""; config.tokenUntil = 0; config.unread.remove("token")
                        } else {
                            // the password (PIN, key, code) stays when the field was left empty
                            if (config.password.isEmpty()) config.password = old.password
                            if (config.pin.isEmpty()) config.pin = old.pin
                            if (config.key.isEmpty()) config.key = old.key
                            if (config.code.isEmpty()) config.code = old.code
                        }
                        // a sign-in of another account, or another server: its token let go
                        // (but not the one its own sign-in just gave it)
                        if (!config.account().sameLogin(old.account())) {
                            if (config.token == old.token) { config.token = ""; config.userId = ""; config.tokenUntil = 0; config.unread.remove("token") }
                        } else { config.token = old.token; config.userId = old.userId; config.tokenUntil = old.tokenUntil }
                        if (config.guidesOff.isEmpty()) config.guidesOff.addAll(old.guidesOff)
                        // another address, list, user or secret: what the server before gave is not this one's
                        // (TvAccounts.forgets). Its guide links carry the login typed for it and were asked with it,
                        // and its channels (a token in their links) were shown, for as long as the new one gave no
                        // answer. Another guide link alone: the guide links go, the channels stay. A name typed again:
                        // nothing goes (the switch of a guide its server gave went at every save). Here what is in
                        // memory and on the disk: the app closed before the job the save posts, and the next start
                        // showed the lists of the server before under the new address. What an update on its way
                        // writes back meanwhile, in that job (forgetMoved)
                        val forgets = TvAccounts.forgets(config.kind, config.account(), old.account(), old.kind)
                        if (forgets != TvForget.NOTHING) {
                            val all = forgets == TvForget.ALL
                            forgetGuidesOff(config, states[config.id]?.headerGuides ?: emptyList())
                            states[config.id]?.let { st ->
                                st.headerGuides = st.headerGuides.filter { it.startsWith(ACCOUNT_GUIDE) }
                                // (the films of the account before; the answer of a Sign in asked with another login)
                                if (all) { st.hasVod = false; st.hasSeries = false }
                                if (all && st.checkAsked?.sameLogin(config.account()) != true) st.check = null
                            }
                            if (all) drop(config.id)
                            moved[config.id] = all || moved[config.id] == true
                            forgetFiles(config.id, all)
                        }
                        // (a link typed anew is not the one a sign out could not read)
                        if (config.server.isNotEmpty()) config.loginGone.remove("server")
                        if (config.url.isNotEmpty()) config.loginGone.remove("url")
                        if (config.guideUrl.isNotEmpty()) config.loginGone.remove("guideUrl")
                        if (config.autoGuide == null) config.autoGuide = old.autoGuide
                        config.autoGuideOff = config.autoGuideOff || old.autoGuideOff
                        // another list: the old one's copy goes (never read under the new address)
                        if (config.kind != old.kind || config.url.trim() != old.url.trim())
                            File(sourceDir(config.id), "playlist.m3u").delete()
                        sources[i] = config
                    } else sources.add(config)
                }
            }
            return true
    }

    /**
     * What the server before gave a source saved with another address, list or user (putSource): off the disk, and
     * out of memory once more. On the worker, behind an update on its way: that one may have written both back
     * between its last look at the source and its end.
     */
    private fun forgetMoved(id: String) {
        val all = synchronized(lock) {
            val all = moved.remove(id) ?: return
            states[id]?.let { st -> st.headerGuides = st.headerGuides.filter { it.startsWith(ACCOUNT_GUIDE) } }
            if (all) drop(id)
            all
        }
        forgetFiles(id, all)
        if (all) publish()
    }

    /** what a source's server gave it, off the disk: all of it, or (another guide link alone) its guide links */
    private fun forgetFiles(id: String, all: Boolean) {
        val dir = sourceDir(id)
        if (all) for (name in GIVEN_FILES) File(dir, name).delete()
        else {
            // (the links the server gave, the copy an update that fails reads back)
            val kept = File(dir, "account.json")
            try { if (kept.exists()) kept.writeText(JSONObject(kept.readText()).put("guides", JSONArray()).toString()) } catch (e: Exception) { kept.delete() }
        }
    }

    /** A guide added to a source (the catalog's Guides, Add a Link > Guide): on its row at once. */
    fun addGuide(sourceId: String, url: String) {
        start()
        val add = { synchronized(lock) { sources.firstOrNull { it.id == sourceId }?.let { if (!it.epg.contains(url)) it.epg.add(url) } } }
        if (configLoaded) { add(); publish(); Thread({ saveConfig() }, "LiveTv-save").start() }
        post {
            if (!configLoaded) add()
            saveConfig()
            // (the playlist and every guide of the source were downloaded and read again: a 300 MB guide again for a
            // small one added)
            loadGuides(true, listOf(sourceId), byAge = false)
            rebuild()
        }
    }

    /**
     * Removes a source: gone from the list and the channels at once, and what was being downloaded or read for it is
     * stopped (Remove pressed during a long guide's reading did nothing to see until the reading ended: it waited in
     * the worker's queue behind it). Its files are deleted after, and what the stop cut off for the others is updated.
     */
    fun removeSource(id: String) {
        // (this one: a country added again meanwhile has the same id)
        val gone = if (configLoaded) synchronized(lock) { sources.filter { it.id == id } } else null
        if (configLoaded) {
            val busy: Boolean
            synchronized(lock) {
                busy = states[id]?.busy == true
                sources.removeAll { it.id == id }
                states.remove(id)
                lastChannels = lastChannels.filter { it.sourceId != id }
                ++revision
            }
            if (busy) stopUpdate()
            publish()
            Thread({ saveConfig() }, "LiveTv-save").start()
        }
        post {
            synchronized(lock) {
                sources.removeAll { s -> s.id == id && (gone == null || gone.any { it === s }) }
                states.remove(id)
            }
            saveConfig()
            sourceDir(id).deleteRecursively()
            loadGuides(false, emptyList())
            rebuild()
            refreshDue()
        }
    }

    fun setSourceEnabled(id: String, on: Boolean) {
        post {
            synchronized(lock) { sources.firstOrNull { it.id == id }?.enabled = on }
            saveConfig()
            if (on) refreshNow(listOf(id), false) else { loadGuides(false, emptyList()); rebuild() }
        }
    }

    /** One place up (or down): the guides of the first sources come first. */
    fun moveSource(id: String, delta: Int) {
        post {
            synchronized(lock) {
                val i = sources.indexOfFirst { it.id == id }
                val j = i + delta
                if (i < 0 || j < 0 || j >= sources.size) return@post
                val s = sources.removeAt(i)
                sources.add(j, s)
            }
            saveConfig()
            rebuild()
        }
    }

    /** Update: the playlists and guides of these sources (all: empty) downloaded again now. */
    fun refresh(ids: List<String> = emptyList()) {
        start()
        post { refreshNow(ids.ifEmpty { synchronized(lock) { sources.map { it.id } } }, true) }
    }

    /* The worker */

    private fun startup() {
        val took = SystemClock.elapsedRealtime()
        loadConfig()
        // (the pages know their sources from here: "Loading", not the page without any)
        publish()
        val list = synchronized(lock) { sources.filter { it.enabled }.toList() }
        for (s in list) {
            val st = SourceState()
            // (one never downloaded is refreshDue's, after the others show: a server that is off held them all for 20 s)
            // (signed out of, edited or removed while its kept list was read: that one is left out, and the others
            // are still read; the start ended there, with no channels for them and no guide until the next update)
            try {
                if (playlistFile(s).exists()) loadPlaylist(s, false, st)
            } catch (e: CancelledException) {
                if (quit.get()) throw e
            }
            if (s.autoGuide != null) st.autoKeys = readAutoKeys(s.id)
            synchronized(lock) { if (sources.any { it.id == s.id }) states[s.id] = st }
        }
        // the channels show at once from the stored lists; their guide fills in as it is read (a guide read again from
        // its file took 10 s to minutes, the TV page empty all that time)
        if (synchronized(lock) { states.values.any { it.channels.isNotEmpty() } }) rebuild(loaded = true)
        loadGuides(false, emptyList())
        rebuild(loaded = true)
        Log.d(TAG, "Live TV ready from the cache in ${SystemClock.elapsedRealtime() - took} ms")
        refreshDue()
    }

    private fun refreshHours(): Int = when (settings.getString(KEY_IPTV_REFRESH, "3")) {
        "0" -> 0
        "1" -> 6
        "2" -> 12
        "4" -> 168
        else -> 24
    }

    private fun ageOf(f: File) = if (f.exists()) (System.currentTimeMillis() - f.lastModified()) / 1000 else -1L

    /** The sources whose playlist is older than the interval (or missing) downloaded again. */
    private fun refreshDue() {
        if (!appShown) return
        val hours = refreshHours()
        val due = synchronized(lock) {
            sources.filter { s ->
                if (!s.enabled) return@filter false
                val age = ageOf(playlistFile(s))
                age < 0 || (hours > 0 && age > hours * 3600L - 600)
            }.map { it.id }
        }
        // the guides too (each one by its own age)
        if (due.isNotEmpty() || hours > 0) refreshNow(due, false, guidesByAge = true)
    }

    private fun playlistFile(s: SourceConfig) = File(sourceDir(s.id), when {
        s.kind == "xtream" -> "live.json"
        s.kind == "account" && accountIsJson(s) -> "channels.json"
        else -> "playlist.m3u"
    })

    /** an account whose channels come as JSON (not as an M3U) */
    private fun accountIsJson(s: SourceConfig) = s.accountType in setOf("jellyfin", "emby", "nextpvr", "hdhomerun", "schedulesdirect")

    private fun refreshNow(ids: List<String>, force: Boolean, guidesByAge: Boolean = false) {
        // (Stop: the playlist being downloaded and the guides left as they were, the rest of the update let go)
        val update = newUpdate()
        for (id in ids) {
            if (quit.get()) return
            if (update.get()) break
            val cfg = synchronized(lock) { sources.firstOrNull { it.id == id && it.enabled } } ?: continue
            val st = synchronized(lock) { states.getOrPut(id) { SourceState().also { if (cfg.autoGuide != null) it.autoKeys = readAutoKeys(id) } } }
            st.busy = true; st.stage = "playlist"; st.received = 0
            publish()
            val ok = try {
                loadPlaylist(cfg, true, st, update)
            } catch (e: CancelledException) {
                if (quit.get()) throw e
                false
            } finally { st.busy = false; st.stage = "" }
            // what the app saw of a catalog entry: works (its channels), else one more failure
            if (cfg.catalogId.isNotEmpty() && !update.get()) setCatalogHealth(cfg.catalogId, ok && st.channels.isNotEmpty(), st.channels.size)
            // its channels now (with the guide read so far), not once every guide is read
            if (synchronized(lock) { sources.any { it.id == id } }) rebuild() else publish()
        }
        loadGuides(true, if (force) ids else emptyList(), forced = force, byAge = guidesByAge || !force, update = update)
        rebuild()
        // a source without a guide finds one by itself (unless the user took it away), once a day the others
        if (!update.get()) for (id in ids) autoGuideIfDue(id)
    }

    @Volatile private var lastProgress = 0L

    private fun progress(id: String, stage: String, received: Long, matched: Int = 0) {
        val st = synchronized(lock) { states[id] } ?: return
        st.busy = true; st.stage = stage; st.received = received; st.matched = matched
        // (a 100 MB guide reported every 256 KB: 400 states, each a rebuild of the pages that show them)
        val now = SystemClock.elapsedRealtime()
        if (now - lastProgress < 500) return
        lastProgress = now
        publish()
    }

    private fun loadPlaylist(cfg: SourceConfig, download: Boolean, st: SourceState, update: AtomicBoolean = quit): Boolean {
        val dir = sourceDir(cfg.id).apply { mkdirs() }
        try {
            if (cfg.kind == "xtream") return loadXtream(cfg, download, st, dir)
            if (cfg.kind == "account") return loadAccount(cfg, download, st, dir)
            val file = File(dir, "playlist.m3u")
            if (download || !file.exists()) {
                try {
                    TvNet.download(app, cfg.url, file, update, gzip = true) { r, _ -> progress(cfg.id, "playlist", r) }
                    st.error = ""
                } catch (e: CancelledException) {
                    throw e
                } catch (e: Exception) {
                    st.error = TvErrors.reason(e)
                    Log.i(TAG, "the playlist of ${TvNet.hostOf(cfg.url)} could not be downloaded: ${st.error}")
                    if (!file.exists()) return false
                }
            }
            val head = Xmltv.open(file).use { val b = ByteArray(64 * 1024); val n = it.read(b); if (n > 0) String(b, 0, n, Charsets.UTF_8) else "" }
            val playlist: Playlist
            val webList = cfg.url.trim().let { it.startsWith("http://", true) || it.startsWith("https://", true) }
            if (RadioBrowser.isRadio(cfg.url)) {
                playlist = Xmltv.open(file).bufferedReader(Charsets.UTF_8).use { RadioBrowser.parse(it, cfg.url) }
            } else if (!M3u.isChannelList(head) && (head.contains("#EXT-X-") || !head.contains("#EXTM3U"))) {
                // an HLS address (or a stream) is one channel, not a list
                playlist = Playlist().apply { channels.add(Channel().also { it.name = cfg.name.ifEmpty { TvNet.hostOf(cfg.url) }; it.url = cfg.url }) }
            } else {
                playlist = Xmltv.open(file).bufferedReader(Charsets.UTF_8).use { M3u.parse(it, if (webList) cfg.url.trim() else "") }
            }
            if (playlist.error.isNotEmpty() && playlist.channels.isEmpty()) st.error = playlist.error
            // (a list from the web names no file of the device: not as its guide, not as a logo)
            if (webList) for (c in playlist.channels) if (c.logo.isNotEmpty() && !c.logo.startsWith("data:", true) && !M3u.guideAllowed(c.logo, false)) c.logo = ""
            st.channels = playlist.channels
            st.headerGuides = playlist.guideUrls.filter { M3u.guideAllowed(it, !webList) }
            st.playlistUpdated = file.lastModified() / 1000
            return playlist.channels.isNotEmpty()
        } catch (e: CancelledException) {
            throw e
        } catch (e: Exception) {
            st.error = TvErrors.reason(e)
            return false
        }
    }

    private fun loadXtream(cfg: SourceConfig, download: Boolean, st: SourceState, dir: File): Boolean {
        val account = Xtream.Account(cfg.server, cfg.username, cfg.password)
        // (saved with another server or login, removed or switched off while its server answered: nothing of that
        // answer is kept or shown, as for an account. The channels of the server before came back under the new
        // address, and its guide was then asked with the login before)
        fun stillAsked() { if (synchronized(lock) { sources.none { it.id == cfg.id && it.enabled && it.server == cfg.server && it.username == cfg.username && it.password == cfg.password } }) throw CancelledException() }
        val infoFile = File(dir, "account.json")
        val catsFile = File(dir, "categories.json")
        val liveFile = File(dir, "live.json")
        if (download || !liveFile.exists()) {
            try {
                val info = TvNet.fetch(app, Xtream.apiUrl(account), quit, 1 shl 20)
                stillAsked()
                val parsed = Xtream.parseAccountInfo(info)
                if (!parsed.authenticated) {
                    st.error = parsed.error
                    if (!liveFile.exists()) return false
                } else {
                    infoFile.writeText(Xtream.withoutLogin(info))
                    catsFile.writeText(TvNet.fetch(app, Xtream.apiUrl(account, "get_live_categories"), quit))
                    progress(cfg.id, "playlist", 0)
                    TvNet.download(app, Xtream.apiUrl(account, "get_live_streams"), liveFile, quit) { r, _ -> progress(cfg.id, "playlist", r) }
                    // what else the account has (films, series): their categories, small
                    val vod = try { Xtream.parseCategories(TvNet.fetch(app, Xtream.apiUrl(account, "get_vod_categories"), quit, 4 shl 20)).isNotEmpty() } catch (e: Exception) { false }
                    val series = try { Xtream.parseCategories(TvNet.fetch(app, Xtream.apiUrl(account, "get_series_categories"), quit, 4 shl 20)).isNotEmpty() } catch (e: Exception) { false }
                    File(dir, "library.json").writeText(JSONObject().put("vod", vod).put("series", series).toString())
                    st.error = ""
                }
            } catch (e: CancelledException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "Xtream account ${cfg.id} could not be read", e)
                st.error = TvErrors.reason(e, "the account could not be read")
                if (!liveFile.exists()) return false
            }
        }
        stillAsked()
        if (!liveFile.exists()) return false
        val info = Xtream.parseAccountInfo(if (infoFile.exists()) infoFile.readText() else "{}")
        val cats = Xtream.parseCategories(if (catsFile.exists()) catsFile.readText() else "[]")
        st.channels = Xtream.parseLiveStreams(liveFile.readText(), account, cats, info)
        st.headerGuides = listOf(Xtream.guideUrl(account))
        st.playlistUpdated = liveFile.lastModified() / 1000
        try {
            val lib = JSONObject(File(dir, "library.json").readText())
            st.hasVod = lib.optBoolean("vod"); st.hasSeries = lib.optBoolean("series")
        } catch (e: Exception) { }
        return st.channels.isNotEmpty()
    }

    /**
     * An account's channels: from its server (an M3U kept as the playlist, or its channels as JSON), else from the
     * cache. A refused sign-in is said on its row; a token it gave is kept (encrypted).
     */
    private fun loadAccount(cfg: SourceConfig, download: Boolean, st: SourceState, dir: File): Boolean {
        val json = accountIsJson(cfg)
        val file = File(dir, if (json) "channels.json" else "playlist.m3u")
        val asked = cfg.account()
        val askedUrl = cfg.url
        val askedGuide = cfg.guideUrl
        val auth = TvAccounts.authOf(cfg.accountType, asked)
        // (signed out of, edited or removed while its server answered, or just before: nothing of that answer is
        // kept, and the lists it had are not shown again; a refused sign-in fell back to them, the old token inside)
        // (its link too: the list of the link typed before was written back under the new one)
        fun stillAsked() { if (synchronized(lock) { sources.none { it.id == cfg.id && it.enabled && it.url == askedUrl && it.guideUrl == askedGuide && it.account().sameLogin(asked) } }) throw CancelledException() }
        if (download || !file.exists()) {
            try {
                val loaded = TvAccounts.load(cfg.accountType, cfg.account())
                stillAsked()
                if (json) file.writeText(channelsJson(loaded.channels).toString()) else file.writeText(loaded.playlist)
                File(dir, "account.json").writeText(JSONObject().put("guides", JSONArray(loaded.guides.map { TvNet.seal(it) })).put("jsonGuide", loaded.jsonGuide).toString())
                st.error = ""
                st.refused = false
                // its token (Jellyfin, Emby, NextPVR's session, HDHomeRun's DeviceAuth, Schedules Direct's)
                if (loaded.token.isNotEmpty() && (loaded.token != cfg.token || loaded.userId != cfg.userId)) {
                    synchronized(lock) {
                        // (edited meanwhile: the token is the old account's)
                        sources.firstOrNull { it.id == cfg.id && it.enabled && it.account().sameLogin(asked) }?.let {
                            it.token = loaded.token; it.userId = loaded.userId.ifEmpty { it.userId }
                            if (loaded.tokenUntil > 0) it.tokenUntil = loaded.tokenUntil
                        }
                    }
                    saveConfig()
                }
            } catch (e: CancelledException) {
                throw e
            } catch (e: TvAccountException) {
                st.refused = e.refused
                st.error = if (e.refused) app.getString(org.videolan.vlc.R.string.rd_os_login_refused_check) else TvErrors.reason(e)
                if (!file.exists()) return cfg.accountType == "schedulesdirect" && !e.refused
            } catch (e: Exception) {
                st.error = TvErrors.reason(e)
                if (!file.exists()) return false
            }
        }
        stillAsked()
        val info = try { JSONObject(File(dir, "account.json").readText()) } catch (e: Exception) { JSONObject() }
        st.jsonGuide = info.optBoolean("jsonGuide", json)
        val own = info.optJSONArray("guides")?.let { a -> (0 until a.length()).map { TvNet.unseal(a.optString(it)) }.filter { it.isNotEmpty() } } ?: emptyList()
        st.headerGuides = own + if (st.jsonGuide) listOf(ACCOUNT_GUIDE + cfg.id) else emptyList()
        st.channels = if (!file.exists()) emptyList() else if (json) channelsOf(JSONObject(file.readText())) else {
            val playlist = Xmltv.open(file).bufferedReader(Charsets.UTF_8).use { M3u.parse(it, cfg.url.ifEmpty { cfg.server }) }
            // the player answers the server's sign-in from the address (the cached list keeps none)
            if (auth != null) {
                val host = TvAccounts.hostOf(if (cfg.accountType == "m3ulogin") cfg.url else cfg.server)
                for (c in playlist.channels) if (TvAccounts.hostOf(c.url) == host) c.url = TvAccounts.withCredentials(c.url, auth.user, auth.password)
            }
            playlist.channels
        }
        st.playlistUpdated = if (file.exists()) file.lastModified() / 1000 else 0
        return st.channels.isNotEmpty() || cfg.accountType == "schedulesdirect"
    }

    private fun channelsJson(list: List<Channel>) = JSONObject().put("channels", JSONArray().apply {
        for (c in list) put(JSONObject().put("name", c.name).put("url", c.url).put("id", c.tvgId).put("logo", c.logo).put("group", c.group).put("number", c.number))
    })

    private fun channelsOf(o: JSONObject): List<Channel> {
        val a = o.optJSONArray("channels") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { j ->
            Channel().also { it.name = j.optString("name"); it.url = j.optString("url"); it.tvgId = j.optString("id"); it.logo = j.optString("logo"); it.group = j.optString("group"); it.number = j.optInt("number") }
        }
    }

    /** The guides of a source: its playlist's, those the user added, those found for its channels; less those turned off. */
    private fun guideUrlsOf(s: SourceConfig, st: SourceState?): List<String> {
        val out = ArrayList<String>(s.epg)
        if (s.useHeaderGuides || s.kind == "xtream" || s.kind == "account") st?.headerGuides?.let { out.addAll(it) }
        s.autoGuide?.let { out.addAll(it.guides) }
        return out.distinct().filter { it.isNotEmpty() && it !in s.guidesOff }
    }

    private fun guideKeysOf(c: Channel): List<String> {
        val keys = LinkedHashSet<String>()
        if (c.tvgId.isNotEmpty()) keys.add(Xmltv.guideKey(c.tvgId))
        if (c.tvgName.isNotEmpty()) keys.add(Xmltv.guideKey(c.tvgName))
        keys.add(Xmltv.guideKey(c.name))
        keys.remove("")
        return keys.toList()
    }

    private fun guideDays() = settings.getInt(KEY_IPTV_GUIDE_DAYS, 7).coerceIn(1, 14)

    fun guideLanguages(): Set<String> = (settings.getString(KEY_IPTV_LANGUAGES, "") ?: "").split(',', ' ', ';')
        .map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

    /** the programmes a guide may keep in memory: about a quarter of what the app is meant to use (Android's memory
     *  class: 192 MB on a TV of 2 GB, where 4,000 channels of a week are 600,000 programmes); a low-memory device less */
    private fun guideBudget(): Int {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val mb = minOf(am?.memoryClass ?: 128, (Runtime.getRuntime().maxMemory() shr 20).toInt())
        val share = if (am?.isLowRamDevice == true) 6 else 4
        return (mb.toLong() * 1048576L / share / BYTES_PER_PROGRAMME).toInt().coerceIn(60_000, 3_000_000)
    }

    /** the days back the guides keep: one, or the channels' catch-up days (at most the days of Settings > TV) */
    private fun backDays(days: Int): Int {
        var most = 0
        for ((id, st) in states) if (sources.any { it.id == id && it.enabled }) for (c in st.channels)
            if (c.catchup != CatchupMode.NONE && c.catchupDays > most) most = c.catchupDays
        return most.coerceIn(1, days)
    }

    /** the stop flag of the update running (Stop, the TV page left, the add-on stopped) */
    @Volatile private var updateFlag = AtomicBoolean(false)

    /** a new update's stop flag */
    private fun newUpdate(): AtomicBoolean = AtomicBoolean(false).also { updateFlag = it }

    /**
     * Stops the update running (the TV page's Stop, the page left, the app closed): the guide being downloaded or read
     * is dropped, the last one kept; the rest of the update is let go.
     */
    fun stopUpdate() {
        updateFlag.set(true)
    }

    /**
     * The guides of every source read (downloaded first when asked and due), each from its index when it is the
     * one of this file and these channels. Only what the channels show is kept: their programmes, from a day back
     * (their catch-up days) to the days ahead of Settings > TV; a guide too large for the device keeps fewer days
     * ahead (said on its row), and one read for too long stops there (what was read kept). Stop (stopUpdate) leaves
     * every guide as it was.
     */
    private fun loadGuides(download: Boolean, onlySources: List<String>, forced: Boolean = false, byAge: Boolean = true,
                           update: AtomicBoolean = newUpdate()) {
        class Wanted(val url: String, val sourceId: String)
        val wanted = ArrayList<Wanted>()
        val filter = GuideFilter()
        val days = guideDays()
        val back: Int
        synchronized(lock) {
            for (s in sources) {
                if (!s.enabled) continue
                val st = states[s.id] ?: continue
                for (u in guideUrlsOf(s, st)) if (wanted.none { it.url == u }) wanted.add(Wanted(u, s.id))
                if (!guideless(s)) for (c in st.channels) for (k in keysOf(s.id, st, c)) filter.keys.add(k)
            }
            // a paid guide (Schedules Direct) is for the channels of every source: its programmes are named by them
            if (sources.any { it.enabled && it.kind == "account" && it.accountType == "schedulesdirect" })
                for (s in sources) if (!guideless(s)) for (c in states[s.id]?.channels ?: continue) filter.keys.add(Xmltv.guideKey(c.name))
            // the guide ids the user gave channels
            for (v in guideIds().values) Xmltv.guideKey(v).takeIf { it.isNotEmpty() }?.let { filter.keys.add(it) }
            back = backDays(days)
        }
        val hours = refreshHours()
        val budget = guideBudget()
        filter.languages.addAll(guideLanguages())
        val now = System.currentTimeMillis() / 1000
        filter.from = now - back * 86400L
        filter.until = now + days * 86400L
        filter.cancel = update
        val signature = GuideIndex.signatureOf(filter, days, "back $back, at most $budget")
        val result = HashMap<String, GuideData>()
        val dir = File(cacheDir, "guides").apply { mkdirs() }
        // what was there before: kept when the update is stopped
        fun keepAsItWas(url: String) { synchronized(lock) { guides[url] }?.let { result[url] = it } }
        var stopped = false
        if (filter.keys.isNotEmpty()) for (w in wanted) {
            if (quit.get()) return
            if (update.get()) { stopped = true; keepAsItWas(w.url); continue }
            // its source removed, signed out of or switched off meanwhile, or the link no longer a guide of any source
            // that is on (its server gave it with the login of before): nothing downloaded or read for it
            if (synchronized(lock) { sources.none { it.id == w.sourceId } || sources.none { s -> s.enabled && w.url in guideUrlsOf(s, states[s.id]) } }) { stopped = true; continue }
            val base = TvNet.hashOf(w.url)
            val path = File(dir, "$base.xmltv")
            // the last whole guide, set aside while a new one comes and reads (back in place if the app stopped then:
            // the new one was never read whole)
            val whole = File(dir, "$base.whole")
            if (whole.exists()) { path.delete(); whole.renameTo(path) }
            val age = ageOf(path)
            val mine = onlySources.isEmpty() || onlySources.contains(w.sourceId)
            var error = ""
            var fresh = false
            val nowMs = System.currentTimeMillis()
            if (download && mine && (age < 0 || (forced && onlySources.isNotEmpty()) ||
                        (byAge && hours > 0 && age > hours * 3600L - 600 && cutTries.mayTry(w.url, nowMs)))) {
                progress(w.sourceId, "guide", 0)
                // (a new guide that fails or comes cut short leaves its channels' programmes as they were)
                if (path.exists() && !path.renameTo(whole)) whole.delete()
                try {
                    if (w.url.startsWith(ACCOUNT_GUIDE)) accountGuide(w.sourceId, path, days)
                    else TvNet.download(app, w.url, path, update, guideAuthOf(w.sourceId, w.url), gzip = true) { r, _ -> progress(w.sourceId, "guide", r) }
                    fresh = path.exists()
                } catch (e: CancelledException) {
                    if (!path.exists()) whole.renameTo(path)
                    if (quit.get()) return
                    synchronized(lock) { states[w.sourceId]?.let { it.busy = false; it.stage = "" } }
                    stopped = true
                    keepAsItWas(w.url)
                    continue
                } catch (e: Exception) {
                    error = TvErrors.reason(e)
                    Log.i(TAG, "a guide of ${TvNet.hostOf(w.url)} could not be downloaded: $error")
                    // where it broke (debug builds: no address in it)
                    if (BuildConfig.DEBUG) Log.d(TAG, "guide download failure", e)
                }
                // (failed: the last whole one back, its date too: tried again by age; a part written is dropped)
                if (!fresh && whole.exists()) { path.delete(); whole.renameTo(path) }
                synchronized(lock) { states[w.sourceId]?.let { it.busy = false; it.stage = "" } }
            }
            val data = GuideData(w.url, w.sourceId)
            data.error = error
            if (!path.exists()) {
                data.failed = error.isNotEmpty()
                result[w.url] = data
                continue
            }
            val took = SystemClock.elapsedRealtime()
            data.updated = path.lastModified() / 1000
            data.signature = signature
            val old = synchronized(lock) { guides[w.url] }
            if (old != null && old.signature.contentEquals(signature) && old.updated == data.updated && old.descPath.isNotEmpty()) {
                // read already for the same channels and days
                result[w.url] = old
                continue
            }
            val indexPath = File(dir, "$base.idx")
            // (only the days kept: an index holds a day more ahead, read again the next day)
            var index = GuideIndex.read(indexPath, path, signature, filter.from, filter.until)
            val indexed = index != null
            var attempt = 0
            while (index == null && attempt++ < 2) {
                val reading = GuideIndex.Index()
                // the days kept and one more ahead (the index serves tomorrow too), at most the programmes the device
                // holds: fewer days ahead then, never less than one
                val all = GuideFilter().also {
                    it.keys.addAll(filter.keys); it.languages.addAll(filter.languages); it.from = filter.from
                    it.until = filter.until + 86400L; it.cancel = update
                    it.maxProgrammes = budget; it.minUntil = now + 86400L
                    it.deadline = System.nanoTime() + READ_SECONDS * 1_000_000_000L
                    it.progress = { bytes, channels -> progress(w.sourceId, "reading", bytes, channels) }
                }
                // the descriptions to a file of their own; a new file each time (the last one may be open)
                reading.descName = "$base-${System.currentTimeMillis()}.desc"
                val descFile = File(dir, reading.descName)
                progress(w.sourceId, "reading", 0, 0)
                val read = try {
                    descFile.outputStream().buffered(256 * 1024).use { Xmltv.parse(path, all, it) }
                } finally {
                    synchronized(lock) { states[w.sourceId]?.let { it.busy = false; it.stage = ""; it.matched = 0 } }
                }
                if (update.get()) {
                    // stopped (Stop, the page left, the add-on off): the last whole guide back, as it was
                    descFile.delete()
                    if (fresh && whole.exists()) { path.delete(); whole.renameTo(path) }
                    if (quit.get()) return
                    stopped = true
                    break
                }
                val unread = read.error.isNotEmpty() && read.programmes == 0
                if (fresh) {
                    if (GuideUpdate.dropNew(read.cut, unread, whole.exists())) {
                        // cut short, or no guide (an error page): dropped, the last whole one read again (its index
                        // with it); downloaded again a few times, then by age
                        Log.i(TAG, "a guide of ${TvNet.hostOf(w.url)} came cut short or unreadable: the last whole one is kept")
                        descFile.delete()
                        path.delete()
                        whole.renameTo(path)
                        cutTries.cut(w.url, nowMs, hours * 3600_000L)
                        fresh = false
                        data.error = if (read.cut) GuideUpdate.CUT else read.error
                        data.updated = path.lastModified() / 1000
                        index = GuideIndex.read(indexPath, path, signature, filter.from, filter.until)
                        continue
                    }
                    whole.delete()
                    if (read.cut || unread) cutTries.cut(w.url, nowMs, hours * 3600_000L) else cutTries.whole(w.url)
                }
                if (unread) { data.error = read.error; data.failed = true }
                if (read.cut) data.error = GuideUpdate.CUT
                reading.idByName.putAll(read.idByName)
                reading.languages.addAll(read.languages)
                reading.shortenedUntil = read.shortenedUntil
                reading.limited = read.limited
                for ((k, v) in read.lists) reading.lists[k] = v
                if (read.error.isEmpty() && !GuideIndex.write(indexPath, path, signature, reading))
                    Log.i(TAG, "the index of a guide of ${TvNet.hostOf(w.url)} could not be written")
                // the days kept (the index holds one more): the lists cut in place, never copied
                for (list in read.lists.values) list.removeAll { (it.stop > 0 && it.stop < filter.from) || it.start > filter.until }
                index = reading
            }
            if (stopped) { keepAsItWas(w.url); continue }
            if (fresh) whole.delete()
            if (index == null) {
                result[w.url] = data.also { it.failed = true }
                continue
            }
            data.descPath = File(dir, index.descName).path
            for ((k, list) in index.lists) {
                if (list.isEmpty()) continue
                data.programmes += list.size
                data.byKey[k] = list
            }
            data.idByName.putAll(index.idByName)
            data.languages.addAll(index.languages)
            data.note = limitNote(index, now, data.byKey.size)
            if (data.note.isNotEmpty()) Log.i(TAG, "a guide of ${TvNet.hostOf(w.url)} is too large for the device: ${data.note}")
            Log.d(TAG, "guide of ${TvNet.hostOf(w.url)}: ${data.programmes} programmes of ${data.byKey.size} channels, " +
                    "${if (indexed) "from its index" else "read"} in ${SystemClock.elapsedRealtime() - took} ms")
            result[w.url] = data
        }
        synchronized(lock) {
            for ((url, g) in result) {
                val old = guides[url]
                if (old === g) continue
                // a guide that could not be read again keeps what it had; one that came whole replaces it, an empty
                // <tv/> too (GuideUpdate)
                if (old != null && GuideUpdate.keepOld(g.failed, g.byKey.size, old.byKey.size)) {
                    old.error = g.error
                } else {
                    if (old != null && old.descPath != g.descPath && old.descPath.isNotEmpty()) File(old.descPath).delete()
                    guides[url] = g
                }
            }
            val it = guides.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (!result.containsKey(e.key) && onlySources.isEmpty() && !stopped) {
                    if (e.value.descPath.isNotEmpty()) File(e.value.descPath).delete()
                    it.remove()
                }
            }
            // the descriptions of earlier readings that nothing points to
            val inUse = guides.values.map { File(it.descPath).name }.toSet()
            val bases = result.keys.map { TvNet.hashOf(it) }.toSet()
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".desc") && bases.contains(f.name.substringBefore('-')) && !inUse.contains(f.name)) f.delete()
            }
            // the files of guides no source has any more (removed, turned off, a catalog guide only tried): 50 to
            // 500 MB each, kept for ever before
            if (onlySources.isEmpty() && filter.keys.isNotEmpty() && !quit.get() && !stopped) {
                val keep = wanted.map { TvNet.hashOf(it.url) }.toSet()
                dir.listFiles()?.forEach { f ->
                    val base = f.name.substringBefore('.').substringBefore('-')
                    if (base !in keep && (f.name.endsWith(".xmltv") || f.name.endsWith(".idx") || f.name.endsWith(".desc") || f.name.endsWith(".part") || f.name.endsWith(".whole"))) f.delete()
                }
            }
        }
        if (stopped) Log.i(TAG, "the guides' update was stopped: the last guides are kept")
    }

    /** what a guide's row says when the device could not hold all of it (the days ahead it kept, or part of its channels) */
    private fun limitNote(index: GuideIndex.Index, now: Long, channels: Int): String {
        val r = app.resources
        return when {
            index.limited -> r.getQuantityString(R.plurals.rd_tv_guide_too_large_channels, channels, channels)
            index.shortenedUntil > 0L -> {
                val ahead = ((index.shortenedUntil - now + 43200L) / 86400L).toInt().coerceAtLeast(1)
                r.getQuantityString(R.plurals.rd_tv_guide_too_large_days, ahead, ahead)
            }
            else -> ""
        }
    }

    /** Internet radio without a guide of its own: its stations are not looked up in the guides of TV channels. */
    private fun guideless(s: SourceConfig) = RadioBrowser.isRadio(s.url) && s.epg.isEmpty()

    /** The channels of every source in order, each with its guide (its sources' guides first). */
    private fun rebuild(loaded: Boolean = true) {
        val out = ArrayList<TvChannel>()
        val guideIds = guideIds()
        synchronized(lock) {
            val ordered = ArrayList<GuideData>()
            for (s in sources) {
                if (!s.enabled) continue
                for (u in guideUrlsOf(s, states[s.id])) guides[u]?.let { if (!ordered.contains(it)) ordered.add(it) }
            }
            var sequence = 0
            val used = HashSet<String>()
            for (s in sources) {
                if (!s.enabled) continue
                val st = states[s.id] ?: continue
                val mine = ordered.filter { it.sourceId == s.id } + ordered.filter { it.sourceId != s.id }
                for (c in st.channels) {
                    // (the stations of a country are not counted: 5,000 of them moved the numbers of the channels after)
                    val counted = !RadioBrowser.isRadio(s.url)
                    if (counted) ++sequence
                    var key = s.id + if (c.tvgId.isEmpty()) "/n:" + c.name else "/i:" + c.tvgId
                    // the same channel twice in a list (two qualities)
                    if (!used.add(key)) {
                        var n = 2
                        while (!used.add("$key#$n")) ++n
                        key = "$key#$n"
                    }
                    val keys = keysOf(s.id, st, c, key)
                    // a "+1" channel matched to its main one: the guide an hour later
                    val shift = if (c.guideShiftSecs == 0) (st.autoKeys[identOf(c)]?.second ?: 0) * 3600 else 0
                    var found: List<Entry>? = null
                    var desc = ""
                    if (!guideless(s) || !guideIds[key].isNullOrEmpty()) for (g in mine) {
                        var f: List<Entry>? = null
                        for (k in keys) { f = g.byKey[k]; if (f != null) break }
                        if (f == null) for (k in keys) {
                            val id = g.idByName[k] ?: continue
                            f = g.byKey[id]
                            if (f != null) break
                        }
                        if (!f.isNullOrEmpty()) { found = f; desc = g.descPath; break }
                    }
                    val channel = if (shift != 0 && guideIds[key].isNullOrEmpty()) c.copy().also { it.guideShiftSecs = shift } else c
                    out.add(TvChannel(key, s.id, channel, if (c.number > 0) c.number else if (counted) sequence else 0, found, desc))
                }
            }
            ++revision
        }
        publish(out, loaded)
    }

    private var lastChannels: List<TvChannel> = emptyList()
    private var isLoaded = false

    /** The state for the interface: the channels (as last built) and the sources as they are now. */
    private fun publish(channels: List<TvChannel>? = null, loaded: Boolean? = null) {
        val statuses = ArrayList<SourceStatus>()
        val languages = HashSet<String>()
        synchronized(lock) {
            if (channels != null) lastChannels = channels
            if (loaded != null) isLoaded = loaded
            for (s in sources) {
                val st = states[s.id]
                val mine = lastChannels.filter { it.sourceId == s.id }
                val urls = guideUrlsOf(s, st)
                val g = urls.mapNotNull { guides[it] }
                val error = st?.error?.ifEmpty { g.firstOrNull { it.error.isNotEmpty() && it.byKey.isEmpty() }?.error ?: "" } ?: ""
                // every guide of the source, those turned off too
                val all = (urls + s.guidesOff).distinct()
                val own = st?.headerGuides ?: emptyList()
                val found = s.autoGuide?.guides ?: emptyList()
                val guideStatuses = all.map { u ->
                    val d = guides[u]
                    GuideStatus(u, when { u.startsWith(ACCOUNT_GUIDE) -> "account"; u in s.epg -> "added"; u in found -> "found"; u in own -> "playlist"; else -> "added" },
                        u !in s.guidesOff, d?.byKey?.size ?: 0, d?.programmes ?: 0, d?.error ?: "", d?.updated ?: 0, d?.note ?: "")
                }
                statuses.add(SourceStatus(s.id, s.name, s.kind, s.enabled, s.catalogId, mine.size, mine.count { it.hasGuide },
                    mine.maxOfOrNull { it.catchupDays } ?: 0, st?.busy == true, st?.stage ?: "", st?.received ?: 0, error,
                    st?.playlistUpdated ?: 0, st?.hasVod == true, st?.hasSeries == true, RadioBrowser.isRadio(s.url), s.epg.toList(), s.accountType,
                    st?.refused == true, st?.check, st?.checking == true, s.autoGuide?.found ?: 0, s.autoGuide?.total ?: 0,
                    st?.autoBusy == true, st?.autoNone == true, guideStatuses, if (s.kind == "account") s.server else "", st?.matched ?: 0))
            }
            for (g in guides.values) languages.addAll(g.languages)
            _state.value = TvState(revision, isLoaded, lastChannels, statuses, languages)
        }
    }

    /* Accounts, guides, the automatic guide, the catalog's health */

    /** a channel within its source: its tvg-id, else its name (as the automatic guide keeps its keys) */
    private fun identOf(c: Channel) = if (c.tvgId.isNotEmpty()) "i:" + c.tvgId else "n:" + c.name

    /** the keys a channel is looked for in the guides: the guide id the user gave it, else its own and those found for it */
    private fun keysOf(sourceId: String, st: SourceState, c: Channel, channelKey: String = ""): List<String> {
        val given = if (channelKey.isNotEmpty()) guideIds()[channelKey] else null
        if (!given.isNullOrEmpty()) return listOf(Xmltv.guideKey(given))
        val auto = st.autoKeys[identOf(c)]?.first ?: emptyList()
        return if (auto.isEmpty()) guideKeysOf(c) else (guideKeysOf(c) + auto).distinct()
    }

    @Volatile private var guideIdsCache: Map<String, String>? = null

    /** the guide ids the user gave channels (a channel's menu: Its guide id), by the channel's key */
    fun guideIds(): Map<String, String> {
        guideIdsCache?.let { return it }
        val o = try { JSONObject(prefs.getString("guideIds", "{}")!!) } catch (e: Exception) { JSONObject() }
        return o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotEmpty() }.also { guideIdsCache = it }
    }

    fun setGuideId(channelKey: String, guideId: String) {
        val map = guideIds().toMutableMap()
        if (guideId.isBlank()) map.remove(channelKey) else map[channelKey] = guideId.trim()
        guideIdsCache = map
        prefs.edit { putString("guideIds", JSONObject(map as Map<*, *>).toString()) }
        start()
        post { loadGuides(false, emptyList()); rebuild() }
    }

    /** the account of a guide that asks for its sign-in (an M3U with a sign-in, Tvheadend) */
    private fun guideAuthOf(sourceId: String, url: String): TvAuth? {
        // (signed out of or switched off meanwhile: it has no sign-in to give)
        val s = synchronized(lock) { sources.firstOrNull { it.id == sourceId && it.enabled } } ?: return null
        if (s.kind != "account" || url !in (synchronized(lock) { states[sourceId]?.headerGuides } ?: emptyList())) return null
        return TvAccounts.authOf(s.accountType, s.account())
    }

    /** an account's JSON guide written as XMLTV where the guides' index reads it */
    private fun accountGuide(sourceId: String, path: File, days: Int) {
        // (signed out of or switched off while the update ran: not asked, and no sign-in made for it. An account with
        // no password signed itself in again here, its guide still on the update's list)
        val s = synchronized(lock) { sources.firstOrNull { it.id == sourceId && it.enabled }?.let { copyOf(it) } } ?: return
        val channels = synchronized(lock) {
            if (s.accountType == "schedulesdirect") states.filterKeys { k -> sources.any { it.id == k && it.enabled } }.values.flatMap { it.channels }
            else states[sourceId]?.channels ?: emptyList()
        }
        val now = System.currentTimeMillis() / 1000
        val a = s.account()
        try {
            val progs = TvAccounts.guide(s.accountType, a, channels, now - 3600 * 6, now + days.coerceAtMost(7) * 86400L)
            val tmp = File(path.path + ".part")
            tmp.bufferedWriter(Charsets.UTF_8).use { TvAccounts.writeXmltv(progs, it) }
            if (!tmp.renameTo(path)) { path.delete(); tmp.renameTo(path) }
            synchronized(lock) { states[sourceId]?.refused = false }
        } catch (e: TvAccountException) {
            synchronized(lock) { states[sourceId]?.let { if (e.refused) it.refused = true } }
            throw java.io.IOException(e.message)
        }
        // a token it took (Schedules Direct's lasts a day)
        if (a.token.isNotEmpty() && a.token != s.token) {
            synchronized(lock) {
                sources.firstOrNull { it.id == sourceId && it.enabled && it.account().sameLogin(s.account()) }?.let { it.token = a.token; it.userId = a.userId.ifEmpty { it.userId }; if (a.tokenUntil > 0) it.tokenUntil = a.tokenUntil }
            }
            saveConfig()
        }
    }

    /** Sign in / Test of an account (a new one, or one added): its answer kept for its row; a token kept. */
    fun checkAccount(config: SourceConfig, progress: (TvCheck) -> Unit, cancel: AtomicBoolean? = null, done: (TvCheck) -> Unit) {
        start()
        val id = config.id
        synchronized(lock) { states[id]?.let { it.checking = true } }
        publish()
        Thread {
            // (an empty secret of an account being edited: the one kept)
            val kept = if (id.isNotEmpty()) source(id) else null
            val a = config.account()
            if (kept != null) {
                if (a.password.isEmpty()) a.password = kept.password
                if (a.pin.isEmpty()) a.pin = kept.pin
                if (a.key.isEmpty()) a.key = kept.key
                if (a.code.isEmpty()) a.code = kept.code
            }
            // (an account being edited, its server or login another one than the one kept: the token is for the form)
            val forKept = kept != null && a.sameLogin(kept.account())
            val r = try { TvAccounts.check(config.accountType, a, progress, cancel) } catch (e: Throwable) {
                Log.w(TAG, "a sign-in failed: ${e.javaClass.simpleName}")
                TvCheck(TvCheckState.NO_ANSWER)
            }
            synchronized(lock) {
                // (signed out of meanwhile: what the server said of the old sign-in is not shown on its row)
                val signedOut = kept != null && sources.firstOrNull { it.id == id }?.signOuts != kept.signOuts
                states[id]?.let { it.checking = false; if (!signedOut) { it.check = r; it.checkAsked = a; it.refused = r.state == TvCheckState.WRONG || r.state == TvCheckState.REFUSED } }
                if (forKept && r.token.isNotEmpty()) sources.firstOrNull { it.id == id && it.account().sameLogin(kept!!.account()) }?.let { it.token = r.token; it.userId = r.userId; it.tokenUntil = r.tokenUntil }
            }
            if (forKept && r.token.isNotEmpty()) post { saveConfig() }
            publish()
            done(r)
        }.start()
    }

    /**
     * Sign out: an account's secrets and token forgotten, a login typed inside its address too. It is off afterwards,
     * until it is turned on or saved again, as on the desktop: nothing asks its server meanwhile (an account with no
     * password signed itself in again at the next update).
     */
    fun signOut(id: String) {
        // (at once, as removeSource: an update in progress keeps the worker, and the app closed meanwhile would lose it)
        val now = configLoaded
        // (an update of it on its way stops here: the guide it is downloading is asked with the login it started with)
        if (synchronized(lock) { states[id]?.busy == true }) stopUpdate()
        if (now) {
            synchronized(lock) { forget(id); drop(id) }
            publish()
            // (its lists hold the token in their addresses: off the disk now too, unless it is on again by then)
            Thread({
                saveConfig()
                if (synchronized(lock) { sources.none { it.id == id && it.enabled } }) sourceDir(id).deleteRecursively()
            }, "LiveTv-save").start()
        }
        post {
            // (the account itself once only: a sign in typed since is a new one, and what it reads comes after this.
            // What an update on its way read with the old login is dropped here, behind it)
            synchronized(lock) {
                if (!now) forget(id)
                drop(id)
                // (an update on its way was refused or failed since: an account that is off has nothing to say. The
                // answer of a Sign in or a Test pressed since the sign out stays: it is that press's own)
                if (sources.none { it.id == id && it.enabled }) states[id]?.let { it.refused = false; it.error = "" }
            }
            if (!now) saveConfig()
            sourceDir(id).deleteRecursively()
            loadGuides(false, emptyList())
            rebuild()
            publish()
            // (what the stop above cut off for the other sources, as after a source is removed)
            refreshDue()
        }
    }

    /** what a sign out forgets of an account (under the lock) */
    private fun forget(id: String) {
        sources.firstOrNull { it.id == id }?.let {
            it.unread.keys.removeAll(SourceConfig.SIGN_IN_SECRETS)
            it.password = ""; it.pin = ""; it.key = ""; it.code = ""; it.token = ""; it.userId = ""; it.tokenUntil = 0
            it.server = TvAccounts.signedOut(it.server)
            // (a login typed inside its list's or its guide's link is a password as well, and so is its user's name:
            // an account with no password was signed in again with the name alone)
            if (it.kind == "account") { it.url = TvAccounts.signedOut(it.url); it.guideUrl = TvAccounts.signedOut(it.guideUrl) }
            it.username = ""
            it.loginGone.clear()
            for (k in listOf("server", "url", "guideUrl")) if (it.unread.containsKey(k) && (k == "server" || it.kind == "account")) it.loginGone.add(k)
            // (the guide links its server gave carry the login: the switch of one that was switched off goes with
            // them, and so does one that could not be read, which may be such a link)
            forgetGuidesOff(it, states[id]?.headerGuides ?: emptyList())
            it.unread.remove("guidesOff")
            it.enabled = false
            // (an answer of a sign-in or an update asked for before this is no longer its own: no token kept from it)
            it.signOuts++
        }
        states[id]?.let { it.check = null; it.checkAsked = null; it.refused = false; it.error = "" }
    }

    /**
     * the switches of the guides a source's server gave that were switched off (`gave`; under the lock): their links
     * carry its login. The one of its own guide (no link: a name), of the guide link typed for it and of a guide the
     * user added stay (TvAccounts.guidesOffKept)
     */
    private fun forgetGuidesOff(config: SourceConfig, gave: List<String>) {
        val kept = TvAccounts.guidesOffKept(config.guidesOff, config.epg + config.guideUrl + (ACCOUNT_GUIDE + config.id), gave)
        if (kept.size != config.guidesOff.size) { config.guidesOff.clear(); config.guidesOff.addAll(kept) }
    }

    /**
     * the lists an account read with its login (under the lock): its channels and the guide links its server gave
     * hold it in their addresses. Gone here and from the list that is shown; a sign in reads them again
     */
    private fun drop(id: String) {
        states[id]?.let { it.channels = emptyList(); it.headerGuides = emptyList() }
        lastChannels = lastChannels.filter { it.sourceId != id }
        ++revision
    }

    /** The TV servers of this network (TvDiscovery), not added yet. */
    fun discover(done: (List<TvFound>) -> Unit) {
        Thread {
            // debug builds: the addresses the tests answer on too (the emulator's host)
            val extra = if (BuildConfig.DEBUG) (settings.getString("rd_debug_discovery_hosts", "") ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() } else emptyList()
            val ports = TvDiscovery.Ports.of(if (BuildConfig.DEBUG) settings.getString("rd_debug_discovery_ports", "") ?: "" else "")
            val found = TvDiscovery.find(extra, extraPorts = ports)
            val have = synchronized(lock) { sources.filter { it.kind == "account" }.map { it.server.trimEnd('/').lowercase() }.toSet() }
            done(found.filter { it.address.lowercase() !in have })
        }.start()
    }

    /* Guides: on/off, update, edit, remove */

    fun setGuideOn(sourceId: String, url: String, on: Boolean) {
        post {
            synchronized(lock) { sources.firstOrNull { it.id == sourceId }?.let { if (on) it.guidesOff.remove(url) else if (url !in it.guidesOff) it.guidesOff.add(url) } }
            saveConfig()
            loadGuides(on, if (on) listOf(sourceId) else emptyList(), byAge = false)
            rebuild()
        }
    }

    /** A guide the user added, or one found for the channels, taken away (one of the playlist's: turned off). */
    fun removeGuide(sourceId: String, url: String) {
        post {
            synchronized(lock) {
                sources.firstOrNull { it.id == sourceId }?.let { s ->
                    when {
                        s.epg.remove(url) -> {}
                        s.autoGuide?.guides?.contains(url) == true -> s.autoGuide = s.autoGuide?.let { a -> AutoGuide(a.found, a.total, a.guides - url, a.at) }
                        url !in s.guidesOff -> s.guidesOff.add(url)
                    }
                }
            }
            saveConfig()
            loadGuides(false, emptyList())
            rebuild()
        }
    }

    fun replaceGuide(sourceId: String, old: String, new: String) {
        post {
            synchronized(lock) { sources.firstOrNull { it.id == sourceId }?.let { s -> val i = s.epg.indexOf(old); if (i >= 0) s.epg[i] = new.trim() else s.epg.add(new.trim()) } }
            saveConfig()
            loadGuides(true, listOf(sourceId), byAge = false)
            rebuild()
        }
    }

    /** a source's guides downloaded again now (Update of a guide) */
    fun refreshGuides(sourceId: String) {
        start()
        post { loadGuides(true, listOf(sourceId), forced = true); rebuild() }
    }

    /* The catalog's health: what the app saw of an entry (works, its channels; not answering after two failures) */

    fun catalogHealth(): Map<String, CatalogHealth> {
        val o = try { JSONObject(prefs.getString("catalogHealth", "{}")!!) } catch (e: Exception) { JSONObject() }
        return o.keys().asSequence().mapNotNull { k -> CatalogHealth.of(o.optJSONObject(k))?.let { k to it } }.toMap()
    }

    private fun setCatalogHealth(id: String, ok: Boolean, channels: Int) {
        val o = try { JSONObject(prefs.getString("catalogHealth", "{}")!!) } catch (e: Exception) { JSONObject() }
        o.put(id, CatalogHealth.next(CatalogHealth.of(o.optJSONObject(id)), ok, channels, System.currentTimeMillis() / 1000).toJson())
        prefs.edit { putString("catalogHealth", o.toString()) }
    }

    /* The automatic guide (EpgMatch): a source's channels without a guide matched to iptv-org's database, the free
     * guides of the catalog that carry them added for its countries */

    @Volatile private var matchIndex: Set<String>? = null
    private val matchTables = HashMap<String, EpgMatch.Table>()

    /** the tables made from iptv-org's channels.json this week (the app's files), else the app's own */
    private fun matchDir() = File(dataDir, "epgmatch")

    private fun knownCountries(): Set<String> {
        matchIndex?.let { return it }
        val text = try {
            File(matchDir(), "index.json").takeIf { it.exists() }?.readText() ?: app.assets.open("livetv/epgmatch/index.json").bufferedReader().use { it.readText() }
        } catch (e: Exception) { "{}" }
        val o = try { JSONObject(text).optJSONObject("countries") ?: JSONObject() } catch (e: Exception) { JSONObject() }
        return o.keys().asSequence().toSet().also { matchIndex = it }
    }

    private fun matchTable(cc: String): EpgMatch.Table? = synchronized(matchTables) {
        matchTables[cc] ?: try {
            val f = File(matchDir(), "$cc.txt")
            val text = if (f.exists()) f.readText() else app.assets.open("livetv/epgmatch/$cc.txt").bufferedReader().use { it.readText() }
            EpgMatch.table(text, cc).also { matchTables[cc] = it }
        } catch (e: Exception) { null }
    }

    /**
     * iptv-org's channels.json (8 MB) and guides.json (25 MB: which channels a guide carries) read once a week into
     * the tables, only the fields needed, on a network that isn't metered (Wi-Fi, Ethernet: the app's own tables
     * meanwhile, those the Samsung TV app ships too).
     */
    private fun refreshMatchTables() {
        val index = File(matchDir(), "index.json")
        val tried = File(dataDir, "epgmatch-tried")
        if (System.currentTimeMillis() - maxOf(index.lastModified(), tried.lastModified()) < 7 * 86400_000L) return
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        if (cm == null || cm.isActiveNetworkMetered) return
        dataDir.mkdirs()
        tried.writeText("")
        val guidesFile = File(cacheDir, "guides.json")
        val channelsFile = File(cacheDir, "channels.json")
        try {
            fun android.util.JsonReader.text(): String = if (peek() == android.util.JsonToken.STRING) nextString() else { skipValue(); "" }
            TvNet.download(app, "https://iptv-org.github.io/api/guides.json", guidesFile, quit)
            val carried = HashSet<String>()
            android.util.JsonReader(guidesFile.bufferedReader(Charsets.UTF_8)).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    r.beginObject()
                    while (r.hasNext()) if (r.nextName() == "channel") r.text().takeIf { it.isNotEmpty() }?.let { carried.add(it) } else r.skipValue()
                    r.endObject()
                }
                r.endArray()
            }
            guidesFile.delete()
            if (carried.size < 1000) return
            TvNet.download(app, "https://iptv-org.github.io/api/channels.json", channelsFile, quit)
            val tables = EpgMatch.TableBuilder(carried)
            android.util.JsonReader(channelsFile.bufferedReader(Charsets.UTF_8)).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    var id = ""; var name = ""; var cc = ""; var closed = false
                    val alt = ArrayList<String>()
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "id" -> id = r.text()
                            "name" -> name = r.text()
                            "country" -> cc = r.text()
                            "alt_names" -> if (r.peek() == android.util.JsonToken.BEGIN_ARRAY) {
                                r.beginArray(); while (r.hasNext()) r.text().takeIf { it.isNotEmpty() }?.let { alt.add(it) }; r.endArray()
                            } else r.skipValue()
                            "closed", "replaced_by" -> if (r.peek() == android.util.JsonToken.NULL) r.nextNull() else if (r.text().isNotEmpty()) closed = true
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    tables.add(id, name, alt, cc, closed)
                }
                r.endArray()
            }
            channelsFile.delete()
            if (tables.countries < 50) return
            val dir = matchDir().apply { mkdirs() }
            dir.listFiles()?.forEach { if (it.name.endsWith(".txt")) it.delete() }
            val counts = JSONObject()
            for ((c, file) in tables.files()) {
                File(dir, "$c.txt").writeText(file.first)
                counts.put(c, file.second)
            }
            File(dir, "index.json").writeText(JSONObject().put("countries", counts).put("source", "https://iptv-org.github.io/api/").toString())
            synchronized(matchTables) { matchTables.clear() }
            matchIndex = null
        } catch (e: CancelledException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "iptv-org's channels could not be read: ${e.javaClass.simpleName}")
        } finally {
            guidesFile.delete()
            channelsFile.delete()
        }
    }

    private fun autoGuideIfDue(id: String) {
        val s = synchronized(lock) { sources.firstOrNull { it.id == id && it.enabled }?.let { copyOf(it) } } ?: return
        if (s.autoGuideOff || s.kind == "account" || RadioBrowser.isRadio(s.url)) return
        val st = synchronized(lock) { states[id] } ?: return
        if (st.channels.isEmpty()) return
        val mine = synchronized(lock) { lastChannels.filter { it.sourceId == id } }
        val noGuide = (s.epg + st.headerGuides).none { it !in s.guidesOff }
        val daily = System.currentTimeMillis() - st.autoTried > 86400_000L
        // none of its own, or found before: now (quietly the second); its guides cover a part: once a day, quietly
        if (s.autoGuide != null || noGuide) autoGuide(id, quiet = s.autoGuide != null)
        else if (daily && mine.count { it.hasGuide } < mine.size) autoGuide(id, quiet = true)
    }

    /** Finds a guide for a source's channels: all of them when it has none of its own, else those its guides don't cover. */
    fun autoGuide(id: String, quiet: Boolean = false) {
        start()
        post {
            val s = synchronized(lock) { sources.firstOrNull { it.id == id }?.let { copyOf(it) } } ?: return@post
            val st = synchronized(lock) { states[id] } ?: return@post
            if (st.autoBusy) return@post
            st.autoBusy = true
            publish()
            try {
                refreshMatchTables()
                val own = (s.epg + st.headerGuides).filter { it !in s.guidesOff }
                val covered = synchronized(lock) { lastChannels.filter { it.sourceId == id && it.hasGuide && it.channel.guideShiftSecs == 0 }.map { identOf(it.channel) }.toSet() }
                val need = st.channels.filter { c -> own.isEmpty() || identOf(c) !in covered || st.autoKeys.containsKey(identOf(c)) }
                val catalog = catalog().optJSONArray("sources")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
                val entry = catalog.firstOrNull { s.catalogId.isNotEmpty() && it.optString("id") == s.catalogId }
                val entryCountries = entry?.optJSONArray("countries")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                val order = EpgMatch.countriesOf(need, entryCountries, TvCatalogRules.userCountry(), knownCountries()).take(6)
                val tables = order.mapNotNull { cc -> matchTable(cc)?.let { cc to it } }.toMap()
                val r = EpgMatch.match(need, tables, order)
                val keys = HashMap<String, Pair<List<String>, Int>>()
                need.forEachIndexed { i, c -> r.matches[i]?.let { m -> keys[identOf(c)] = EpgMatch.keys(m) to m.shift } }
                st.autoKeys = keys
                sourceDir(id).mkdirs()
                File(sourceDir(id), "autoguide.json").writeText(JSONObject().apply {
                    for ((k, v) in keys) put(k, JSONObject().put("keys", JSONArray(v.first)).put("shift", v.second))
                }.toString())
                val health = catalogHealth()
                val guides = EpgMatch.guides(r.countries, catalog, own) { health[it]?.notAnswering == true }
                synchronized(lock) {
                    sources.firstOrNull { it.id == id }?.autoGuide = if (r.found > 0) AutoGuide(r.found, r.total, guides.map { it.url }, System.currentTimeMillis()) else null
                }
                st.autoNone = r.found == 0
                st.autoTried = System.currentTimeMillis()
                saveConfig()
                st.autoBusy = false
                loadGuides(true, listOf(id))
                rebuild()
                if (r.found > 0 && !quiet) message(app.getString(org.videolan.vlc.R.string.rd_tv_guide_found, r.found.toString(), r.total.toString()))
            } finally {
                st.autoBusy = false
                publish()
            }
        }
    }

    /** the automatic guide taken away (Undo, Remove): not looked for again by itself */
    fun removeAutoGuide(id: String) {
        post {
            synchronized(lock) {
                sources.firstOrNull { it.id == id }?.let { it.autoGuide = null; it.autoGuideOff = true }
                states[id]?.let { it.autoKeys = emptyMap(); it.autoNone = false }
            }
            File(sourceDir(id), "autoguide.json").delete()
            saveConfig()
            loadGuides(false, emptyList())
            rebuild()
        }
    }

    /** the keys found before, read with the source's cached channels */
    private fun readAutoKeys(id: String): Map<String, Pair<List<String>, Int>> = try {
        val o = JSONObject(File(sourceDir(id), "autoguide.json").readText())
        o.keys().asSequence().associateWith { k ->
            val e = o.optJSONObject(k)
            (e?.optJSONArray("keys")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()) to (e?.optInt("shift") ?: 0)
        }
    } catch (e: Exception) { emptyMap() }

    /* Answers for the interface */

    private val descriptions = android.util.LruCache<String, String>(256)

    /** The description of a programme, read from its guide's file (the last ones kept). */
    fun description(channel: TvChannel, e: Entry): String {
        if (e.descLength <= 0) return ""
        val key = channel.descPath + ":" + e.descOffset
        descriptions.get(key)?.let { return it }
        return GuideIndex.readDescription(channel.descPath, e.descOffset, e.descLength).also { descriptions.put(key, it) }
    }

    private val descriptionReader = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "LiveTv-descriptions").apply { priority = Thread.NORM_PRIORITY - 1 } }
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * The description of a programme for the interface: at once when it was read already, else read on a thread of
     * its own and given to [done] on the main thread (read on the main thread, a list of channels took a third of a
     * second at the start)
     */
    fun description(channel: TvChannel, e: Entry, done: (String) -> Unit): String? {
        if (e.descLength <= 0) return ""
        val key = channel.descPath + ":" + e.descOffset
        descriptions.get(key)?.let { return it }
        descriptionReader.execute {
            val text = try { description(channel, e) } catch (t: Throwable) { "" }
            mainHandler.post { done(text) }
        }
        return null
    }

    /** The guides read again (their days or languages changed in the settings). */
    fun reloadGuides() {
        if (worker == null) return
        post { loadGuides(false, emptyList()); rebuild() }
    }

    /** The address of a past programme from the channel's archive, "" when none (with why: too old, not yet). */
    fun catchupUrl(channel: TvChannel, start: Long, stop: Long): Pair<String, String> {
        val c = channel.channel
        if (c.catchup == CatchupMode.NONE) return "" to "no archive"
        val now = System.currentTimeMillis() / 1000
        if (start >= now) return "" to "not yet"
        if (now - start > c.catchupDays * 86400L) return "" to "too old"
        val duration = maxOf(60L, minOf(stop, now) - start).toInt()
        val url = M3u.catchupUrl(c, start, if (stop > now) (stop - start).toInt() else duration, now)
        return if (url.isEmpty()) "" to "no archive" else url to ""
    }

    fun isArchived(channel: TvChannel, e: Entry, now: Long = System.currentTimeMillis() / 1000) =
        channel.channel.catchup != CatchupMode.NONE && e.start < now && now - e.start <= channel.catchupDays * 86400L

    /* Favourites, the channels watched last, the last one */

    @Volatile private var favoritesLoaded = false

    /** the favourites read once (a toggle before the start's reading reads them first: none lost) */
    private fun loadFavorites() {
        if (favoritesLoaded) return
        synchronized(_favorites) {
            if (favoritesLoaded) return
            _favorites.value = try { prefs.getString("favorites", "")!!.split('\n').filter { it.isNotEmpty() } } catch (e: Exception) { emptyList() }
            favoritesLoaded = true
        }
    }

    fun isFavorite(key: String) = _favorites.value.contains(key)

    fun toggleFavorite(key: String) {
        loadFavorites()
        val list = _favorites.value.toMutableList()
        if (!list.remove(key)) list.add(key)
        _favorites.value = list
        prefs.edit { putString("favorites", list.joinToString("\n")) }
    }

    val recent: List<String> get() = prefs.getString("recent", "")!!.split('\n').filter { it.isNotEmpty() }
    val lastChannel: String get() = prefs.getString("last", "") ?: ""

    fun watched(key: String) {
        val list = recent.toMutableList()
        list.remove(key)
        list.add(0, key)
        while (list.size > 30) list.removeAt(list.size - 1)
        prefs.edit { putString("recent", list.joinToString("\n")); putString("last", key) }
    }

    /* Reminders of the guide (in the app's process, as the desktop's) */

    data class Reminder(val key: String, val start: Long, val title: String)

    /** (read once, kept with every change: the guide asked for every future programme on every frame) */
    @Volatile private var remindersCache: List<Reminder>? = null

    private fun allReminders(): List<Reminder> = remindersCache ?: (prefs.getString("reminders", "") ?: "").split('\n').mapNotNull {
        val p = it.split('\t')
        if (p.size == 3) Reminder(p[0], p[1].toLongOrNull() ?: 0, p[2]) else null
    }.also { remindersCache = it }

    val reminders: List<Reminder> get() = allReminders().filter { it.start > System.currentTimeMillis() / 1000 - 600 }

    fun hasReminder(key: String, start: Long) = allReminders().any { it.key == key && it.start == start }

    fun toggleReminder(key: String, start: Long, title: String) {
        val list = reminders.toMutableList()
        if (!list.removeAll { it.key == key && it.start == start }) list.add(Reminder(key, start, title.replace('\t', ' ').replace('\n', ' ')))
        remindersCache = list
        prefs.edit { putString("reminders", list.joinToString("\n") { "${it.key}\t${it.start}\t${it.title}" }) }
    }

    /* The catalog of free, legal sources (the build's, or the project's newer copy) */

    private var catalogChecked = 0L

    fun catalog(): JSONObject {
        val bundled = try { JSONObject(app.assets.open("livetv/catalog.json").bufferedReader().use { it.readText() }) } catch (e: Exception) { JSONObject() }
        val cached = File(cacheDir, "catalog.json")
        val fetched = try { if (cached.exists()) JSONObject(cached.readText()) else null } catch (e: Exception) { null }
        // the newer of the two (the dates are ISO: they compare as text)
        if (fetched != null && fetched.optInt("version") == 1 && fetched.optString("updated") >= bundled.optString("updated")) return fetched
        return bundled
    }

    /** The project's copy of the catalog, at most once a day (quietly nothing when it is not there). */
    fun updateCatalog(done: () -> Unit) {
        start()
        post {
            val now = System.currentTimeMillis()
            val stamp = prefs.getLong("catalogChecked", 0)
            if (now - stamp < 86400_000L || now - catalogChecked < 86400_000L) return@post
            catalogChecked = now
            prefs.edit { putLong("catalogChecked", now) }
            try {
                val data = TvNet.fetch(app, "https://raw.githubusercontent.com/KuchiSofts/vlc-redesign/main/modules/misc/iptv/catalog/catalog.json", quit, 8 shl 20)
                val root = JSONObject(data)
                if (root.optInt("version") == 1 && root.optJSONArray("sources") != null) {
                    cacheDir.mkdirs()
                    File(cacheDir, "catalog.json").writeText(data)
                    done()
                }
            } catch (e: Exception) { }
        }
    }

    /** The project's form to suggest a source (as the desktop's suggestionUrl): a new discussion, its fields filled in. */
    fun suggestionUrl(): String {
        val body = "**Name:** \n\n**Website:** \n\n**M3U playlist link:** \n\n**EPG (XMLTV) link:** \n\n" +
                "**Languages / countries:** \n\n**Catch-up (how many days back):** \n\n**Films / series (VOD):** \n\n" +
                "**Free or paid:** \n\n**Why it belongs in the catalog (and that it is legal):** \n"
        return "https://github.com/KuchiSofts/vlc-redesign/discussions/new?category=ideas&title=" +
                M3u.encode("IPTV source: ") + "&body=" + M3u.encode(body)
    }

    /* Films and series of an Xtream Codes account */

    fun account(sourceId: String): Xtream.Account? = source(sourceId)?.takeIf { it.kind == "xtream" }?.let { Xtream.Account(it.server, it.username, it.password) }

    /** The films ("vod") or series of a source, from its cache or the account (on the worker). */
    fun library(sourceId: String, kind: String, done: (List<Xtream.VodItem>) -> Unit) {
        start()
        post {
            val account = account(sourceId) ?: return@post done(emptyList())
            val dir = sourceDir(sourceId)
            val file = File(dir, "$kind.json")
            val cats = File(dir, "$kind-categories.json")
            try {
                if (!file.exists() || ageOf(file) > 24 * 3600) {
                    cats.writeText(TvNet.fetch(app, Xtream.apiUrl(account, if (kind == "vod") "get_vod_categories" else "get_series_categories"), quit))
                    TvNet.download(app, Xtream.apiUrl(account, if (kind == "vod") "get_vod_streams" else "get_series"), file, quit)
                }
                val categories = Xtream.parseCategories(cats.readText())
                done(if (kind == "vod") Xtream.parseVodStreams(file.readText(), account, categories) else Xtream.parseSeries(file.readText(), categories))
            } catch (e: Exception) {
                done(emptyList())
            }
        }
    }

    fun seriesInfo(sourceId: String, seriesId: String, done: (Xtream.SeriesInfo) -> Unit) {
        post {
            val account = account(sourceId) ?: return@post done(Xtream.SeriesInfo())
            try {
                done(Xtream.parseSeriesInfo(TvNet.fetch(app, Xtream.apiUrl(account, "get_series_info", listOf("series_id" to seriesId)), quit), account))
            } catch (e: Exception) {
                done(Xtream.SeriesInfo())
            }
        }
    }

    fun message(text: String) {
        messages.value = SystemClock.elapsedRealtime() to text
    }

    val logoDir get() = File(cacheDir, "logos")
}
