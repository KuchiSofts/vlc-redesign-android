/*
 * VLC Redesign, casting to DLNA TVs (the desktop's dlna output): how a TV is found, read and told what to do.
 * No Android here, so that all of it runs in plain tests.
 *
 * Everything a device sends is a stranger's text: addresses only on the device that answered, plain http, no
 * redirects, answers of a limited size and time, no document types in the XML.
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.cast

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

class DlnaService(val type: String, val control: URI)

/** a TV or a speaker that plays an address it is given (a UPnP MediaRenderer) */
class DlnaDevice(val id: String, val name: String, val host: String, val video: Boolean,
                 val transport: DlnaService, val rendering: DlnaService?, val connection: DlnaService?)

/** the device answered a command with an error of its own ([code]: UPnP's, or HTTP's) */
class DlnaRefusal(val code: Int, message: String) : IOException(message)

object Dlna {
    private const val RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:"
    private const val MAX_ANSWER = 256 * 1024
    private const val MAX_HEADERS = 16 * 1024
    /** the marks of an answer's XML: Android's reader goes one call deeper for each element inside another */
    private const val MAX_MARKS = 2000
    private const val TIMEOUT = 5000
    /** the whole answer, however slowly it comes */
    private const val DEADLINE = 6000L
    /** (a TV may read the file before it answers these) */
    private const val DEADLINE_OPENING = 20000L

    const val GROUP = "239.255.255.250"
    const val PORT = 1900

    val search: ByteArray = ("M-SEARCH * HTTP/1.1\r\nHOST: $GROUP:$PORT\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
            "ST: ${RENDERER}1\r\n\r\n").toByteArray(Charsets.US_ASCII)

    /** where the device that answered a search describes itself: on [sender] itself, or nowhere */
    fun locationOf(answer: String, sender: String): URI? {
        val lines = answer.split("\r\n", "\n")
        if (!lines.first().startsWith("HTTP/1.") || !lines.first().contains(" 200")) return null
        val value = lines.firstOrNull { it.startsWith("LOCATION:", true) }?.substringAfter(':')?.trim() ?: return null
        return address(value)?.takeIf { it.host == sender }
    }

    private fun address(text: String): URI? = try {
        URI(text).takeIf { it.scheme.equals("http", true) && !it.host.isNullOrEmpty() && it.userInfo == null && (it.port == -1 || it.port in 1..65535) }
    } catch (e: Exception) {
        null
    }

    /** reads the description of a device at [location]; null when it is no renderer we can drive */
    fun device(xml: String, location: URI): DlnaDevice? {
        val root = parse(xml) ?: return null
        val device = root.all("device").firstOrNull { it.text("deviceType").startsWith(RENDERER) } ?: return null
        val base = root.text("URLBase").let { if (it.isEmpty()) null else address(it) }?.takeIf { it.host == location.host } ?: location
        val services = device.child("serviceList")?.children("service").orEmpty().mapNotNull { s ->
            val control = try { address(base.resolve(s.text("controlURL")).toString()) } catch (e: Exception) { null }
            // (a control address on another machine is not the device's)
            // (its type goes into headers and commands as it is)
            val type = s.text("serviceType").takeIf { it.matches(Regex("urn:schemas-upnp-org:service:[A-Za-z]{1,40}:\\d{1,3}")) }
            if (control == null || control.host != location.host || type == null) null else DlnaService(type, control)
        }
        fun service(name: String) = services.firstOrNull { it.type.startsWith("urn:schemas-upnp-org:service:$name:") }
        val name = plain(device.text("friendlyName")).ifEmpty { return null }
        return DlnaDevice(device.text("UDN").ifEmpty { location.toString() }.take(200), name, location.host, true,
                service("AVTransport") ?: return null, service("RenderingControl"), service("ConnectionManager"))
    }

    /** a name for one row of a list: no line breaks, no marks that turn the text around */
    private fun plain(text: String) = text.filterNot {
        it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
    }.trim().take(80)

