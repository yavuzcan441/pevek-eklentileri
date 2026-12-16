package com.pevek.core

/** Site tarifi (docs/TARIF.md, şema 1). */
data class Recipe(
    val schema: Int = 1,
    val id: String,
    val name: String,
    val mainUrl: String,
    val lang: String = "tr",
    val types: List<String> = listOf("Movie", "TvSeries"),
    val iconUrl: String = "",
    val version: Int = 1,
    val headers: Map<String, String> = emptyMap(),
    val search: SearchRule,
    val mainPage: List<MainPageRule> = emptyList(),
    val load: LoadRule = LoadRule(),
    val links: LinkRule = LinkRule(),
    val nuvioEnabled: Boolean = true,
    /** Haber/TV sitelerindeki canlı yayın sayfası ({mainUrl} içerebilir). Boşsa sitede canlı yayın yok. */
    val liveUrl: String? = null,
    /** Kanal listesi (M3U) adresi ({mainUrl} içerebilir). Doluysa site taranmaz: kanallar listeden okunur. */
    val m3u: String? = null,
    /** İsteğe bağlı: kullanıcının KENDİ hesabıyla giriş (TARIF.md "auth"). Yoksa site girişsiz taranır. */
    val auth: AuthRule? = null,
) {
    val baseUrl: String get() = mainUrl.trim().trimEnd('/')
}

/**
 * Kullanıcının kendi hesabıyla giriş kuralı. `body` ve `loginUrl` içinde {user} ve {pass} yer tutucuları kullanılır
 * (gövde JSON ise değerler JSON kaçışıyla, değilse adres kodlamasıyla yazılır). Şifre saklanmaz: yalnız oturum çerezi/jetonu.
 */
data class AuthRule(
    val loginUrl: String,
    val method: String = "POST",
    val body: String? = null,
    val headers: Map<String, String> = emptyMap(),
    /** Başarı ölçütü: yanıt gövdesinde aranan düzenli ifade. Boşsa HTTP 2xx/3xx ve bir çerez ya da jeton gelmesi yeter. */
    val check: String? = null,
    /** Giriş yanıtındaki JSON yolu (örn. "data.token"): bulunursa [tokenHeader] ile her isteğe eklenir. */
    val tokenPath: String? = null,
    /** Jeton başlığı kalıbı: "Ad: değer", {token} jetonla değişir. */
    val tokenHeader: String = "Authorization: Bearer {token}",
)

data class SearchRule(
    val url: String,
    val method: String = "GET",
    val body: String? = null,
    val item: String,
    val title: String,
    val href: String,
    val poster: String? = null,
    val year: String? = null,
    /** Yalnız arama isteğine eklenen başlıklar (ör. Cloudflare'i geçen `X-Requested-With: fetch`). */
    val headers: Map<String, String> = emptyMap(),
    /** `"site"`: liste başka alan adından geliyorsa göreli bağlantılar mainUrl'e göre çözülür (varsayılan: yanıtın adresi). */
    val base: String? = null,
    /** JSON kartlarında adres alanı yoksa kullanılacak kalıp: `{mainUrl}/watch/{media_type}/{id}` (kalıpta kartın JSON alanları kullanılır). */
    val itemUrl: String? = null,
    /** Kartlar sayfadaki betik değişkenindeyse (`var karsilasmalar=[{…}]`) değişkenin adı; dizi JSON olarak okunur. */
    val jsonVar: String? = null,
)

data class MainPageRule(
    val name: String,
    val url: String,
    val item: String? = null,
)

