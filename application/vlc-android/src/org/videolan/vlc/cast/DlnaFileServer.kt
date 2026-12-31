/*
 * VLC Redesign, casting to DLNA TVs: gives ONE media to ONE device while it casts.
 *
 * A device plays an address, so the phone has to serve the file. Only the media of the cast is served, on a path
 * nobody can guess, on the address the device reaches the phone at, to the device's address alone, and only until
 * the cast ends. It has nothing to do with the remote access server and shares nothing with it.
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.cast

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

class DlnaFileServer(private val source: Source, private val kind: String, extension: String, address: InetAddress,
                     port: Int = 0, private val allowed: (InetAddress) -> Boolean) : Closeable {

    /**
     * the file: its size, and its bytes from a place on. A [size] below 0 is a stream (a channel, [DlnaRelay]): it has
     * no places, each [open] begins it again, and the one before is over by then
     */
    interface Source {
        val size: Long
        fun open(from: Long): InputStream
        fun close() {}
    }

    /** the file's path: 128 random bits, and its extension (some TVs look at it) */
    val path: String = "/" + ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) } +
            extension.filter { it in 'a'..'z' || it in '0'..'9' }.take(5).let { if (it.isEmpty()) "" else ".$it" }

    private val server = ServerSocket(port, 8, address)
    val port: Int get() = server.localPort

    /** a stream's last byte was sent, and its connection waits for [endStream] */
    @Volatile var streamEnded: Socket? = null
        private set

    /** the TV has shown what it was sent: the stream's connection closes, which is the end to the TV */
    fun endStream() {
        streamEnded?.let { close(it) }
    }

    /** the connections open, the oldest first */
    private val open = LinkedHashSet<Socket>()

    init {
        thread(name = "DlnaFileServer", isDaemon = true) {
            while (true) {
                val socket = try { server.accept() } catch (e: IOException) {
                    if (server.isClosed) break
                    // (no descriptor free for a moment: the device's next seek still needs an answer)
                    Thread.sleep(200L)
                    continue
                }
                if (!allowed(socket.inetAddress) || !add(socket)) {
                    close(socket)
                    continue
                }
                thread(name = "DlnaFile", isDaemon = true) {
                    try {
                        answer(socket)
                    } catch (e: Exception) {
                        // (the device closed it: its usual way to stop or to seek; or the file went away)
                    } finally {
                        synchronized(open) { open.remove(socket) }
                        close(socket)
                    }
                }
            }
        }
    }

    /** (a TV that leaves connections behind as it seeks: the oldest one ends) */
    private fun add(socket: Socket): Boolean = synchronized(open) {
        if (server.isClosed) return false
        if (open.size >= MAX_CONNECTIONS) open.first().let { open.remove(it); close(it) }
        open.add(socket)
    }

    private fun close(socket: Socket) {
        try { socket.close() } catch (_: IOException) {}
    }

    override fun close() {
        try { server.close() } catch (_: IOException) {}
        synchronized(open) {
            open.forEach { close(it) }
            open.clear()
        }
        // (after the connections: what still waits for one of them would hold it)
        source.close()
    }

    /** ([close] never waits for it: it ends the connections, and whoever holds this goes on) */
    private val streaming = Any()

    /** a stream goes to one connection: the ones before [socket] end */
    private fun only(socket: Socket) = synchronized(open) {
        open.filter { it !== socket }.forEach { open.remove(it); close(it) }
    }

    private fun answer(socket: Socket) {
        socket.soTimeout = 10000
        val head = head(socket.getInputStream()) ?: return
        val lines = head.split("\r\n")
        val request = lines.first().split(' ')
        val out = socket.getOutputStream()
        fun send(status: String, vararg headers: String) =
                out.write(("HTTP/1.1 $status\r\n" + headers.joinToString("") { "$it\r\n" } + "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
        if (request.size != 3 || request[1] != path) return send("404 Not Found", "Content-Length: 0")
        if (request[0] != "GET" && request[0] != "HEAD") return send("405 Method Not Allowed", "Allow: GET, HEAD", "Content-Length: 0")

        val size = source.size
        if (size < 0L) {
            // (as the desktop's output gives it: no length, no ranges, over when the connection is)
            // (one at a time: of two requests, the one that came later stays)
            val input = if (request[0] == "GET") synchronized(streaming) {
                if (socket.isClosed) return
                only(socket)
                source.open(0L)
            } else null
            input.use {
                out.write(("HTTP/1.0 200 OK\r\nContent-Type: $kind\r\nCache-Control: no-cache\r\ntransferMode.dlna.org: Streaming\r\n" +
                        "contentFeatures.dlna.org: ${Dlna.FEATURES_STREAM}\r\n\r\n").toByteArray(Charsets.US_ASCII))
                it?.copyTo(out, 65536)
            }
            // (a stream that came to its end, and a TV takes a film's last minute in a second: a Samsung UE55MU8000
            // shows 4 s more once the connection closes and drops the rest. It stays open until the TV is through,
            // see [endStream]; a TV that closes first ends it too)
            if (input != null) try {
                out.flush()
                socket.soTimeout = 0
                streamEnded = socket
                socket.getInputStream().read()
            } finally {
                if (streamEnded === socket) streamEnded = null
            }
            return
        }
        val asked = lines.firstOrNull { it.startsWith("Range:", true) }?.substringAfter(':')?.trim()
        val range = range(asked, size)
        if (range != null && range.isEmpty()) return send("416 Range Not Satisfiable", "Content-Range: bytes */$size", "Content-Length: 0")
        val first = range?.first ?: 0L
        val count = if (range != null) range.last - range.first + 1 else size
        send(if (range != null) "206 Partial Content" else "200 OK",
                *(if (range != null) arrayOf("Content-Range: bytes $first-${range.last}/$size") else emptyArray()),
                "Content-Type: $kind", "Content-Length: $count", "Accept-Ranges: bytes",
                "transferMode.dlna.org: Streaming", "contentFeatures.dlna.org: ${Dlna.FEATURES}")
        if (request[0] == "HEAD") return
        source.open(first).use { input ->
            val buffer = ByteArray(65536)
            var left = count
            while (left > 0L) {
                val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                if (n < 0) return
                out.write(buffer, 0, n)
                left -= n
            }
        }
    }

    /** the request up to its empty line; null when it is too long or never ends */
    private fun head(input: InputStream): String? {
        val until = System.nanoTime() + 10_000_000_000L
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n")) {
            val c = input.read()
            if (c < 0 || text.length >= 8192 || System.nanoTime() > until) return null
            text.append(c.toChar())
        }
        return text.toString()
    }

    companion object {
        private const val MAX_CONNECTIONS = 8

        /** "bytes=a-b", "bytes=a-", "bytes=-n" of a file of [size] bytes; empty when it is not in the file; null (the whole file) for anything else */
        fun range(asked: String?, size: Long): LongRange? {
            val m = Regex("bytes=(\\d{0,18})-(\\d{0,18})").matchEntire(asked ?: return null) ?: return null
            val (a, b) = m.destructured
            if (a.isNotEmpty() && b.isNotEmpty() && b.toLong() < a.toLong()) return null
            return when {
                a.isNotEmpty() -> a.toLong()..(if (b.isEmpty()) size - 1 else minOf(b.toLong(), size - 1))
                b.isNotEmpty() -> maxOf(0L, size - b.toLong())..size - 1
                else -> null
            }
        }
    }
}