    /** (a device's own encoding declaration is not followed: the text is read as UTF-8 before) */
    fun parse(xml: String): Element? {
        if (xml.contains("<!DOCTYPE", true) || xml.contains("<!ENTITY", true) || xml.count { it == '<' } > MAX_MARKS) return null
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            factory.newDocumentBuilder().apply { setErrorHandler(null) }
                    .parse(InputSource(StringReader(xml.trimStart('\uFEFF', ' ', '\r', '\n', '\t')))).documentElement
        } catch (e: Exception) {
            null
        }
    }

    private val Node.tag: String get() = localName ?: nodeName.substringAfter(':')
    private fun Element.children(name: String): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tag == name }
    private fun Element.child(name: String) = children(name).firstOrNull()
    private fun Element.text(name: String) = child(name)?.textContent?.trim().orEmpty()
    private fun Element.all(name: String): List<Element> = getElementsByTagNameNS("*", name).let { l -> (0 until l.length).map { l.item(it) as Element } }

    fun escape(text: String) = buildString {
        for (c in text) when {
            c == '&' -> append("&amp;")
            c == '<' -> append("&lt;")
            c == '>' -> append("&gt;")
            c == '"' -> append("&quot;")
            c < ' ' || c == '\uFFFE' || c == '\uFFFF' -> append(' ')
            else -> append(c)
        }
    }

    /** the body of a command */
    fun envelope(type: String, action: String, args: List<Pair<String, String>>) =
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                    "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
                    "<s:Body><u:$action xmlns:u=\"$type\">" +
                    args.joinToString("") { (name, value) -> "<$name>${escape(value)}</$name>" } +
                    "</u:$action></s:Body></s:Envelope>"

    /** tells [service] to do [action]: what it answered, by name. Throws [DlnaRefusal], or IOException when it is not there */
    fun call(service: DlnaService, action: String, vararg args: Pair<String, String>): Map<String, String> {
        val instance = if (service.type.contains(":ConnectionManager:")) emptyList() else listOf("InstanceID" to "0")
        val answer = http(service.control, envelope(service.type, action, instance + args),
                "\"${service.type}#$action\"", if (action == "SetAVTransportURI" || action == "Play") DEADLINE_OPENING else DEADLINE)
        val root = parse(answer) ?: throw IOException("unreadable answer to $action")
        return root.all("${action}Response").firstOrNull()?.let { r ->
            (0 until r.childNodes.length).mapNotNull { r.childNodes.item(it) as? Element }.associate { it.tag to it.textContent.trim() }
        } ?: emptyMap()
    }

    /**
     * GET (or POST of [body]) at a device's address, at most [limit] ms for all of it. A client of its own: Android's
     * bounds neither the time nor the size of an answer's headers, and tells every device the phone's model.
     */
    fun http(address: URI, body: String? = null, action: String? = null, limit: Long = DEADLINE): String = Socket(Proxy.NO_PROXY).use { socket ->
        val until = System.nanoTime() + limit * 1_000_000L
        val port = if (address.port < 0) 80 else address.port
        socket.connect(InetSocketAddress(address.host, port), TIMEOUT)
        val bytes = body?.toByteArray(Charsets.UTF_8)
        val at = URI(address.toASCIIString())
        val head = "${if (bytes == null) "GET" else "POST"} ${at.rawPath.orEmpty().ifEmpty { "/" }}${at.rawQuery?.let { "?$it" }.orEmpty()} HTTP/1.1\r\n" +
                "Host: ${address.host}:$port\r\nUser-Agent: VLC UPnP/1.0\r\nConnection: close\r\n" +
                (if (bytes == null) "" else "Content-Type: text/xml; charset=\"utf-8\"\r\nSOAPACTION: $action\r\nContent-Length: ${bytes.size}\r\n") + "\r\n"
        socket.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII) + (bytes ?: ByteArray(0)))
            flush()
        }
        val input = socket.getInputStream()
        val buffer = ByteArray(8192)
        var have = 0
        var next = 0
        /** the next byte; -1 at the end */
        fun byte(): Int {
            if (next == have) {
                val left = (until - System.nanoTime()) / 1_000_000L
                if (left <= 0L) throw IOException("answer too slow")
                socket.soTimeout = left.toInt()
                have = input.read(buffer)
                next = 0
                if (have <= 0) {
                    have = 0
                    return -1
                }
            }
            return buffer[next++].toInt() and 0xff
        }
        var headers = 0
        fun line(): String {
            val text = StringBuilder()
            while (true) {
                val c = byte()
                if (c < 0) throw IOException("answer cut short")
                if (++headers > MAX_HEADERS) throw IOException("headers too long")
                if (c == '\n'.code) return text.toString().trimEnd('\r')
                text.append(c.toChar())
            }
        }
        val status = line()
        val code = Regex("HTTP/1\\.\\d (\\d{3})(?: .*)?").matchEntire(status)?.groupValues?.get(1)?.toInt() ?: throw IOException("no HTTP answer")
        var size = Long.MAX_VALUE
        var chunked = false
        while (true) {
            val header = line().ifEmpty { break }
            val value = header.substringAfter(':', "").trim()
            when (header.substringBefore(':').trim().lowercase(Locale.ROOT)) {
                "content-length" -> size = value.toLongOrNull()?.takeIf { it >= 0L } ?: throw IOException("bad length")
                "transfer-encoding" -> chunked = value.equals("chunked", true)
            }
        }
        val out = ByteArrayOutputStream()
        fun take(count: Long, whole: Boolean) {
            var left = count
            while (left-- > 0L) {
                val c = byte()
                if (c < 0) if (whole) throw IOException("answer cut short") else return
                if (out.size() >= MAX_ANSWER) throw IOException("answer too large")
                out.write(c)
            }
        }
        if (!chunked) take(size, size != Long.MAX_VALUE)
        else while (true) {
            headers = 0
            val part = line().substringBefore(';').trim().toLongOrNull(16)?.takeIf { it >= 0L } ?: throw IOException("bad chunk")
            if (part == 0L) break
            take(part, true)
            line()
        }
        val text = String(out.toByteArray(), Charsets.UTF_8)
        if (code == 200) return text
        val upnp = parse(text)?.all("errorCode")?.firstOrNull()?.textContent?.trim()?.toIntOrNull()
        throw DlnaRefusal(upnp ?: code, "answer $code${if (upnp != null) ", error $upnp" else ""}")
    }

    /** milliseconds as the time of a command (H:MM:SS, whole seconds: what every TV reads) */
    fun time(ms: Long): String = (ms.coerceAtLeast(0L) / 1000L).let { String.format(Locale.ROOT, "%d:%02d:%02d", it / 3600, it / 60 % 60, it % 60) }

    /** the time a device gives (H+:MM:SS[.F+]) in milliseconds; -1 when it gives none ("NOT_IMPLEMENTED") */
    fun ms(text: String?): Long {
        val m = Regex("(\\d{1,4}):(\\d{1,2}):(\\d{1,2})(?:\\.(\\d{1,9})(?:/\\d+)?)?").matchEntire(text?.trim() ?: return -1L) ?: return -1L
        val (h, min, s, f) = m.destructured
        return (h.toLong() * 3600 + min.toLong() * 60 + s.toLong()) * 1000 + (if (f.isEmpty()) 0L else f.padEnd(3, '0').take(3).toLong())
    }

    /** the kinds a file may be announced as, by its name: the first is the common one; none for a name that does not say */
    fun kinds(name: String): List<String> = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "mp4", "m4v" -> listOf("video/mp4")
        "mkv" -> listOf("video/x-matroska", "video/x-mkv", "video/mkv")
        "webm" -> listOf("video/webm")
        "avi", "divx" -> listOf("video/x-msvideo", "video/avi", "video/x-divx")
        "mov" -> listOf("video/quicktime", "video/mp4")
        "ts", "m2ts", "mts" -> listOf("video/mp2t", "video/mpeg", "video/vnd.dlna.mpeg-tts")
        "mpg", "mpeg", "vob" -> listOf("video/mpeg")
        "wmv" -> listOf("video/x-ms-wmv")
        "flv" -> listOf("video/x-flv")
        "3gp" -> listOf("video/3gpp")
        "mp3" -> listOf("audio/mpeg", "audio/mp3")
        "m4a" -> listOf("audio/mp4", "audio/x-m4a")
        "aac" -> listOf("audio/aac", "audio/x-aac")
        "flac" -> listOf("audio/flac", "audio/x-flac")
        "ogg", "oga", "opus" -> listOf("audio/ogg", "application/ogg")
        "wav" -> listOf("audio/wav", "audio/x-wav")
        "wma" -> listOf("audio/x-ms-wma")
        else -> emptyList()
    }

    /** the kind of [kinds] that the device lists ([sink]: its GetProtocolInfo), else the common one */
    fun kind(kinds: List<String>, sink: String?): String {
        val listed = sink.orEmpty().split(',').map { it.trim().split(':') }.filter { it.size >= 3 }.map { it[2].lowercase(Locale.ROOT) }.toSet()
        return kinds.firstOrNull { it in listed } ?: kinds.first()
    }

    /** byte ranges, not converted, streaming with a connection that may stall (DLNA 1.5) */
    const val FEATURES = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

    /** the same for a stream: no ranges */
    const val FEATURES_STREAM = "DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

    /** what a stream made here is announced as: the desktop's names for MPEG-TS, the common one first */
    val STREAM_KINDS = listOf("video/mpeg", "video/vnd.dlna.mpeg-tts", "video/mp2t")

    /** what the device is told about the media ([size] below 0: a stream) */
    fun metadata(address: String, title: String, kind: String, size: Long, length: Long): String {
        val type = when {
            kind.startsWith("audio/") || kind == "application/ogg" -> "object.item.audioItem.musicTrack"
            else -> "object.item.videoItem"
        }
        val duration = if (length > 0L) " duration=\"${time(length)}\"" else ""
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
                "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
                "<dc:title>${escape(title)}</dc:title><upnp:class>$type</upnp:class>" +
                "<res protocolInfo=\"http-get:*:$kind:${if (size < 0L) FEATURES_STREAM else FEATURES}\"${if (size < 0L) "" else " size=\"$size\""}$duration>${escape(address)}</res></item></DIDL-Lite>"
    }
}
