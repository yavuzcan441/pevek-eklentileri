package com.pevek.core

import org.jsoup.nodes.Element

/**
 * Reklam ayıklama ve kart/fragman yardımcıları. Nuvio motorundaki (engine.js) pevekAd* işlevleriyle
 * aynı kurallar ve aynı düzenli ifadeler kullanılır; birini değiştirirseniz ötekini de değiştirin.
 */
object Ads {

    // ---------------- akış ve oynatıcı adayları ----------------

    /** Reklam ağları: bu adreslere giden oynatıcı/akış adayı her zaman atılır. */
    private val NETWORK = Regex(
        "(doubleclick|googlesyndication|googleadservices|imasdk|adsterra|propellerads|propellerclick|popads|popcash|exoclick|exosrv|juicyads|a-ads\\.|ad-maven|admaven|adcash|clickadu|hilltopads|monetag|richads|trafficjunky|trafficstars|adnxs|adform\\.|adsystem|taboola|outbrain|mgid\\.com|revcontent|onclickads|adservice|adserver|adsrvr|criteo|pubmatic|rubiconproject|openx\\.net|smartadserver|amazon-adsystem)",
        RegexOption.IGNORE_CASE,
    )

    /** Yol ipuçları: VAST/VMAP, ön gösterim, /ads/, "reklam"… Akış adayı şüpheli sayılır, oynatıcı adayı atılır. */
    private val HINT = Regex(
        "(^|[/._?=&-])(vast|vmap)[0-9]*([/._?=&-]|$)|preroll|pre-roll|midroll|postroll|/ads?/|[/._-]ads?[._-]|[/._?=&-]ad[0-9]*\\.(mp4|m3u8|xml)|reklam|/banners?/|sponsor|/advert",
        RegexOption.IGNORE_CASE,
    )

    /** Kesin reklam ağı adresi mi? */
    fun isNetwork(u: String) = NETWORK.containsMatchIn(u)

    /** Adın/yolun reklamı andırdığı akış adayı (şüpheli): birden çok aday varsa sona atılır, tek başınaysa verilmez. */
    fun isHint(u: String) = HINT.containsMatchIn(u)

    /** VAST/VMAP reklam yanıtı (XML): akış değildir. */
    fun isVast(head: String): Boolean {
        val h = head.take(600).trimStart().removePrefix("﻿")
        return Regex("^(<\\?xml[^>]*>\\s*)?<(vmap:)?(VAST|VMAP)\\b", RegexOption.IGNORE_CASE).containsMatchIn(h)
    }

    /** Reklam boyutlu (300x250, 728x90…) ya da reklam adlı oynatıcı çerçevesi mi? */
    fun isAdFrame(w: String, h: String, idClassName: String): Boolean {
        val wi = w.trim().removeSuffix("px").toIntOrNull()
        val hi = h.trim().removeSuffix("px").toIntOrNull()
        if (wi != null && hi != null && isBannerSize(wi, hi)) return true
        return FRAME_NAME.containsMatchIn(idClassName)
    }

    private val FRAME_NAME = Regex("(^|[\\s_-])(ads?|adv|advert|advertisement|banner|reklam|sponsor)([\\s_-]|$)", RegexOption.IGNORE_CASE)

    private val BANNER_SIZES = setOf(
        728 to 90, 300 to 250, 468 to 60, 320 to 50, 320 to 100, 970 to 90, 970 to 250, 160 to 600, 300 to 600,
        336 to 280, 120 to 600, 234 to 60, 250 to 250, 300 to 100,
    )

    fun isBannerSize(w: Int, h: Int): Boolean = (w to h) in BANNER_SIZES || (h > 0 && w >= 300 && w >= 4 * h)

    // ---------------- fragman ----------------

    private val YT_ID = Regex("(?:youtube(?:-nocookie)?\\.com/(?:embed/|watch\\?v=|shorts/)|youtu\\.be/)([A-Za-z0-9_-]{11})")
    private val TRAILER_WORDS = Regex("(fragman|trailer|teaser|tan[ıi]t[ıi]m)", RegexOption.IGNORE_CASE)

    fun youtubeId(u: String): String? = YT_ID.find(u)?.groupValues?.get(1)

