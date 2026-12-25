package org.videolan.vlc.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PrivateFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun insideWhateverTheSpelling() {
        val own = listOf(tmp.newFolder("app"))
        val movies = tmp.newFolder("movies")
        assertTrue(File(own[0], "files/a.json").isInside(own))
        assertTrue(own[0].isInside(own))
        assertTrue(File(movies, "../app/files/a.json").isInside(own))
        assertTrue(File(own[0], "x/../files/./a.json").isInside(own))
    }

    @Test fun outside() {
        val own = listOf(tmp.newFolder("app"))
        assertFalse(File(tmp.root, "movies/a.mkv").isInside(own))
        // a name that only begins the same, and a way out of the folder
        assertFalse(File(tmp.root, "app2/a.mkv").isInside(own))
        assertFalse(File(own[0], "../movies/a.mkv").isInside(own))
    }

    @Test fun networkLinksAreNotFiles() {
        for (s in listOf("http", "HTTPS", "rtsp", "rtmp", "rtp", "udp", "mms", "smb", "ftp", "sftp", "nfs", "upnp", "srt")) assertTrue(s, s.isNetworkScheme())
        // these may name a file of the device, and stay checked
        for (s in listOf(null, "", "file", "FILE", "content", "fd", "zip", "http/ts")) assertFalse("$s", s.isNetworkScheme())
    }

    @Test fun ofTheAppsProviderOnlyTheStorageIsOpened() {
        for (p in listOf("/external_files/emulated/0/Movies/a.mkv", "/external_files/1234-5678/a..b%20c.mkv", "/external_files/emulated/0/...mkv",
                "/external_files/emulated/0/a%252F..%252Fb.mkv", "/external_files/emulated/0/100%25.mkv")) assertTrue(p, isSharedMediaPath(p))
        for (p in listOf(null, "", "/", "/external_files", "external_files/a.mkv", "//external_files/a.mkv", "/external_files2/a.mkv",
                "/files/a.json", "/%66iles/a.json", "/files/external_files/a.mkv")) assertFalse("$p", isSharedMediaPath(p))
        for (up in listOf("..", "%2e%2e", "%2E%2E", ".%2e", "x%2F..%2Fx", "x%2f%2e%2e%2fx")) assertFalse(up, isSharedMediaPath("/external_files/$up/files/a.json"))
        assertFalse(isSharedMediaPath("/external_files/.."))
    }

    @Test fun aPathThatCannotBeReadIsNotOpened() {
        assertTrue(File("a\u0000b").isInside(listOf(tmp.root)))
    }
}
