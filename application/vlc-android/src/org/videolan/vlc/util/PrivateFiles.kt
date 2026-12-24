package org.videolan.vlc.util

import android.content.Context
import android.net.Uri
import android.os.Environment
import java.io.File
import java.io.IOException

const val RECORDINGS_FOLDER = "VLC Recordings"

/** The recordings' folder of the app's own, when the shared one cannot be written. */
fun ownRecordingsDir(context: Context) = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, RECORDINGS_FOLDER)

/** This address is one of the app's own files (its settings, databases, sign-ins), not a media: only the recordings are. */
fun Uri.isPrivateFile(context: Context): Boolean {
    // (a user id may come before the authority: "0@...")
    if (scheme.equals("content", true)) return authority?.substringAfterLast('@') == context.packageName + ".provider"
    return File(path ?: return false).isPrivateFile(context)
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
