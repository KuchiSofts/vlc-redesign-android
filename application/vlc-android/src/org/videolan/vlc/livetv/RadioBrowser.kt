/*
 * VLC Redesign, Live TV: internet radio, the stations of Radio Browser by country, from the server the desktop app
 * uses too (modules/services_discovery/radio.c). A country is an entry of the catalog and its stations are read as
 * the channels of a playlist. The server is asked only for a country the user added.
 *
 * This program is free software; you can redistribute it and/or modify it under the terms of the GNU General
 * Public License as published by the Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.
 */
package org.videolan.vlc.livetv

import org.json.JSONArray
import org.json.JSONObject
import java.io.Reader
import java.util.Locale

object RadioBrowser {
    private const val STATIONS = "https://radio.videolan.org/csv/stations/bycountrycodeexact/"
    const val CATEGORY = "radio"

    // ("adult contemporary", "adult hits": kinds of music, half of the big stations)
    private val ADULT_MUSIC = Regex("\\badults?\\b", RegexOption.IGNORE_CASE)

    fun isRadio(url: String) = url.startsWith(STATIONS)

    /** An entry of the catalog for each country (shortcut: the 5,000 best liked stations of one; only the USA and
     *  Germany have more: read it in pages, as the desktop does, when someone misses one). */
    fun entries(locale: Locale = Locale.getDefault()): List<JSONObject> = Locale.getISOCountries().map { cc ->
        JSONObject().put("id", idOf(cc)).put("kind", "m3u")
            .put("name", "Radio Browser: ${Locale("", cc).getDisplayCountry(locale)}").put("description", "radio-browser.info")
            .put("url", "$STATIONS$cc?hidebroken=true&order=votes&reverse=true&limit=5000")
            .put("countries", JSONArray().put(cc)).put("categories", JSONArray().put(CATEGORY)).put("price", "free")
    }

    fun idOf(country: String) = "radio-browser-${country.lowercase(Locale.ROOT)}"

    /** (the name of a folder: nothing but an id of ours) */
    fun isId(id: String) = Regex("radio-browser-[a-z]{2}").matches(id)

    /** The source of a country, as the catalog adds it. */
    fun source(country: String): SourceConfig {
        val entry = entries().first { it.getString("id") == idOf(country) }
        return SourceConfig().apply { name = entry.getString("name"); url = entry.getString("url"); catalogId = entry.getString("id") }
    }

    /** The stations of a country, whose [address] names it. */
    fun parse(input: Reader, address: String = ""): Playlist {
        val list = Playlist()
        val names = record(input) ?: return list.apply { error = "no channels" }
        val name = names.indexOf("name"); val url = names.indexOf("url_resolved"); val given = names.indexOf("url")
        val logo = names.indexOf("favicon"); val tags = names.indexOf("tags"); val id = names.indexOf("stationuuid")
        // the country's own name says nothing of a station in its list
        val country = Locale("", address.removePrefix(STATIONS).substringBefore('?'))
        val own = setOf(country.country, country.getDisplayCountry(Locale.ENGLISH), runCatching { country.isO3Country }.getOrDefault(""),
            if (country.country == "GB") "uk" else "").map { it.lowercase(Locale.ROOT) }
        val tagsOf = ArrayList<List<String>>()
        while (true) {
            val r = record(input) ?: break
            // (the server writes "null" for what it does not know)
            fun field(i: Int) = r.getOrNull(i)?.trim()?.replace('\n', ' ')?.takeIf { it != "null" } ?: ""
            val stream = field(url).ifEmpty { field(given) }
            if (!stream.startsWith("http://", true) && !stream.startsWith("https://", true)) continue
            list.channels.add(Channel().apply {
                this.name = field(name).ifEmpty { stream.substringAfter("://").substringBefore('/') }
                tvgId = field(id); this.url = stream; this.logo = field(logo); radio = true
                adult = M3u.looksAdult(field(tags).replace(ADULT_MUSIC, ""), this.name.replace(ADULT_MUSIC, ""))
            })
            tagsOf.add(field(tags).split(',').map { it.trim() }.filter { it.isNotEmpty() && it.lowercase(Locale.ROOT) !in own }.distinct())
        }
        // (a station has many tags, most of them its own: its group is the one the most stations here share)
        val count = tagsOf.flatten().groupingBy { it }.eachCount()
        list.channels.forEachIndexed { i, c ->
            c.group = tagsOf[i].maxByOrNull { count[it] ?: 0 }?.takeIf { (count[it] ?: 0) > 1 }?.replaceFirstChar { it.titlecase(Locale.ROOT) } ?: ""
        }
        if (list.channels.isEmpty()) list.error = "no channels"
        return list
    }

    /** One record of a CSV file (RFC 4180: a quoted field may hold commas, quotes and new lines), null at the end. */
    private fun record(input: Reader): List<String>? {
        val out = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var any = false
        while (true) {
            var c = input.read()
            if (c < 0) break
            any = true
            if (quoted) {
                if (c != '"'.code) { field.append(c.toChar()); continue }
                c = input.read()
                if (c == '"'.code) { field.append('"'); continue }
                quoted = false
            }
            when (c) {
                '"'.code -> quoted = true
                ','.code -> { out.add(field.toString()); field.setLength(0) }
                '\n'.code, -1 -> { out.add(field.toString()); return out }
                '\r'.code -> {}
                else -> field.append(c.toChar())
            }
        }
        return if (any) out.apply { add(field.toString()) } else null
    }
}
