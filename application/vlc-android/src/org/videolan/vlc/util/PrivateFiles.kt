package org.videolan.vlc.util

import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.File
import java.io.IOException

const val RECORDINGS_FOLDER = "VLC Recordings"

/** What the player reads from the network: these addresses never name a file of the device. */
private val NETWORK_SCHEMES = setOf("http", "https", "httplive", "icyx", "itpc", "unsv",
        "rtsp", "rtsps", "rtmp", "rtmpe", "rtmps", "rtmpt", "rtmpte", "rtmpts", "rtp", "srtp", "rtptcp",
        "udp", "udp4", "udp6", "udplite", "udpstream", "tcp", "dccp", "srt", "rist", "satip", "sap", "sdp",
        "mms", "mmsh", "mmst", "mmsu", "ftp", "ftps", "ftpes", "sftp", "ssh", "smb", "smb2", "cifs", "nfs", "upnp")

internal fun String?.isNetworkScheme() = this?.lowercase() in NETWORK_SCHEMES

/** The recordings' folder of the app's own, when the shared one cannot be written. */
fun ownRecordingsDir(context: Context) = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, RECORDINGS_FOLDER)

/** This address is one of the app's own files (its settings, databases, sign-ins), not a media: only the recordings are. */
fun Uri.isPrivateFile(context: Context): Boolean {
    // (a user id may come before the authority: "0@...")
    if (scheme.equals("content", true)) return authority?.substringAfterLast('@') == context.packageName + ".provider" && !isSharedMediaPath(encodedPath)
    // (a link's path is not a file's: a long one can't be told, and would not open)
    if (scheme.isNetworkScheme()) return false
    return File(path ?: return false).isPrivateFile(context)
}

/** This path of the app's own provider is a media of the storage (res/xml/provider_paths.xml), one its Share gives; no way out of there. */
internal fun isSharedMediaPath(encodedPath: String?): Boolean {
    val names = encodedPath.orEmpty().replace("%2e", ".", true).replace("%2f", "/", true).split('/')
    return names.size > 2 && names[0].isEmpty() && names[1] == "external_files" && ".." !in names
}

fun File.isPrivateFile(context: Context): Boolean {
    val data = context.applicationInfo.dataDir
    // (the same folder under its other names, and the one of before the first unlock)
    val own = listOf(data, "/data/data/" + context.packageName, data.replaceFirst("/user/", "/user_de/")).map { File(it) }
    return isInside(own) && !isInside(listOf(ownRecordingsDir(context)))
}

/** This file is in one of these folders, whatever the way it is written ("..", links); one that can't be told is. */
internal fun File.isInside(folders: List<File>) = try {
    val file = canonicalFile
    folders.any { file.startsWith(it) || file.startsWith(it.canonicalFile) }
} catch (e: IOException) {
    true
}
