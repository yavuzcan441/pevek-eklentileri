package com.pevek.core

import java.net.URLDecoder

/** Kanal listesindeki (M3U/IPTV) tek kanal. */
data class M3uChannel(
    val name: String,
    val url: String,
    val logo: String?,
    val group: String?,
    /** #EXTVLCOPT / #EXTHTTP / "url|Başlık=değer" ile gelen istek başlıkları (Referer, User-Agent…). */
    val headers: Map<String, String> = emptyMap(),
)

/**
 * M3U kanal listesi okuyucu (docs/TARIF.md, "m3u" türü). Nuvio motorundaki pevekM3u* işlevleriyle aynı mantık.
 * Kanalın adresi arama/ana sayfa öğesinde "akış#pevekh=BAŞLIKLAR" biçiminde taşınır: başlıklar adresin parçasında
 * (sunucuya gitmez) saklanır, böylece listeyi yeniden indirmeden oynatılabilir.
 */
object M3u {
    private val ATTR = Regex("([A-Za-z0-9_-]+)=\"([^\"]*)\"")
    const val HEADER_KEY = "pevekh"

    /** İçerik kanal listesi mi? (#EXTM3U ile başlar, #EXTINF satırı var, HLS etiketi yok.) */
    fun looksLikeList(text: String): Boolean {
        val t = text.trimStart().removePrefix("﻿").trimStart()
        return t.startsWith("#EXTM3U") && t.contains("#EXTINF") && !t.contains("#EXT-X-")
    }

    fun parse(text: String, base: String = ""): List<M3uChannel> {
        val out = ArrayList<M3uChannel>()
        var name: String? = null
        var logo: String? = null
        var group: String? = null
        var headers = LinkedHashMap<String, String>()
        for (raw in text.removePrefix("﻿").lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXTINF", true)) {
                val info = line.substringAfter(':', "")
                val comma = commaOutsideQuotes(info)
                val attrs = ATTR.findAll(if (comma >= 0) info.substring(0, comma) else info).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                name = (if (comma >= 0) info.substring(comma + 1) else "").trim().ifEmpty { attrs["tvg-name"]?.trim() }
                logo = attrs["tvg-logo"]?.trim()?.takeIf { it.isNotEmpty() }
                group = attrs["group-title"]?.trim()?.takeIf { it.isNotEmpty() }
                continue
            }
            if (line.startsWith("#EXTGRP:", true)) { if (group == null) group = line.substringAfter(':').trim().ifEmpty { null }; continue }
            if (line.startsWith("#EXTVLCOPT:", true)) {
                val kv = line.substringAfter(':')
                val k = kv.substringBefore('=').trim().lowercase()
                val v = kv.substringAfter('=', "").trim()
                if (v.isNotEmpty()) when (k) {
                    "http-referrer", "http-referer" -> headers["Referer"] = v
                    "http-user-agent" -> headers["User-Agent"] = v
                    "http-origin" -> headers["Origin"] = v
                    "http-cookie" -> headers["Cookie"] = v
                }
                continue
            }
            if (line.startsWith("#EXTHTTP:", true)) {
                (runCatching { MiniJson.parse(line.substringAfter(':')) }.getOrNull() as? Map<*, *>)?.forEach { (k, v) ->
                    if (k is String && v != null) headers[canonical(k)] = v.toString()
                }
                continue
            }
            if (line.startsWith("#")) continue
            if (!line.startsWith("http://", true) && !line.startsWith("https://", true)) continue
            var url = line
            // Kodi biçimi: adres|User-Agent=…&Referer=…
            val bar = line.indexOf('|')
            if (bar > 0 && line.indexOf('=', bar) > 0) {
                url = line.substring(0, bar)
                line.substring(bar + 1).split('&').forEach { p ->
                    val k = p.substringBefore('=').trim()
                    val v = p.substringAfter('=', "").trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) headers[canonical(k)] = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
                }
            }
            val label = name?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotEmpty() }
                ?: url.substringBefore('?').trimEnd('/').substringAfterLast('/').ifEmpty { "Kanal ${out.size + 1}" }
            out += M3uChannel(label, url.substringBefore('#'), logoUrl(logo, base), group, headers)
            name = null; logo = null; group = null; headers = LinkedHashMap()
        }
        return out
    }

    private fun logoUrl(v: String?, base: String): String? {
        if (v == null || v.startsWith("data:")) return null
        val u = if (base.isNotEmpty()) Sel.absolutize(base, v) else if (v.startsWith("//")) "https:$v" else v
        return u.takeIf { it.startsWith("http") }
    }

    private fun commaOutsideQuotes(s: String): Int {
        var q = false
        for ((i, c) in s.withIndex()) {
            if (c == '"') q = !q else if (c == ',' && !q) return i
        }
        return -1
    }

    private fun canonical(k: String): String = when (k.trim().lowercase()) {
        "user-agent" -> "User-Agent"
        "referer", "referrer" -> "Referer"
        "origin" -> "Origin"
        "cookie" -> "Cookie"
        else -> k.trim()
    }

    private val NORM = Regex("[^a-z0-9\\u00c0-\\u024f\\u0400-\\u04ff\\u0600-\\u06ff]+")

    /** Kanal adı karşılaştırması için: küçük harf, Türkçe harfler sadeleşir, işaretler boşluk olur. */
    fun norm(s: String): String {
        val m = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'İ' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u', 'â' to 'a', 'î' to 'i')
        return s.lowercase().map { m[it] ?: it }.joinToString("").replace(NORM, " ").trim()
    }

    /** Harf, rakam ve -_. dışındaki her bayt %XX olur (JS motoruyla birebir aynı çıktı). */
    fun pct(s: String): String {
        val sb = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            if (c in 48..57 || c in 65..90 || c in 97..122 || c == 45 || c == 95 || c == 46) sb.append(c.toChar())
            else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return sb.toString()
    }

    private fun unpct(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** Akış adresine başlıkları parça olarak ekler; başlık yoksa adres aynen kalır. */
    fun withHeaders(url: String, headers: Map<String, String>): String {
        if (headers.isEmpty()) return url
        val packed = headers.entries.joinToString("&") { pct(it.key) + "=" + pct(it.value) }
        return url + "#" + HEADER_KEY + "=" + pct(packed)
    }

    /** [withHeaders]'ın tersi: (temiz akış adresi, başlıklar). Parçadaki başka anahtarlar (pevekAd…) yok sayılır. */
    fun split(item: String): Pair<String, Map<String, String>> {
        val url = item.substringBefore('#')
        val frag = item.substringAfter('#', "")
        val packed = frag.split('&').firstOrNull { it.startsWith("$HEADER_KEY=") }?.substringAfter('=') ?: return url to emptyMap()
        val headers = LinkedHashMap<String, String>()
        unpct(packed).split('&').forEach { p ->
            val k = unpct(p.substringBefore('='))
            if (k.isNotEmpty()) headers[k] = unpct(p.substringAfter('=', ""))
        }
        return url to headers
    }
}