data class LoadRule(
    val title: String? = null,
    val poster: String? = null,
    val plot: String? = null,
    val year: String? = null,
    val tags: String? = null,
    val episodes: EpisodeRule? = null,
    /** Puan (10 üzerinden; 100'lük ya da 5'lik değerler çevrilir). Boşsa schema.org verisi kullanılır. */
    val rating: String? = null,
    /** Süre (dakika ya da ISO 8601 "PT1H30M"). */
    val duration: String? = null,
    /** Oyuncu adları. */
    val actors: String? = null,
    /** Fragman adresi (YouTube). */
    val trailer: String? = null,
    /** Geniş arka plan resmi. */
    val background: String? = null,
    /** Ayrıntı sayfasındaki "benzer içerikler" kartları. */
    val recommendations: CardRule? = null,
    /** Ayrıntı JSON uçtan okunuyorsa adres kalıbı: `{mainUrl}/secure/titles/{id}` ({id}, {slug}, {pageUrl}). JSON yanıtı seçicilerle okunur (bkz. Meta.jsonToDom). */
    val url: String? = null,
)

/** Kart listesi kuralı (benzer içerikler vb.): başlık/bağlantı/afiş boşsa genel varsayılanlar kullanılır. */
data class CardRule(
    val item: String,
    val title: String? = null,
    val href: String? = null,
    val poster: String? = null,
)

data class EpisodeRule(
    val item: String,
    val href: String? = null,
    val name: String? = null,
    val season: String? = null,
    val episode: String? = null,
    val seasonPages: String? = null,
    /** Bölüm resmi ve kısa özeti (isteğe bağlı). */
    val poster: String? = null,
    val plot: String? = null,
)

data class LinkRule(
    val iframe: String = DEFAULT_IFRAME,
    val alternatives: String? = null,
    val videoRegex: List<String> = DEFAULT_VIDEO_REGEX,
    val followDepth: Int = 2,
    val referer: String? = null,
    val useExtractors: Boolean = true,
    val capturedHosts: List<String> = emptyList(),
    val ajax: List<AjaxRule> = emptyList(),
    /** Tercih edilen oynatıcılar (alan adı ya da ad parçası): bu sırayla öne alınır. */
    val prefer: List<String> = emptyList(),
    /** true ise yalnız [prefer] ile eşleşen oynatıcılar/akışlar döner. */
    val only: Boolean = false,
    /** Oynatma isteklerine ve akışlara eklenen başlıklar (Origin/Referer…). */
    val headers: Map<String, String> = emptyMap(),
    /** JSON uç zinciri (sunucu listesi → jeton → kaynak). */
    val chain: List<ChainStep> = emptyList(),
    /** Sayfa adresine uygulanan düzenli ifade; grupları zincirde {g1}, {g2}… olur. */
    val chainPage: String? = null,
) {
    companion object {
        const val DEFAULT_IFRAME = "iframe@src || iframe@data-src || iframe@data-lazy-src"
        val DEFAULT_VIDEO_REGEX = listOf(
            "(https?://[^\"'\\s<>]+?\\.m3u8[^\"'\\s<>]*)",
            "(https?://[^\"'\\s<>]+?\\.mp4[^\"'\\s<>]*)",
            "(?:^|[^\\w-])[\"']?file[\"']?\\s*:\\s*[\"']([^\"'\\s]+)[\"']",
            "(?:^|[^\\w-])[\"']?(?:streamUrl|stream_url|hls|hlsUrl|hls_url|hlsSrc|videoUrl|video_url|videoSrc|m3u8|playlistUrl|wurl)[\"']?\\s*[:=]\\s*[\"']([^\"'\\s]+)[\"']",
            "(?:^|[^\\w-])[\"']?src[\"']?\\s*:\\s*[\"']([^\"'\\s]+\\.(?:m3u8|mp4)(?:\\?[^\"'\\s]*)?)[\"']",
            "fetch\\(\\s*[\"']([^\"']*(?:playback|play|video|stream|source|hls|m3u8|media)[^\"']*)[\"']",
        )
    }
}

/**
 * JSON uç zincirinin bir adımı. Adım 1 bir kez, sonrakiler önceki adımın `list` çıktısındaki her değer için ({value}) çalışır.
 * Yol sözdizimi: `servers[]` (dizi ya da nesnenin değerleri), `data.sources[].url`.
 */
data class ChainStep(
    val url: String,
    val method: String = "GET",
    val body: String? = null,
    val headers: Map<String, String> = emptyMap(),
    /** Sonraki adıma verilecek değerlerin yolu. */
    val list: String? = null,
    /** Son adımda oynatma adreslerinin yolu (boşsa yanıt metni video adresi için taranır). */
    val result: String? = null,
)

