package com.pevek.core

/**
 * Sayfadaki schema.org (JSON-LD) verisinden film/dizi bilgisi. Sitelerin çoğu bunu arama motorları için
 * koyar; seçici bulamadığında yedek kaynak olarak kullanılır. Nuvio motorundaki pevekLd ile aynı mantık.
 */
data class LdInfo(
    val title: String? = null,
    val poster: String? = null,
    val plot: String? = null,
    val year: Int? = null,
    val tags: List<String> = emptyList(),
    val actors: List<String> = emptyList(),
    val rating: Double? = null,
    val duration: Int? = null,
    val trailer: String? = null,
)

object Meta {
    private val TYPES = Regex("^(Movie|TVSeries|TVSeason|TVEpisode|Episode|VideoObject|CreativeWork|CreativeWorkSeries)$", RegexOption.IGNORE_CASE)
    private val YEAR = Regex("(19|20)\\d{2}")
    private val ISO_DUR = Regex("^P(?:\\d+D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$", RegexOption.IGNORE_CASE)
    private val NUM = Regex("\\d+(?:[.,]\\d+)?")

    /** JSON-LD betiklerinin metinlerinden ilk uygun nesneyi çıkarır. */
    fun ld(scripts: List<String>): LdInfo? {
        for (s in scripts) {
            val root = runCatching { MiniJson.parse(s.trim()) }.getOrNull() ?: continue
            val obj = find(root, 0) ?: continue
            return LdInfo(
                title = str(obj["name"]),
                poster = image(obj["image"]) ?: image(obj["thumbnailUrl"]),
                plot = str(obj["description"]),
                year = listOf("datePublished", "dateCreated", "startDate", "uploadDate").firstNotNullOfOrNull { k ->
                    str(obj[k])?.let { YEAR.find(it)?.value?.toIntOrNull() }
                },
                tags = strings(obj["genre"]).take(12),
                actors = names(obj["actor"] ?: obj["actors"]).take(20),
                rating = (obj["aggregateRating"] as? Map<*, *>)?.let { r ->
                    rating(str(r["ratingValue"]), str(r["bestRating"]))
                },
                duration = str(obj["duration"])?.let { duration(it) },
                trailer = (obj["trailer"] as? Map<*, *>)?.let { t -> str(t["embedUrl"]) ?: str(t["url"]) } ?: str(obj["trailer"]),
            )
        }
        return null
    }

    private fun find(n: Any?, depth: Int): Map<*, *>? {
        if (depth > 4) return null
        when (n) {
            is Map<*, *> -> {
                val t = n["@type"]
                val types = if (t is List<*>) t.mapNotNull { it?.toString() } else listOfNotNull(t?.toString())
                if (types.any { TYPES.matches(it) }) return n
                (n["@graph"] as? List<*>)?.forEach { c -> find(c, depth + 1)?.let { return it } }
                n["mainEntity"]?.let { c -> find(c, depth + 1)?.let { return it } }
            }
            is List<*> -> n.forEach { c -> find(c, depth + 1)?.let { return it } }
        }
        return null
    }

    private fun str(v: Any?): String? = when (v) {
        is String -> v.trim().takeIf { it.isNotEmpty() }
        is Number -> v.toString()
        else -> null
    }

