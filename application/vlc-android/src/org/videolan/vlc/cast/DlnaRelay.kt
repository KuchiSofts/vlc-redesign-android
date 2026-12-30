/*
 * VLC Redesign, casting to DLNA TVs: a network address (a Live TV channel, a film on a share) as a stream for the TV.
 *
 * libvlc reads the address here, with its options (user agent, referrer) and its sign-in, puts sound and picture as
 * they are into MPEG-TS and writes that into a pipe; the TV gets the pipe's bytes from DlnaFileServer. So the address
 * never leaves the phone, nothing is converted, and an HLS channel plays on a TV that knows no HLS.
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.cast

import android.net.Uri
import android.os.ParcelFileDescriptor
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.ILibVLC
import java.io.IOException
import java.io.InputStream

/** [from]: where it starts (ms); [length]: told its length, if it has one; [failed]: it can't be read. Both on the main thread */
class DlnaRelay(private val libvlc: ILibVLC, private val uri: Uri, private val options: List<String>, private val from: Long,
                private val length: (Long) -> Unit, private val failed: () -> Unit) : DlnaFileServer.Source {

    override val size = -1L

    @Volatile private var player: MediaPlayer? = null
    /** this side's copy of the end libvlc writes to: open until libvlc is through with it (it takes a copy as it starts) */
    private var into: ParcelFileDescriptor? = null
    private var closed = false

    /** (the reader before has lost its connection by now, or is about to: libvlc never waits for it, see [end]) */
    @Synchronized
    override fun open(from: Long): InputStream {
        end()
        if (closed) throw IOException("the cast is over")
        val (read, write) = ParcelFileDescriptor.createPipe()
        into = write
        try {
            val media = Media(libvlc, uri)
            options.forEach { media.addOption(it) }
            if (this.from >= 1000L) media.addOption(":start-time=${this.from / 1000L}")
            // (one picture and one sound: a TV takes the first it finds. No output kept from the one before)
            listOf(":no-sout-all", ":no-sout-spu", ":no-sout-keep", ":sout=#standard{access=fd,mux=ts,dst=${write.fd}}").forEach { media.addOption(it) }
            val p = MediaPlayer(libvlc)
            player = p
            p.media = media
            media.release()
            p.setEventListener { event ->
                when (event.type) {
                    MediaPlayer.Event.LengthChanged -> if (event.lengthChanged > 0L) length(event.lengthChanged)
                    // (the TV plays what it has, and then finds the end)
                    MediaPlayer.Event.EndReached -> over(p, write)
                    MediaPlayer.Event.EncounteredError -> if (over(p, write)) failed()
                }
            }
            p.play()
        } catch (e: Exception) {
            read.close()
            end()
            throw IOException("no stream", e)
        }
        return ParcelFileDescriptor.AutoCloseInputStream(read)
    }

    /** libvlc is through: the pipe ends for its reader. False when it was stopped here (the main thread: it never waits for [end]) */
    private fun over(p: MediaPlayer, write: ParcelFileDescriptor): Boolean {
        write.close()
        return p === player
    }

    /**
     * (libvlc's stop waits for its thread, which may wait for room in the pipe. The server closes the reader's
     * connection first, always: the reader takes what is there, fails to give it on and closes its end, and libvlc's
     * write ends with it)
     */
    private fun end() {
        player?.let {
            player = null
            it.setEventListener(null)
            it.stop()
            it.release()
        }
        into?.close()
        into = null
    }

    @Synchronized
    override fun close() {
        closed = true
        end()
    }
}