/** Oynatıcıyı AJAX ile yükleyen siteler için istek kuralı (TARIF.md §2, links.ajax). */
data class AjaxRule(
    val item: String,
    val url: String,
    val method: String = "POST",
    val body: String? = null,
    val result: String? = null,
) {
    companion object {
        /** WordPress DooPlay teması: film sitelerinde çok yaygın. */
        val DOOPLAY = AjaxRule(
            item = "li.dooplay_player_option[data-post]",
            url = "{mainUrl}/wp-admin/admin-ajax.php",
            method = "POST",
            body = "action=doo_player_ajax&post={@data-post}&nume={@data-nume}&type={@data-type}",
            result = "embed_url",
        )
    }
}

object Defaults {
    const val LOAD_TITLE = "h1@text || meta[property=og:title]@content || title@text"
    const val LOAD_POSTER = "meta[property=og:image]@content || img[itemprop=image]@src"
    const val LOAD_PLOT = "meta[property=og:description]@content || meta[name=description]@content"
    const val EPISODE_HREF = "@href || a@href"
    const val EPISODE_NAME = "@text"
    const val LOAD_RATING = "[itemprop=ratingValue]@content || [itemprop=ratingValue]@text"
    const val LOAD_DURATION = "[itemprop=duration]@content || [itemprop=duration]@text"
    const val LOAD_ACTORS = "[itemprop=actor] [itemprop=name]@text || [itemprop=actor]@text || a[href*='/oyuncu/']@text || a[href*='/oyuncular/']@text || a[href*='/cast/']@text || a[href*='/actor/']@text || a[href*='/actors/']@text || a[href*='/star/']@text"
    const val LOAD_TRAILER = "iframe[src*='youtube.com/embed']@src || iframe[data-src*='youtube.com/embed']@data-src || [data-trailer*=youtu]@data-trailer || a[href*='youtube.com/watch']@href || a[href*='youtu.be/']@href"
    const val CARD_TITLE = "a@title || img@alt || h2@text || h3@text || a@text || @text"
    const val CARD_HREF = "a@href || @href"
    const val CARD_POSTER = "img@data-src || img@data-lazy-src || img@src"
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
}

/** Tarifi JSON'dan okur, JSON'a yazar ve doğrular. */
object RecipeCodec {

    private val ID_RE = Regex("^[a-z0-9]{2,40}$")

    fun fromJson(json: String): Recipe {
        @Suppress("UNCHECKED_CAST")
        val m = MiniJson.parse(json) as? Map<String, Any?> ?: throw IllegalArgumentException("Tarif bir JSON nesnesi olmalı")
        return fromMap(m)
    }

