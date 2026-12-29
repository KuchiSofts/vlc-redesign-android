/*
 * VLC Redesign, casting to DLNA TVs: finds them on the local network (SSDP), while something that casts shows
 * (RendererDelegate starts and closes it).
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.cast

import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * [found] and [lost] (the id) come from threads of its own. [extra]: descriptions to read without a search (tests:
 * an emulator has no multicast).
 */
class DlnaSearch(private val extra: () -> List<URI>, private val found: (DlnaDevice) -> Unit, private val lost: (String) -> Unit) : Closeable {

    @Volatile private var closed = false
    private val readers = Executors.newFixedThreadPool(2) { Thread(it, "DlnaDescription").apply { isDaemon = true } }

    /** the description read last from an address, when that was, and the device it gave */
    private class Known(val since: Long) {
        @Volatile var id: String? = null
        @Volatile var heard = since
    }
    private val known = ConcurrentHashMap<URI, Known>()

    init {
        thread(name = "DlnaSearch", isDaemon = true) { run() }
    }

    override fun close() {
        closed = true
        readers.shutdownNow()
    }

    private fun now() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

    private fun run() {
        var places = places()
        var sockets = open(places)
        try {
            var next = 0L
            var sent = 0
            val packet = DatagramPacket(ByteArray(4096), 4096)
            while (!closed) {
                if (sent == 0 || now() >= next) {
                    // (another network since: Wi-Fi joined, or another one)
                    val here = places()
                    if (here != places) {
                        sockets.forEach { it.close() }
                        places = here
                        sockets = open(here)
                        sent = 0
                    }
                    sockets.forEach { search(it) }
                    extra().forEach { heard(it) }
                    // (three times at first: datagrams get lost; then now and then, for a TV switched on later)
                    next = now() + if (++sent < 3) 1000L else AGAIN
                    forget()
                }
                if (sockets.isEmpty()) Thread.sleep(200L)
                for (socket in sockets) try {
                    packet.length = packet.data.size
                    socket.receive(packet)
                    val sender = packet.address.hostAddress ?: continue
                    Dlna.locationOf(String(packet.data, 0, packet.length, Charsets.UTF_8), sender)?.let { heard(it) }
                } catch (_: SocketTimeoutException) {
                } catch (_: IOException) {
                    // (the network went: the next round looks at the networks again)
                    Thread.sleep(200L)
                }
            }
        } finally {
            sockets.forEach { it.close() }
        }
    }

    /** the addresses of this side on the local networks */
    private fun places(): Set<InetAddress> = try {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && it.supportsMulticast() }
                .flatMap { it.inetAddresses.toList() }.filter { it is Inet4Address && (it.isSiteLocalAddress || it.isLinkLocalAddress) }.toSet()
    } catch (e: IOException) {
        emptySet()
    }

    /** one socket for each: an answer comes back to the one that asked */
    private fun open(places: Set<InetAddress>): List<DatagramSocket> = places.mapNotNull { address ->
        try { DatagramSocket(InetSocketAddress(address, 0)).apply { soTimeout = 200 } } catch (e: IOException) { null }
    }

    private fun search(socket: DatagramSocket) {
        try {
            socket.send(DatagramPacket(Dlna.search, Dlna.search.size, InetAddress.getByName(Dlna.GROUP), Dlna.PORT))
        } catch (_: IOException) {
        }
    }

    private fun heard(location: URI) {
        val time = now()
        val old = known[location]
        if (old != null) {
            old.heard = time
            // (one whose description could not be read is asked again after a while)
            if (old.id != null || time - old.since < AGAIN) return
        }
        // (one device must not fill the list)
        if (old == null && (known.size >= MAX_DEVICES || known.keys.count { it.host == location.host } >= MAX_OF_ONE)) return
        val entry = Known(time)
        known[location] = entry
        try {
            readers.execute {
                val device = try { Dlna.device(Dlna.http(location), location) } catch (e: Exception) { null } catch (e: StackOverflowError) { null }
                if (device != null && !closed) {
                    entry.id = device.id
                    found(device)
                }
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    /** those that have not answered for a while */
    private fun forget() {
        val time = now()
        for ((location, entry) in known) if (time - entry.heard > GONE) {
            known.remove(location)
            val id = entry.id ?: continue
            if (!closed && known.values.none { it.id == id }) lost(id)
        }
    }

    companion object {
        private const val AGAIN = 10_000L
        private const val GONE = 45_000L
        private const val MAX_DEVICES = 32
        private const val MAX_OF_ONE = 3
    }
}
