/*
 * VLC Redesign: the files of a folder by size or by date, both ways.
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.util

import org.junit.Assert.assertEquals
import org.junit.Test

class FileValueOrderTest {
    private class F(val name: String, val value: Long, val folder: Boolean = false)
    private val files = listOf(F("b", 5_000_000_000), F("a", 7), F("d", 7), F("c", 20), F("z", 1, true), F("y", 2, true))
    private fun by(desc: Boolean, foldersToo: Boolean) =
            files.sortedWith(fileValueOrder(desc, foldersToo, { it.folder }, { it.value }, compareBy { it.name })).joinToString("") { it.name }

    @Test
    fun sizeKeepsTheFoldersByName() {
        assertEquals("yzadcb", by(desc = false, foldersToo = false))
        assertEquals("yzbcad", by(desc = true, foldersToo = false))
    }

    @Test
    fun dateOrdersTheFoldersToo() {
        assertEquals("zyadcb", by(desc = false, foldersToo = true))
        assertEquals("yzbcad", by(desc = true, foldersToo = true))
    }
}