    @Suppress("UNCHECKED_CAST")
    fun fromMap(m: Map<String, Any?>): Recipe {
        val m3uUrl = m.str("m3u")
        // M3U tarifinde arama kuralı yoktur: kanallar listeden okunur, yer tutucu kural yazılır.
        val s = m.obj("search") ?: if (m3uUrl != null) mapOf("url" to m3uUrl, "item" to "channel", "title" to "@text", "href" to "@href")
            else throw IllegalArgumentException("search bölümü eksik")
        val load = m.obj("load")
        val links = m.obj("links")
        val ep = load?.obj("episodes")
        val nuvio = m.obj("nuvio")
        return Recipe(
            schema = m.int("schema") ?: 1,
            id = m.str("id") ?: throw IllegalArgumentException("id eksik"),
            name = m.str("name") ?: throw IllegalArgumentException("name eksik"),
            mainUrl = m.str("mainUrl") ?: throw IllegalArgumentException("mainUrl eksik"),
            lang = m.str("lang") ?: "tr",
            types = m.strList("types") ?: listOf("Movie", "TvSeries"),
            iconUrl = m.str("iconUrl") ?: "",
            version = m.int("version") ?: 1,
            headers = (m["headers"] as? Map<String, Any?>)?.mapNotNull { (k, v) -> v?.let { k to it.toString() } }?.toMap() ?: emptyMap(),
            search = SearchRule(
                url = s.str("url") ?: throw IllegalArgumentException("search.url eksik"),
                method = (s.str("method") ?: "GET").uppercase(),
                body = s.str("body"),
                item = s.str("item") ?: throw IllegalArgumentException("search.item eksik"),
                title = s.str("title") ?: throw IllegalArgumentException("search.title eksik"),
                href = s.str("href") ?: throw IllegalArgumentException("search.href eksik"),
                poster = s.str("poster"),
                year = s.str("year"),
                base = s.str("base"),
                itemUrl = s.str("itemUrl"),
                jsonVar = s.str("jsonVar"),
                headers = (s["headers"] as? Map<String, Any?>)?.mapNotNull { (k, v) -> v?.let { k to it.toString() } }?.toMap() ?: emptyMap(),
            ),
            mainPage = (m["mainPage"] as? List<Any?>)?.mapNotNull { e ->
                val o = e as? Map<String, Any?> ?: return@mapNotNull null
                val name = o.str("name") ?: return@mapNotNull null
                val url = o.str("url") ?: return@mapNotNull null
                MainPageRule(name, url, o.str("item"))
            } ?: emptyList(),
            load = LoadRule(
                title = load?.str("title"),
                poster = load?.str("poster"),
                plot = load?.str("plot"),
                year = load?.str("year"),
                tags = load?.str("tags"),
                rating = load?.str("rating"),
                duration = load?.str("duration"),
                actors = load?.str("actors"),
                trailer = load?.str("trailer"),
                background = load?.str("background"),
                url = load?.str("url"),
                recommendations = load?.obj("recommendations")?.let { c ->
                    c.str("item")?.let { CardRule(it, c.str("title"), c.str("href"), c.str("poster")) }
                },
                episodes = ep?.str("item")?.let { item ->
                    EpisodeRule(
                        item = item,
                        href = ep.str("href"),
                        name = ep.str("name"),
                        season = ep.str("season"),
                        episode = ep.str("episode"),
                        seasonPages = ep.str("seasonPages"),
                        poster = ep.str("poster"),
                        plot = ep.str("plot"),
                    )
                },
            ),
            links = LinkRule(
                iframe = links?.str("iframe") ?: LinkRule.DEFAULT_IFRAME,
                alternatives = links?.str("alternatives"),
                videoRegex = links?.strList("videoRegex") ?: LinkRule.DEFAULT_VIDEO_REGEX,
                followDepth = (links?.int("followDepth") ?: 2).coerceIn(0, 4),
                referer = links?.str("referer"),
                useExtractors = links?.bool("useExtractors") ?: true,
                capturedHosts = links?.strList("capturedHosts") ?: emptyList(),
                ajax = (links?.get("ajax") as? List<Any?>)?.mapNotNull { e ->
                    val o = e as? Map<String, Any?> ?: return@mapNotNull null
                    val item = o.str("item") ?: return@mapNotNull null
                    val url = o.str("url") ?: return@mapNotNull null
                    AjaxRule(item, url, (o.str("method") ?: "POST").uppercase(), o.str("body"), o.str("result"))
                } ?: emptyList(),
                prefer = links?.strList("prefer") ?: emptyList(),
                only = links?.bool("only") ?: false,
                headers = (links?.get("headers") as? Map<String, Any?>)?.mapNotNull { (k, v) -> v?.let { k to it.toString() } }?.toMap() ?: emptyMap(),
                chain = (links?.get("chain") as? List<Any?>)?.mapNotNull { e ->
                    val o = e as? Map<String, Any?> ?: return@mapNotNull null
                    val url = o.str("url") ?: return@mapNotNull null
                    ChainStep(url, (o.str("method") ?: "GET").uppercase(), o.str("body"),
                        (o["headers"] as? Map<String, Any?>)?.mapNotNull { (k, v) -> v?.let { k to it.toString() } }?.toMap() ?: emptyMap(),
                        o.str("list"), o.str("result"))
                } ?: emptyList(),
                chainPage = links?.str("chainPage"),
            ),
            nuvioEnabled = nuvio?.bool("enabled") ?: true,
            liveUrl = m.str("liveUrl"),
            m3u = m3uUrl,
            auth = m.obj("auth")?.let { a ->
                AuthRule(
                    loginUrl = a.str("loginUrl") ?: throw IllegalArgumentException("auth.loginUrl eksik"),
                    method = (a.str("method") ?: "POST").uppercase(),
                    body = a.str("body"),
                    headers = (a["headers"] as? Map<String, Any?>)?.mapNotNull { (k, v) -> v?.let { k to it.toString() } }?.toMap() ?: emptyMap(),
                    check = a.str("check"),
                    tokenPath = a.str("tokenPath"),
                    tokenHeader = a.str("tokenHeader") ?: "Authorization: Bearer {token}",
                )
            },
        )
    }