    /**
     * Sayfada fragman olarak tanınan YouTube kimlikleri: tarifteki/JSON-LD fragman adresi, adında "Fragman/Trailer"
     * geçen JSON-LD videoları ve çevresinde (kendi öğesi içinde) "fragman/trailer/teaser" geçen YouTube adresleri.
     */
    fun trailerIds(body: String, known: List<String>, ldScripts: List<String>): Set<String> {
        val ids = HashSet<String>()
        known.forEach { u -> youtubeId(u)?.let { ids += it } }
        for (s in ldScripts) {
            val root = runCatching { MiniJson.parse(s.trim()) }.getOrNull() ?: continue
            collectLdTrailers(root, 0, ids)
        }
        val text = body.replace("\\\"", "\"").replace("\\/", "/")
        for (m in YT_ID.findAll(text)) {
            val id = m.groupValues[1]
            if (id in ids) continue
            val pre = text.substring(maxOf(0, m.range.first - 260), m.range.first)
            val cut = listOf("</iframe>", "</script>", "</a>", "</div>", "</p>", "</li>").maxOf { pre.lastIndexOf(it) }
            // Adresin ardı yalnız kendi etiketinin sonuna kadar bakılır (title="Fragman"); sonraki öğeye taşmaz
            val after = text.substring(m.range.last + 1, minOf(text.length, m.range.last + 81)).substringBefore('>')
            if (TRAILER_WORDS.containsMatchIn((if (cut >= 0) pre.substring(cut) else pre) + after)) ids += id
        }
        return ids
    }

    private fun collectLdTrailers(n: Any?, depth: Int, out: MutableSet<String>) {
        if (depth > 5) return
        when (n) {
            is Map<*, *> -> {
                if (TRAILER_WORDS.containsMatchIn((n["name"] as? String).orEmpty())) {
                    for (k in listOf("embedUrl", "contentUrl", "url")) (n[k] as? String)?.let { youtubeId(it) }?.let { out += it }
                }
                n.values.forEach { collectLdTrailers(it, depth + 1, out) }
            }
            is List<*> -> n.forEach { collectLdTrailers(it, depth + 1, out) }
        }
    }

    // ---------------- liste/arama kartları ----------------

    private val CARD_HOST = Regex("(1xbet|bahis|bet365|betturkey|betboo|bets10|betist|casino|slot|iddaa|bonus|jackpot|vpn|poker|rulet)", RegexOption.IGNORE_CASE)
    private val CARD_PATH = Regex("(1xbet|bahis|bet365|iddaa|betboo|bets10|betturkey|deneme-bonus|casino-bonus|/reklam|/banners?(/|\\?|$)|/sponsor|/affiliate)", RegexOption.IGNORE_CASE)
    private val CARD_TITLE = Regex("(1xbet|\\bbahis|\\bbonus|\\biddaa|\\bslot\\b|jackpot|\\bvpn\\b|casino (bonus|siteleri|giri|oyna)|(canl[ıi]|g[üu]venilir|deneme|online) (casino|bahis)|\\bkumar\\b)", RegexOption.IGNORE_CASE)
    private val BANNER_URL = Regex(
        "(^|[^0-9])(728x90|300x250|468x60|320x50|320x100|970x90|970x250|160x600|300x600|120x600|336x280|234x60|250x250|300x100)([^0-9]|$)|\\.gif(\\?|#|$)|/banners?[/_.-]|/ads?/|reklam",
        RegexOption.IGNORE_CASE,
    )
    private val PLACEHOLDER = Regex("(blank|placeholder|pixel|spacer|loading|transparent|1x1|noimage|no-image|^(none|empty|dummy)\\.[a-z]+(\\?|$))", RegexOption.IGNORE_CASE)
    private val LAZY_ATTR = Regex("^data-[a-z0-9_-]*(src|original|lazy)[a-z0-9_-]*$", RegexOption.IGNORE_CASE)

    /** Adres, "görsel yok" yer tutucusu mu? (none.png, blank.gif, placeholder…) */
    fun isPlaceholderImage(u: String): Boolean = PLACEHOLDER.containsMatchIn(u.substringBefore('?').substringAfterLast('/'))

    /** Alan adları arasında akrabalık: aynı kayıtlı alan adı ya da alt alan adı (www, m, cdn…). */
    fun sameSite(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || regDomain(a) == regDomain(b)
    }

    private fun regDomain(h: String): String {
        if (h.all { it.isDigit() || it == '.' } || ':' in h) return h
        val p = h.split('.')
        if (p.size <= 2) return h
        val sld = p[p.size - 2]
        return if (p.last().length == 2 && sld in setOf("co", "com", "net", "org", "gov", "edu", "ac")) p.takeLast(3).joinToString(".") else p.takeLast(2).joinToString(".")
    }

