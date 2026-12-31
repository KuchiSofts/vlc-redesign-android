/*
 * VLC Redesign, casting to DLNA TVs: one device and what it plays (the TV plays the file itself, this tells it
 * what to do and asks it each second where it is). No Android here: the player gets what happens through
 * [Listener], as if its own output said it (PlayerController).
 *
 * All of it runs on one thread of its own, in the order it was asked; a device that does not answer never holds
 * the screen.
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.cast

import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class DlnaPlayback(private val device: DlnaDevice, private val listener: Listener,
                   /** (tests: "host:port" where the device reaches this side, through a port the computer forwards to it) */
                   private val advertised: String? = null,
                   private val period: Long = 1000L,
                   private val call: (DlnaService, String, Array<out Pair<String, String>>) -> Map<String, String> =
                           { service, action, args -> Dlna.call(service, action, *args) }) {

    interface Listener {
        fun playing()
        fun paused()
        fun time(ms: Long)
        fun length(ms: Long)
        /** it stopped: at the end, by its own remote, or it never played (what it means: CastController) */
        fun ended()
        /** it does not answer any more */
        fun lost()
    }

    /**
     * [name]: the file's name (its extension says its kind); [type]: its kind when the system knows it.
     * [stream]: a network address, given on from here ([DlnaRelay]); the device cannot seek in it, so another place is
     * another start of it. [source]: its bytes, from a time (streams only) on
     */
    class Media(val title: String, val name: String, val type: String?, @Volatile var length: Long, val stream: Boolean = false,
                val source: (from: Long) -> DlnaFileServer.Source) {
        /** played past its length: that was the last few pieces of a channel (HLS), and it has none */
        @Volatile var endless = false
    }

    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "DlnaPlayback").apply { isDaemon = true } }

    /** which media the player is at: what an older one still says is not passed on */
    @Volatile private var current = 0

    // (the worker's own from here)
    private var server: DlnaFileServer? = null
    private var polling: ScheduledFuture<*>? = null
    private var played = false
    private var state = ""
    private var length = 0L
    /** to go there once it plays (a TV refuses to seek before); -1: nowhere */
    private var startAt = -1L
    /** the last place asked for, while the device may still say the old one */
    private var target = -1L
    private var settling = 0
    /** the place was asked for a second time */
    private var insisted = false
    /** Play was refused as the device was still busy with the address: asked again */
    private var playAgain = false
    /** opened paused: it waits for Play */
    private var waiting = false
    private var stopped = 0
    private var silent = 0
    private var refused = 0
    private var counted = 0L
    private var countedAt = 0L
    /** the stream played (null: a file), and the time of the media it was begun at */
    private var streamed: Media? = null
    private var base = 0L
    /** how many answers in a row were past the stream's length */
    private var past = 0
    /** the time the TV said last, and how many answers in a row said it again after the stream's last byte */
    private var saidLast = -1L
    private var dry = 0
    /** how many answers in a row were well past the length after the stream's last byte (one may be an old time) */
    private var over = 0
    /** the time of the media passed on last */
    private var shown = 0L

    // (the caller's own)
    /** the media open, and whether it is a channel stopped by a pause: Play begins it again, at what is on by then */
    private var media: Media? = null
    private var held = false
    private var begun = 0L
    /** paused, as asked here or on the device's own remote: another place in a stream is opened paused then */
    @Volatile private var halted = false

    /** plays [media] from [from], or gets it ready there when [paused] */
    fun open(media: Media, from: Long, paused: Boolean) {
        val id = ++current
        this.media = media
        held = false
        begun = from
        halted = paused
        run {
            end()
            start(id, media, from, paused)
        }
    }

    fun play() {
        media?.takeIf { held }?.let { return open(it, begun, false) }
        halted = false
        command {
            waiting = false
            playAgain = !ask("Play", "Speed" to "1")
        }
    }

    fun pause() {
        halted = true
        val channel = media?.let { it.stream && it.length <= 0L } == true
        if (!channel) return command {
            // (refused: it stays as it is, and the next answer says so)
            playAgain = false
            if (!ask("Pause")) halted = false
        }
        // (a TV holds a few seconds of a channel at most, and some stop when they run out)
        if (held) return
        held = true
        val id = ++current
        run {
            end()
            tell(id) { paused() }
        }
    }

    fun seek(ms: Long) {
        val m = media
        if (m?.stream == true) {
            if (m.length > 0L) open(m, ms, halted)
        } else command { if (played) goTo(ms) else startAt = ms }
    }

    /** the media ends here; the device stays the one to play on */
    fun stop() {
        media = null
        held = false
        current++
        run { end() }
    }

    /** the cast is over */
    fun close() {
        current++
        run { end() }
        worker.shutdown()
    }

    private fun run(block: () -> Unit) {
        try {
            worker.execute(block)
        } catch (_: RejectedExecutionException) {
            // (closed already)
        }
    }

    private fun command(block: () -> Unit) {
        val id = current
        run {
            if (id == current && polling != null) try {
                block()
            } catch (e: IOException) {
                // the next question to the device finds out whether it is gone
            }
        }
    }

    /** true when the device took it; false when it refused */
    private fun ask(action: String, vararg args: Pair<String, String>): Boolean = try {
        call(device.transport, action, args)
        true
    } catch (e: DlnaRefusal) {
        false
    }

    private fun end() {
        val was = polling ?: return
        was.cancel(false)
        polling = null
        // (a provider may allow one connection: it is free before anything else opens the channel)
        if (streamed != null) server?.close()
        try {
            ask("Stop")
        } catch (_: Exception) {
        } finally {
            server?.close()
            server = null
        }
    }

    private fun start(id: Int, media: Media, from: Long, paused: Boolean) {
        // (another one was asked for since)
        if (id != current) return
        played = false
        state = ""
        length = 0L
        streamed = media.takeIf { it.stream }
        base = if (media.stream) from else 0L
        past = 0
        saidLast = -1L
        dry = 0
        over = 0
        shown = 0L
        startAt = if (from >= 1000L && !media.stream) from else -1L
        target = -1L
        settling = 0
        waiting = paused
        stopped = 0
        silent = 0
        refused = 0
        counted = 0L
        countedAt = 0L
        playAgain = false
        // (the poll is set first: end() then stops whatever this has begun)
        polling = worker.scheduleWithFixedDelay({ poll(id) }, period, period, TimeUnit.MILLISECONDS)
        // (a file that can't be read is the media's fault, not the device's)
        val source = try { media.source(from) } catch (e: Exception) { return finish(id) { ended() } }
        try {
            val host = InetAddress.getByName(device.host)
            val here = if (advertised == null) localAddress(host) else InetAddress.getLoopbackAddress()
            val file = DlnaFileServer(source, kind(media), media.name.substringAfterLast('.', "").lowercase(), here,
                    advertised?.substringAfterLast(':')?.toIntOrNull() ?: 0) {
                // (nobody any more from the moment the cast stops, also while the device is slow to take its Stop)
                id == current && (it == host || (advertised != null && it.isLoopbackAddress))
            }
            server = file
            val address = "http://" + (advertised ?: "${here.hostAddress}:${file.port}") + file.path
            // (a TV that still shows something else refuses a new address until it is stopped)
            ask("Stop")
            if (!ask("SetAVTransportURI", "CurrentURI" to address,
                            "CurrentURIMetaData" to Dlna.metadata(address, media.title, kind(media), source.size, media.length))) return finish(id) { ended() }
            if (id != current) return
            if (paused) tell(id) { paused() } else playAgain = !ask("Play", "Speed" to "1")
        } catch (e: DlnaRefusal) {
            finish(id) { ended() }
        } catch (e: Exception) {
            finish(id) { lost() }
        }
    }

    private var sink: String? = null
    private fun kind(media: Media): String {
        val kinds = (if (media.stream) Dlna.STREAM_KINDS else Dlna.kinds(media.name))
                .ifEmpty { listOfNotNull(media.type?.takeIf { it.matches(Regex("(video|audio)/[a-z0-9.+-]{1,60}")) }) }
                .ifEmpty { listOf("video/mpeg") }
        if (sink == null) sink = try {
            device.connection?.let { call(it, "GetProtocolInfo", emptyArray())["Sink"] }.orEmpty()
        } catch (e: IOException) {
            ""
        }
        return Dlna.kind(kinds, sink)
    }

    /** nothing more comes from this media */
    private fun finish(id: Int, what: Listener.() -> Unit) {
        end()
        tell(id, what)
    }

    private fun tell(id: Int, what: Listener.() -> Unit) {
        if (id == current) listener.what()
    }

    private fun goTo(ms: Long) {
        if (!ask("Seek", "Unit" to "REL_TIME", "Target" to Dlna.time(ms))) return
        target = ms
        counted = ms
        settling = 5
        insisted = false
        tell(current) { time(ms) }
    }

    private fun poll(id: Int) {
        if (id != current || polling == null) return
        try {
            if (playAgain) playAgain = !ask("Play", "Speed" to "1")
            val now = call(device.transport, "GetTransportInfo", emptyArray())["CurrentTransportState"].orEmpty()
            // (some do not say where they are while they load, or never)
            val place = try { call(device.transport, "GetPositionInfo", emptyArray()) } catch (e: DlnaRefusal) { emptyMap() }
            silent = 0
            refused = 0
            if (now != "STOPPED" && now != "NO_MEDIA_PRESENT") stopped = 0
            if (now != "PLAYING") countedAt = 0L
            when (now) {
                "PLAYING" -> {
                    waiting = false
                    playAgain = false
                    if (!played) {
                        played = true
                        length(id, place)
                        if (startAt >= 0L) {
                            goTo(startAt)
                            startAt = -1L
                        }
                    }
                    if (state != now) tell(id) { halted = false; playing() }
                    val clock = System.nanoTime()
                    if (countedAt != 0L) counted += (clock - countedAt) / 1_000_000L
                    countedAt = clock
                    where(id, place)
                }
                "PAUSED_PLAYBACK" -> {
                    playAgain = false
                    if (state != now && played) tell(id) { halted = true; paused() }
                    if (played) where(id, place)
                }
                "STOPPED", "NO_MEDIA_PRESENT" -> if (!waiting && ++stopped >= when {
                            // (it says so for a moment as it opens the address, and some as they seek)
                            !played -> 10
                            settling > 0 -> 5
                            else -> 2
                        }) finish(id) { ended() }
            }
            // (all of the stream was sent, and a TV drops what it has not shown when the connection closes. It
            // closes once the TV's time stands still near the end, or is past it; one that says no time, or is
            // still loading, gets longer. Some say TRANSITIONING when they have run out)
            if (server?.streamEnded != null && (now == "PLAYING" || now == "TRANSITIONING")) {
                val said = Dlna.ms(place["RelTime"])
                dry = if (said == saidLast) dry + 1 else 0
                saidLast = said
                val l = streamed?.length ?: 0L
                over = if (l > 0L && shown > l + 5_000L) over + 1 else 0
                if (dry >= (if (l > 0L && shown >= l - 3_000L) 3 else 15) || over >= 3) server?.endStream()
            } else {
                dry = 0
                over = 0
                saidLast = -1L
            }
            state = now
        } catch (e: DlnaRefusal) {
            // (it is there, and answers nothing but errors: its player is gone)
            silent = 0
            if (++refused >= 10) finish(id) { lost() }
        } catch (e: IOException) {
            if (++silent >= 4) finish(id) { lost() }
        } catch (e: Exception) {
            // (a scheduled task that throws never runs again: the cast would stand still without a word)
            finish(id) { lost() }
        }
    }

    private fun length(id: Int, place: Map<String, String>) {
        // (what a TV says of a stream is a guess: libvlc, which reads it, knows)
        val l = streamed?.length ?: Dlna.ms(place["TrackDuration"])
        if (l > 0L && l != length) {
            length = l
            tell(id) { length(l) }
        }
    }

    private fun where(id: Int, place: Map<String, String>) {
        length(id, place)
        // (a TV that never says where it is: counted here. One that says 0:00 all along does not play)
        val said = Dlna.ms(place["RelTime"])
        val t = said.let { if (it > 0L || it == 0L && streamed == null) it else counted } + base
        // (three times in a row: a TV may still say the time of the place before)
        shown = t
        // (not once all of it was sent: a stream that has ended is no channel)
        past = if (server?.streamEnded == null && said > 0L && streamed?.let { it.length in 1L until t - 5_000L } == true) past + 1 else 0
        if (past >= 3) streamed?.let {
            it.endless = true
            it.length = 0L
            length = 0L
            tell(id) { length(0L) }
        }
        if (settling > 0) {
            settling--
            if (target >= 0L && abs(t - target) > 10_000L) {
                // (a TV that has just begun may say yes to the place and stay where it is: asked once more)
                if (settling == 0 && !insisted) {
                    goTo(target)
                    insisted = true
                }
                return
            }
        }
        target = -1L
        tell(id) { time(t) }
    }

    companion object {
        /** the address of this side that a device at [host] reaches (no packet is sent) */
        fun localAddress(host: InetAddress): InetAddress = DatagramSocket().use {
            it.connect(InetSocketAddress(host, 9))
            it.localAddress
        }
    }
}