    fun toMap(r: Recipe): Map<String, Any?> {
        val m = LinkedHashMap<String, Any?>()
        m["schema"] = 1
        m["id"] = r.id
        m["name"] = r.name
        m["mainUrl"] = r.baseUrl
        m["lang"] = r.lang
        m["types"] = r.types
        m["iconUrl"] = r.iconUrl
        m["version"] = r.version
        m["headers"] = r.headers
        m["search"] = linkedMapOf(
            "url" to r.search.url, "method" to r.search.method, "body" to r.search.body,
            "item" to r.search.item, "title" to r.search.title, "href" to r.search.href,
            "poster" to r.search.poster, "year" to r.search.year,
            "base" to r.search.base, "itemUrl" to r.search.itemUrl, "jsonVar" to r.search.jsonVar,
            "headers" to r.search.headers.ifEmpty { null },
        )
        m["mainPage"] = r.mainPage.map { linkedMapOf("name" to it.name, "url" to it.url, "item" to it.item) }
        m["load"] = linkedMapOf(
            "title" to r.load.title, "poster" to r.load.poster, "plot" to r.load.plot,
            "year" to r.load.year, "tags" to r.load.tags,
            "episodes" to r.load.episodes?.let {
                linkedMapOf(
                    "item" to it.item, "href" to it.href, "name" to it.name,
                    "season" to it.season, "episode" to it.episode, "seasonPages" to it.seasonPages,
                    "poster" to it.poster, "plot" to it.plot,
                )
            },
            "rating" to r.load.rating, "duration" to r.load.duration, "actors" to r.load.actors,
            "trailer" to r.load.trailer, "background" to r.load.background, "url" to r.load.url,
            "recommendations" to r.load.recommendations?.let {
                linkedMapOf("item" to it.item, "title" to it.title, "href" to it.href, "poster" to it.poster)
            },
        )
        m["links"] = linkedMapOf(
            "iframe" to r.links.iframe, "alternatives" to r.links.alternatives,
            "videoRegex" to r.links.videoRegex, "followDepth" to r.links.followDepth,
            "referer" to r.links.referer, "useExtractors" to r.links.useExtractors,
            "capturedHosts" to r.links.capturedHosts,
            "ajax" to r.links.ajax.map {
                linkedMapOf("item" to it.item, "url" to it.url, "method" to it.method, "body" to it.body, "result" to it.result)
            },
            "prefer" to r.links.prefer, "only" to r.links.only,
            "headers" to r.links.headers.ifEmpty { null },
            "chain" to r.links.chain.map {
                linkedMapOf("url" to it.url, "method" to it.method, "body" to it.body, "headers" to it.headers.ifEmpty { null }, "list" to it.list, "result" to it.result)
            }.ifEmpty { null },
            "chainPage" to r.links.chainPage,
        )
        m["nuvio"] = linkedMapOf("enabled" to r.nuvioEnabled)
        m["liveUrl"] = r.liveUrl
        m["m3u"] = r.m3u
        r.auth?.let { a ->
            m["auth"] = linkedMapOf(
                "loginUrl" to a.loginUrl, "method" to a.method, "body" to a.body, "headers" to a.headers.ifEmpty { null },
                "check" to a.check, "tokenPath" to a.tokenPath, "tokenHeader" to a.tokenHeader,
            )
        }
        return m
    }