    /**
     * Kart reklam mı? rel="sponsored", bahis/casino/VPN adresi ya da başlığı, banner görseli (gif, 728x90…).
     * [own]: sitenin kendi alan adları (mainUrl ve sayfa adresi).
     */
    fun isAdCard(el: Element, url: String, title: String, poster: String?, own: List<String>): Boolean {
        if (el.attr("rel").contains("sponsored", true) || el.selectFirst("[rel*=sponsored]") != null) return true
        val host = RecipeEngine.hostOf(url)
        if (own.none { sameSite(it, host) } && CARD_HOST.containsMatchIn(host)) return true
        if (CARD_PATH.containsMatchIn(url.substringAfter("://").substringAfter('/', ""))) return true
        if (CARD_TITLE.containsMatchIn(title.lowercase())) return true
        if (poster != null && BANNER_URL.containsMatchIn(poster)) return true
        val img = el.selectFirst("img")
        if (img != null) {
            val w = img.attr("width").trim().removeSuffix("px").toIntOrNull()
            val h = img.attr("height").trim().removeSuffix("px").toIntOrNull()
            if (w != null && h != null && isBannerSize(w, h)) return true
        }
        return false
    }

    /** Listede sitenin kendi kartları varsa başka alan adına giden kartlar (reklam/yönlendirme) atılır. */
    fun <T> keepOwn(items: List<T>, urlOf: (T) -> String, own: List<String>): List<T> {
        val mine = items.filter { i -> val h = RecipeEngine.hostOf(urlOf(i)); own.any { sameSite(it, h) } }
        return if (mine.isNotEmpty()) mine else items
    }

    private val BG_URL = Regex("url\\(\\s*['\"]?([^'\")\\s]+)")
    private val NORM_ALT = Regex("[^a-z0-9\\u00c0-\\u024f\\u0400-\\u04ff\\u0600-\\u06ff]+")

    /** Afiş seçici boş kaldığında karttaki ilk anlamlı görsel (kanal logosu): img, srcset, CSS arka planı. Alt metni karta uyan öncelikli. */
    fun firstImage(el: Element, base: String, title: String): String? {
        class Cand(val url: String, val alt: String)
        val found = ArrayList<Cand>()
        fun ok(raw: String?): String? {
            val v = raw?.trim().orEmpty()
            if (v.isEmpty() || v.startsWith("data:")) return null
            val u = Sel.absolutize(base, v.substringBefore(' ').substringBefore(','))
            if (!u.startsWith("http") || PLACEHOLDER.containsMatchIn(u.substringAfterLast('/')) || BANNER_URL.containsMatchIn(u)) return null
            return u
        }
        fun pick(n: Element, vararg attrs: String): String? = attrs.firstNotNullOfOrNull { a -> ok(n.attr(a)) }
        fun bg(n: Element): String? = pick(n, "data-bg", "data-background", "data-bg-src") ?: ok(BG_URL.find(n.attr("style"))?.groupValues?.get(1))
        // Sıra: kartın kendi arka planı, <img>'ler, <source>'lar, arka plan resimli iç öğeler
        bg(el)?.let { found += Cand(it, "") }
        // Tembel yüklemede asıl adres data-wpfc-original-src, data-lazy… gibi adlarla durur (src yer tutucu olur)
        fun lazy(n: Element): String? = n.attributes().asList().firstNotNullOfOrNull { a -> if (LAZY_ATTR.matches(a.key) && ('/' in a.value || '.' in a.value)) ok(a.value) else null }
        el.select("img").forEach { n -> (pick(n, "data-src", "data-lazy-src", "data-original", "src", "srcset", "data-srcset") ?: lazy(n))?.let { found += Cand(it, n.attr("alt")) } }
        el.select("source").forEach { n -> pick(n, "srcset", "data-srcset", "src")?.let { found += Cand(it, "") } }
        el.select("[style*=url], [data-bg], [data-background], [data-bg-src]").filter { it !== el }.forEach { n -> bg(n)?.let { found += Cand(it, "") } }
        if (found.isEmpty()) return null
        val t = title.lowercase().replace(NORM_ALT, "")
        val byAlt = if (t.isEmpty()) null else found.firstOrNull { c ->
            val a = c.alt.lowercase().replace(NORM_ALT, "")
            a.isNotEmpty() && (a.contains(t) || t.contains(a))
        }
        return (byAlt ?: found.first()).url
    }
}
