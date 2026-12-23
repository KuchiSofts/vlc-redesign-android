package org.videolan.tools

import java.io.File
import java.net.URLDecoder

/**
 * VLC Redesign: logins and tokens stay out of the log that is saved, copied and shared (the desktop's
 * src/misc/log_secrets.c): the login of an address, the values of its query, the login in the path of a Live TV
 * address, credential and cookie headers. It goes by the shape of the text: a secret that looks like any other word
 * (a short token in the path of an address) is not seen.
 */
object LogSecrets {
    private const val END = "\\s\"'<>`"
    // where an address begins: libvlc prints it without its scheme too (location='host/.., path `host/..)
    private const val HOST = "://|location='|path `"
    private const val SECRET = "(?:password|passwd|passphrase|pwd|token|secret|api[_-]?key)[\\w-]*|(?<![a-zA-Z0-9])(?:pw|passw?|key|salt|ck)"
    private val rules = listOf(
        // (libVLC on an option of a chain: set config option: sout-http-pwd to ...)
        Regex("(?i)(set config option: [\\w-]*(?:$SECRET) to ).*") to "$1*",
        // (and a chain in its value, and as the duplicate output prints it: * adding `rtp{key=...}')
        Regex("(?i)((?:set config option: [\\w-]* to | \\* adding `).*?[\\{,]\\s*(?:$SECRET))\\s*[=\\{].*") to "$1*",
        // Authorization: ..., X-Emby-Token: ..., "AccessToken":"...", ftp-pwd=... (not BadTokenException: ...)
        Regex("(?i)(authorization|cookie|password|passwd|passphrase|pwd|token|secret|api[_-]?key)(?!\\w*(?:exception|error)\\b)([\\w-]*[\"']?\\s*:).*") to "$1$2*",
        Regex("(?i)(password|passwd|passphrase|pwd|token|secret|api[_-]?key)([\\w-]*\\s*=\\s*)(\"[^\"]*\"|'[^']*'|[^&,;$END]+)") to "$1$2*",
        // http://user:password@host, and as VLC names it without its scheme: `user:password@host/a.ts'
        Regex("://[^\\s]*@") to "://*@",
        Regex("(^|[\\s'\"`(])[^/:($END]+:[^/$END]*@(?=[\\w\\[])") to "$1*@",
        // ?username=...&password=...
        Regex("([?&][^=&$END]{1,64}=)[^&$END]+") to "$1*",
        // /live/user/password/1.ts, http://host/user/password/1
        Regex("(?i)/(live|movie|series|timeshift|hlsr?|play)/[^/$END]+/[^/$END]+/") to "/$1/*/*/",
        Regex("((?:$HOST)[^/$END]+|file='|(?:GET|HEAD) )/[^/$END]+/[^/$END]+/(\\d+(?:\\.\\w+)?)(?=[?$END]|$)") to "$1/*/*/$2",
    )
    // /pl/a1b2c3d4e5f6/list.m3u8: each part of an address that has letters and digits mixed
    private val address = Regex("(?:$HOST|file='|(?:GET|HEAD) /)[^$END]+")
    private val token = Regex("(?<=/)(?=[a-zA-Z_-]*\\d)(?=\\d*[a-zA-Z_-])(?=\\w*\\d[\\d_-]*[a-zA-Z])[\\w-]{8,}(?=/)")

    fun hide(line: String): String =
        address.replace(rules.fold(line) { text, (what, by) -> text.replace(what, by) }) { it.value.replace(token, "*") }

    /**
     * The name of a link without a title: libvlc gives all that follows its last "/", a token in its query too, the app
     * the address itself; here the name in its path, or its host.
     */
    fun nameOf(title: String?, address: String): String? {
        val start = address.indexOf("://") + 3
        if (title == null || start < 3) return title
        val tail = address.substringAfterLast('/')
        val query = address.substringAfter('?', "")
        // (its query alone too: libvlc and Java do not read every "%E9" of a name the same way)
        val made = title.startsWith(address.take(start)) || query.isNotEmpty() && (title == tail || title == decoded(tail)
                || title.substringAfter('?', "").let { it == query || it == decoded(query) })
        if (!made) return title
        val path = address.drop(start).substringBefore('?').trimEnd('/')
        return if ('/' in path) decoded(path.substringAfterLast('/')) else path.substringAfterLast('@')
    }

    private fun decoded(part: String) = try {
        URLDecoder.decode(part.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        part
    }

    // what is of the user's own files, on the device or in the home: their names may look like a token, and are none
    private val files = setOf("file", "content", "smb", "nfs", "ftp", "ftps", "sftp", "upnp")

    /** Whether an address has a login or a token in it. */
    fun isIn(address: String): Boolean {
        val scheme = address.substringBefore("://", "").lowercase()
        if (scheme !in files) return hide(address) != address
        return Regex("^[^/]*:[^/]*@").containsMatchIn(address.substringAfter("://"))
    }

    // (as JSON writes it too: "smb:\/\/user@nas")
    private val login = Regex("(://|:\\\\/\\\\/)[^/?#\\\\\"\\s]*@")
    // a password in libVLC's options: a name with "=" or "{" after it, or with its value after a space or on the next line
    private val passwordOption = Regex("(?i)(?:$SECRET)\\s*[=\\{]|(?:^|\\s)[-:\u2013\u2014][\\w:\u2013\u2014-]*(?:$SECRET)\\s")
    private val passwordNext = Regex("(?i)(?:^|\\s)[\\w:\u2013\u2014-]*(?:$SECRET)\\s*=?\\s*$")
    // http://user@host, dst=user:password@host, http://host/a?token=..., http://host/live/user/password/1, http://host/user/password/1.ts
    private val loginOption = Regex("(?i)://[^/]+@|(?:://|(?:^|[\\s=,\\{])(?://)?)[^/:,=]*:(?!//)[^@]*@|://\\S*\\?\\S*=|/(?:live|movie|series|timeshift|hlsr?|play)/[^/]+/[^/]+/|://[^/]+/[^/]+/[^/]+/\\d+(?:\\.\\w+)?(?:\\s|$)")

    /** A setting that names an address (a pinned folder), without the login in it. */
    fun withoutLogin(text: String) = text.replace(login, "$1")

    /** libVLC's options, one a line, without the lines that hold a password: where it ends in a line is not guessed. */
    fun withoutPasswords(options: String): String {
        var next = false
        return options.split(Regex("\\r?\\n")).filter {
            val named = passwordNext.containsMatchIn(it)
            val drop = next || named || passwordOption.containsMatchIn(it) || loginOption.containsMatchIn(it)
            next = named || next && it.isBlank()
            !drop
        }.joinToString("\n")
    }

    /** A log an earlier version wrote as it was, before it is sent. */
    fun textOf(file: File) = file.readLines().joinToString("\n", postfix = "\n") { hide(it) }
    fun hideIn(file: File) = file.writeText(textOf(file))
}