    fun toJson(r: Recipe): String = MiniJson.stringify(toMap(r))

    /** Kullanıcıya gösterilecek Türkçe hata listesi. Boşsa tarif geçerli. */
    fun validate(r: Recipe): List<String> {
        val errors = ArrayList<String>()
        if (!ID_RE.matches(r.id)) errors += "Kimlik yalnız küçük harf ve rakam olmalı (2-40 karakter)."
        if (r.name.isBlank()) errors += "Ad boş olamaz."
        if (!r.baseUrl.startsWith("http://") && !r.baseUrl.startsWith("https://")) errors += "Site adresi http(s):// ile başlamalı."
        if (r.m3u != null) {
            if (!r.m3u.contains("{mainUrl}") && !r.m3u.startsWith("http")) errors += "Kanal listesi adresi http(s):// ile başlamalı."
        } else {
            if (!r.search.url.contains("{query}") && !(r.search.body ?: "").contains("{query}")) errors += "Arama adresinde {query} yok."
            listOf(r.search.item, r.search.title, r.search.href).forEach { if (it.isBlank()) errors += "Arama seçicileri boş olamaz." }
        }
        r.auth?.let { a ->
            if (!a.loginUrl.startsWith("http") && !a.loginUrl.startsWith("{mainUrl}") && !a.loginUrl.startsWith("/")) errors += "auth.loginUrl http(s):// ya da / ile başlamalı."
            a.check?.let { c -> runCatching { Regex(c) }.onFailure { errors += "Geçersiz auth.check ifadesi: $c" } }
        }
        (r.links.videoRegex).forEach { p ->
            runCatching { Regex(p) }.onFailure { errors += "Geçersiz düzenli ifade: $p" }
        }
        listOfNotNull(r.search.title, r.search.href, r.search.poster, r.search.year, r.load.title, r.load.poster, r.links.iframe)
            .forEach { e -> runCatching { Sel.parse(e) }.onFailure { errors += "Geçersiz seçici: $e" } }
        return errors.distinct()
    }

    /** Ad'dan kimlik üretir: "Dizi Örnek TV" -> "diziornektv". */
    fun slug(name: String): String {
        val map = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u', 'â' to 'a', 'î' to 'i', 'û' to 'u', 'ê' to 'e')
        val s = name.lowercase().map { map[it] ?: it }.filter { it in 'a'..'z' || it in '0'..'9' }.joinToString("")
        return when {
            s.length >= 2 -> s.take(40)
            else -> "site" + (name.hashCode() and 0xffff)
        }
    }

    // --- yardımcılar ---
    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.obj(k: String) = this[k] as? Map<String, Any?>
    private fun Map<String, Any?>.str(k: String): String? = (this[k] as? String)?.takeIf { it.isNotBlank() }
    private fun Map<String, Any?>.int(k: String): Int? = (this[k] as? Number)?.toInt() ?: (this[k] as? String)?.toIntOrNull()
    private fun Map<String, Any?>.bool(k: String): Boolean? = this[k] as? Boolean
    private fun Map<String, Any?>.strList(k: String): List<String>? =
        (this[k] as? List<*>)?.mapNotNull { (it as? String)?.takeIf { s -> s.isNotBlank() } }
}

/** Paket: birden çok siteyi tek CloudStream eklentisinde toplar. */
data class Bundle(val id: String, val name: String, val sites: List<String>, val version: Int = 1) {
    fun toJson(): String = MiniJson.stringify(
        linkedMapOf("schema" to 1, "id" to id, "name" to name, "sites" to sites, "version" to version),
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromJson(json: String): Bundle {
            val m = MiniJson.parse(json) as Map<String, Any?>
            return Bundle(
                id = m["id"] as String,
                name = m["name"] as String,
                sites = (m["sites"] as List<*>).map { it.toString() },
                version = (m["version"] as? Number)?.toInt() ?: 1,
            )
        }
    }
}
