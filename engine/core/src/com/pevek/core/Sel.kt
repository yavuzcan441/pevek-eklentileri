package com.pevek.core

import org.jsoup.nodes.Element

/**
 * Seçici mini dili (docs/TARIF.md §1):
 *   ifade := alternatif ( " || " alternatif )*
 *   alternatif := [css] [@nitelik] [~~regex]
 * JS motoru (engine.js) aynı kuralları birebir uygular.
 */
object Sel {

    data class Alt(val css: String, val attr: String, val regex: Regex?)

    private val cache = HashMap<String, List<Alt>>()
    private val ATTR_RE = Regex("^[A-Za-z_][A-Za-z0-9_:-]*$")
    private val URL_ATTRS = setOf("href", "src", "data-src", "data-lazy-src", "data-original", "poster", "data-href", "data-url", "data-link", "data-video", "data-embed", "srcset", "data-srcset", "data-bg", "data-background", "data-wpfc-original-src")

    fun parse(expr: String): List<Alt> = synchronized(cache) {
        cache.getOrPut(expr) {
            expr.split(" || ").map { it.trim() }.filter { it.isNotEmpty() }.map { parseAlt(it) }
        }
    }

    private fun parseAlt(raw: String): Alt {
        var left = raw
        var regex: Regex? = null
        val r = raw.indexOf("~~")
        if (r >= 0) {
            left = raw.substring(0, r)
            regex = Regex(raw.substring(r + 2))
        }
        left = left.trim()
        var css = left
        var attr = "text"
        val at = left.lastIndexOf('@')
        if (at >= 0) {
            val cand = left.substring(at + 1).trim()
            if (ATTR_RE.matches(cand)) {
                attr = cand
                css = left.substring(0, at).trim()
            }
        }
        return Alt(css, attr, regex)
    }

    fun elements(root: Element, css: String): List<Element> =
        if (css.isBlank()) listOf(root) else runCatching { root.select(css).toList() }.getOrDefault(emptyList())

    fun first(root: Element, expr: String?, baseUrl: String): String? {
        if (expr.isNullOrBlank()) return null
        for (alt in parse(expr)) {
            for (el in elements(root, alt.css)) {
                val v = valueOf(el, alt, baseUrl)
                if (!v.isNullOrBlank()) return v
            }
        }
        return null
    }

    /** [skip] true dönen öğeler (ör. reklam kutusunun içindekiler) atlanır. */
    fun all(root: Element, expr: String?, baseUrl: String, skip: ((Element) -> Boolean)? = null): List<String> {
        if (expr.isNullOrBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        for (alt in parse(expr)) {
            for (el in elements(root, alt.css)) {
                if (skip != null && skip(el)) continue
                val v = valueOf(el, alt, baseUrl)
                if (!v.isNullOrBlank()) out += v
            }
        }
        return out.toList()
    }

    private fun valueOf(el: Element, alt: Alt, baseUrl: String): String? {
        var v = when (alt.attr) {
            "text" -> el.text().trim()
            "ownText" -> el.ownText().trim()
            "html" -> el.html()
            else -> el.attr(alt.attr).trim()
        }
        if (v.isEmpty()) return null
        if (isUrlAttr(alt.attr, v)) v = absolutize(baseUrl, v)
        val re = alt.regex ?: return v
        val m = re.find(v) ?: return null
        return (if (m.groups.size > 1) m.groups[1]?.value else m.value)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun isUrlAttr(attr: String, v: String): Boolean {
        val a = attr.lowercase()
        if (a in URL_ATTRS || a.contains("url")) return true
        if (a == "content") return v.startsWith("http") || v.startsWith("//") || v.startsWith("/")
        return false
    }

    /** Göreli adresi sayfa adresine göre mutlak yapar. */
    private val NOT_URL = Regex("^(?:mailto|tel|sms|javascript|data|blob|about|whatsapp|intent):", RegexOption.IGNORE_CASE)

    fun absolutize(base: String, raw: String): String {
        val v = raw.trim().replace("&amp;", "&")
        if (v.startsWith("http://") || v.startsWith("https://")) return v
        if (v.startsWith("//")) return "https:$v"
        if (v.startsWith("#")) return v
        // Adres olmayan şemalar siteye yapıştırılmaz
        if (NOT_URL.containsMatchIn(v)) return ""
        // JS motoruyla birebir aynı, elle yazılmış çözümleme.
        val clean = base.substringBefore('#')
        val origin = Regex("^(https?://[^/?#]+)").find(clean)?.value ?: return v
        if (v.startsWith("/")) return origin + normalizePath(v)
        if (v.startsWith("?")) return clean.substringBefore('?') + v
        val path = clean.substringBefore('?').removePrefix(origin)
        val dir = if (path.isEmpty()) "/" else path.substring(0, path.lastIndexOf('/') + 1).ifEmpty { "/" }
        return origin + normalizePath(dir + v)
    }

    private fun normalizePath(p: String): String {
        val query = p.indexOf('?').let { if (it >= 0) p.substring(it) else "" }
        val path = if (query.isEmpty()) p else p.substring(0, p.indexOf('?'))
        val out = ArrayList<String>()
        val parts = path.split('/')
        for ((i, seg) in parts.withIndex()) {
            when (seg) {
                "." -> if (i == parts.lastIndex) out += ""
                ".." -> { if (out.size > 1) out.removeAt(out.lastIndex); if (i == parts.lastIndex) out += "" }
                else -> out += seg
            }
        }
        val joined = out.joinToString("/")
        return (if (joined.startsWith("/")) joined else "/$joined") + query
    }
}