    private fun strings(v: Any?): List<String> = when (v) {
        is List<*> -> v.mapNotNull { str(it) }
        else -> listOfNotNull(str(v)).flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun names(v: Any?): List<String> = when (v) {
        is List<*> -> v.flatMap { names(it) }
        is Map<*, *> -> listOfNotNull(str(v["name"]))
        else -> strings(v)
    }

    private fun image(v: Any?): String? = when (v) {
        is String -> v.takeIf { it.startsWith("http") || it.startsWith("/") }
        is Map<*, *> -> str(v["url"]) ?: str(v["contentUrl"])
        is List<*> -> v.firstNotNullOfOrNull { image(it) }
        else -> null
    }

    /** "7.8", "78" (100 üzerinden), "4,2" (5 üzerinden, best=5) → 10 üzerinden puan. */
    fun rating(value: String?, best: String? = null): Double? {
        val v = value?.let { NUM.find(it)?.value?.replace(',', '.')?.toDoubleOrNull() } ?: return null
        val b = best?.let { NUM.find(it)?.value?.replace(',', '.')?.toDoubleOrNull() }
        val r = when {
            b != null && b > 0 -> v / b * 10
            v > 10 && v <= 100 -> v / 10
            else -> v
        }
        return if (r > 0 && r <= 10) Math.round(r * 10) / 10.0 else null
    }

    /** "PT1H30M", "120 dk", "1 sa 45 dk", "95 min" → dakika. */
    fun duration(text: String): Int? {
        val t = text.trim()
        ISO_DUR.find(t)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: 0
            val mi = m.groupValues[2].toIntOrNull() ?: 0
            return (h * 60 + mi).takeIf { it > 0 }
        }
        val h = Regex("(\\d+)\\s*(?:h|sa|saat|hour|std|ساعة)", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val m = Regex("(\\d+)\\s*(?:m|dk|dak|min|мин|دقيقة)", RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)?.toIntOrNull()
        if (h > 0 || m != null) return (h * 60 + (m ?: 0)).takeIf { it in 1..900 }
        return Regex("^\\d{2,3}$").find(t)?.value?.toIntOrNull()?.takeIf { it in 10..900 }
    }

    /**
     * JSON yanıtını aranabilir HTML'e çevirir; JSON değilse null.
     * - İçinde HTML parçası olan metinler (`{"results":["<a href=…>…</a>"]}`) olduğu gibi eklenir.
     * - Adres ve ad alanı olan nesneler (`{"title":…,"url":…,"poster":…}`) karta dönüşür:
     *   `<div class="pevek-item"><a href="…" title="…">…</a><img src="…"><span class="year">…</span></div>`
     */
    fun jsonToHtml(body: String, mainUrl: String = "", itemUrl: String? = null): String? {
        val t = body.trimStart().removePrefix("\uFEFF")
        if (!(t.startsWith("{") || t.startsWith("["))) return null
        val root = runCatching { MiniJson.parse(t) }.getOrNull() ?: return null
        val sb = StringBuilder()
        fun esc(x: String) = x.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        fun str(m: Map<*, *>, keys: List<String>): String? {
            for (k in keys) {
                val v = pick(m, k)
                if (v is String && v.isNotBlank()) return v
                if (v is Number) return if (v is Double && v % 1.0 == 0.0 && !v.isInfinite()) v.toLong().toString() else v.toString()
            }
            return null
        }
        fun walk(v: Any?, depth: Int) {
            if (depth > 8) return
            when (v) {
                is String -> if (HTML_FRAG.containsMatchIn(v)) sb.append(v).append('\n')
                is List<*> -> v.forEach { walk(it, depth + 1) }
                is Map<*, *> -> {
                    val url = str(v, JSON_URL) ?: jsonItemUrl(v, mainUrl, itemUrl)
                    val title = str(v, JSON_TITLE)
                    if (url != null && title != null && !HTML_FRAG.containsMatchIn(title)) {
                        sb.append("<div class=\"pevek-item\"><a href=\"").append(esc(url)).append("\" title=\"").append(esc(title)).append("\">")
                            .append(esc(title)).append("</a>")
                        jsonPoster(v)?.let { sb.append("<img src=\"").append(esc(it)).append("\" alt=\"").append(esc(title)).append("\">") }
                        str(v, JSON_YEAR)?.let { sb.append("<span class=\"year\">").append(esc(it)).append("</span>") }
                        str(v, JSON_TYPE)?.let { sb.append("<span class=\"type\">").append(esc(it)).append("</span>") }
                        sb.append("</div>\n")
                    }
                    v.values.forEach { walk(it, depth + 1) }
                }
            }
        }
        walk(root, 0)
        return "<html><body>$sb</body></html>"
    }

    /**
     * Ayrıntı JSON'unu seçicilerle okunur HTML'e çevirir (JSON değilse null). Her nesne `<div class="anahtar" data-alan="değer">`,
     * her skaler alan `<span class="alan">değer</span>` olur; dizi öğeleri aynı anahtarlı kardeş `div`ler olur. Adres alanları
     * (`url`, `link`, `href`, `permalink`) ayrıca `<a class="alan" href>` biçiminde yazılır; resim alanları `<img src>`.
     * Örnek: `title.name` → `.title > .name@text`; bölümler `.episodes` öğeleri (`div.episodes@…`).
     */
    fun jsonToDom(body: String): String? {
        val t = body.trimStart().removePrefix("\uFEFF")
        if (!(t.startsWith("{") || t.startsWith("["))) return null
        val root = runCatching { MiniJson.parse(t) }.getOrNull() ?: return null
        val sb = StringBuilder()
        fun esc(x: String) = x.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        fun cls(k: String) = k.replace(Regex("[^A-Za-z0-9_-]"), "_")
        fun scalarText(v: Any?): String? = when (v) {
            is String -> v
            is Boolean -> v.toString()
            is Number -> if (v is Double && v % 1.0 == 0.0 && !v.isInfinite()) v.toLong().toString() else v.toString()
            else -> null
        }
        fun node(key: String, v: Any?, depth: Int) {
            if (depth > 10) return
            when (v) {
                is Map<*, *> -> {
                    sb.append("<div class=\"").append(cls(key)).append("\"")
                    for ((k, x) in v) { val tx = scalarText(x); if (k is String && tx != null && tx.length < 400) sb.append(" data-").append(cls(k).lowercase()).append("=\"").append(esc(tx)).append("\"") }
                    sb.append(">")
                    for ((k, x) in v) if (k is String) node(k, x, depth + 1)
                    sb.append("</div>\n")
                }
                is List<*> -> v.forEach { node(key, it, depth + 1) }
                else -> {
                    val tx = scalarText(v) ?: return
                    val c = cls(key)
                    when {
                        key.lowercase() in setOf("url", "link", "href", "permalink") -> sb.append("<a class=\"").append(c).append("\" href=\"").append(esc(tx)).append("\">").append(esc(tx)).append("</a>")
                        key.lowercase() in JSON_POSTER || key.lowercase().let { it.endsWith("image") || it.endsWith("poster") || it.endsWith("cover") } ->
                            sb.append("<img class=\"").append(c).append("\" src=\"").append(esc(tx)).append("\">")
                        else -> sb.append("<span class=\"").append(c).append("\">").append(esc(tx)).append("</span>")
                    }
                }
            }
        }
        node("root", root, 0)
        return "<html><body>$sb</body></html>"
    }

    /** Sayfadaki betik değişkenini (`var karsilasmalar = [ {…}, … ];`) JSON metni olarak çıkarır; yoksa null. Tek tırnaklı ve tırnaksız anahtarlar çevrilir. */
    fun scriptVarJson(page: String, name: String): String? {
        val m = Regex("(?:var|let|const|window\\.)?\\s*" + Regex.escape(name) + "\\s*=\\s*([\\[{])").find(page) ?: return null
        val open = m.groups[1]!!.range.first
        val closeCh = if (page[open] == '[') ']' else '}'
        var depth = 0
        var q = '\u0000'
        var end = -1
        var i = open
        while (i < page.length && i - open < 400000) {
            val ch = page[i]
            if (q != '\u0000') { if (ch == '\\') i++ else if (ch == q) q = '\u0000' }
            else if (ch == '"' || ch == '\'') q = ch
            else if (ch == page[open]) depth++
            else if (ch == closeCh) { depth--; if (depth == 0) { end = i; break } }
            i++
        }
        if (end < 0) return null
        val raw = page.substring(open, end + 1)
        if (runCatching { MiniJson.parse(raw) }.isSuccess) return raw
        // JS nesne değişmezi: tek tırnak → çift tırnak, tırnaksız anahtarlar, sondaki virgüller
        val fixed = raw.replace(Regex("'([^'\\\\]*)'"), "\"$1\"")
            .replace(Regex("([{,]\\s*)([A-Za-z_$][\\w$]*)\\s*:"), "$1\"$2\":")
            .replace(Regex(",\\s*([}\\]])"), "$1")
        return fixed.takeIf { runCatching { MiniJson.parse(it) }.isSuccess }
    }

    /** Adres alanı olmayan kart: `itemUrl` kalıbı ({mainUrl}, {alan}) ya da TMDB biçimi (`id` + `media_type`) → `{mainUrl}/{movie|tv}/{id}`. */
    private fun jsonItemUrl(m: Map<*, *>, mainUrl: String, itemUrl: String?): String? {
        fun scalar(k: String): String? = when (val x = pick(m, k)) {
            is String -> x.takeIf { it.isNotBlank() }
            is Number -> if (x is Double && x % 1.0 == 0.0 && !x.isInfinite()) x.toLong().toString() else x.toString()
            else -> null
        }
        val base = mainUrl.trim().trimEnd('/')
        if (!itemUrl.isNullOrBlank()) {
            var ok = true
            val out = Regex("\\{([A-Za-z_][A-Za-z0-9_]*)}").replace(itemUrl) { g ->
                val key = g.groupValues[1]
                if (key == "mainUrl") base else scalar(key) ?: run { ok = false; "" }
            }
            return out.takeIf { ok && it.startsWith("http") }
        }
        val id = scalar("id") ?: return null
        val type = scalar("media_type")?.lowercase()?.takeIf { it == "movie" || it == "tv" } ?: return null
        return if (base.isEmpty()) null else "$base/$type/$id"
    }

    /** Afiş alanı; TMDB'nin göreli `poster_path`/`backdrop_path` değerlerine görsel adresi öneki eklenir. */
    private fun jsonPoster(m: Map<*, *>): String? {
        for (k in JSON_POSTER) {
            val v = (pick(m, k) as? String)?.takeIf { it.isNotBlank() } ?: continue
            return if ((k == "poster_path" || k == "backdrop_path") && v.startsWith("/") && !v.startsWith("//")) TMDB_IMG + v else v
        }
        return null
    }

    /** Anahtar büyük/küçük harf duyarsız aranır (`URL`, `Logo`, `Mac`). */
    private fun pick(m: Map<*, *>, k: String): Any? = m[k] ?: m.entries.firstOrNull { (it.key as? String)?.equals(k, ignoreCase = true) == true }?.value

    private const val TMDB_IMG = "https://image.tmdb.org/t/p/w342"
    private val HTML_FRAG = Regex("<(a|div|li|article|img|span|ul|section)[\\s>]", RegexOption.IGNORE_CASE)
    private val JSON_URL = listOf("url", "link", "href", "permalink", "page_url", "watch_url", "iframeUrl", "embedUrl", "streamUrl")
    private val JSON_TITLE = listOf("title", "name", "baslik", "original_title", "label", "post_title", "mac", "match", "kanal", "channel")
    private val JSON_POSTER = listOf("poster", "poster_url", "image", "img", "thumbnail", "thumb", "cover", "featured_image", "poster_path", "backdrop_path", "logo", "icon")
    private val JSON_YEAR = listOf("year", "yil", "release_date", "first_air_date", "date")
    private val JSON_TYPE = listOf("type", "media_type", "tur")
}
