package org.videolan.vlc.gui.video

import org.junit.Assert.assertEquals
import org.junit.Test

/** VLC Redesign: what is kept of the queue when the system closes the player */
class RdQueueToSaveTest {

    @Test
    fun shortQueueIsKeptWhole() {
        val queue = (0 until 100).toList()
        assertEquals(Pair(queue, 42), rdQueueToSave(queue, 42))
        assertEquals(Pair(emptyList<Int>(), -1), rdQueueToSave(emptyList<Int>(), -1))
    }

    @Test
    fun longQueueKeepsTheItemPlaying() {
        val queue = (0 until 5000).toList()
        assertEquals(Pair(listOf(4321), 0), rdQueueToSave(queue, 4321))
        assertEquals(Pair(listOf(0), 0), rdQueueToSave(queue, -1))
        assertEquals(Pair(listOf(4999), 0), rdQueueToSave(queue, 5000))
    }
}
