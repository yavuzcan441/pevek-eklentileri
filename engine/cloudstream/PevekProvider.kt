package com.pevek.core

import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.LoadResponse.Companion.addTrailer
import com.lagradost.cloudstream3.Actor
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.loadExtractor
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.nicehttp.NiceResponse
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLDecoder
import java.net.URLEncoder
import com.lagradost.cloudstream3.newLiveStreamLoadResponse
import com.lagradost.cloudstream3.newLiveSearchResponse
import java.util.Collections

/**
 * CloudStream ağ katmanı (NiceHttp) ile motoru bağlar.
 * Bir site Cloudflare doğrulama sayfası döndürürse, o site için CloudStream'in CloudflareKiller'ı
 * (görünmez WebView ile doğrulamayı geçip çerezi saklar) kendiliğinden devreye girer.
 */
class NiceFetcher : HttpFetcher {
    companion object {
        private val cloudflare by lazy { CloudflareKiller() }
        private val protectedHosts: MutableSet<String> = Collections.synchronizedSet(HashSet())

        fun isChallenge(code: Int, body: String): Boolean =
            (code == 403 || code == 503 || code == 429) &&
                listOf("Just a moment", "cf-chl", "challenge-platform", "cf_chl_opt", "Attention Required").any { body.contains(it, true) }
    }

    override suspend fun fetch(request: HttpRequest): HttpResult {
        val host = RecipeEngine.hostOf(request.url)
        suspend fun go(cf: Boolean): NiceResponse {
            val interceptor = if (cf) cloudflare else null
            val contentType = request.headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value.orEmpty()
            return if (request.method == "POST" && contentType.contains("json", true)) {
                // JSON gövdeli istek (oynatma API'leri): form alanlarına bölünmez
                app.post(request.url, headers = request.headers, requestBody = (request.body ?: "").toRequestBody("application/json".toMediaTypeOrNull()), interceptor = interceptor)
            } else if (request.method == "POST") {
                val form = (request.body ?: "").split('&').filter { it.contains('=') }.associate {
                    URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }
                app.post(request.url, headers = request.headers, data = form, interceptor = interceptor)
            } else {
                app.get(request.url, headers = request.headers, interceptor = interceptor)
            }
        }
        var res = go(host in protectedHosts)
        if (host !in protectedHosts && isChallenge(res.code, res.text)) {
            protectedHosts += host
            res = go(true)
        }
        // Kendiliğinden geçilemeyen insan doğrulaması: sayfa kullanıcıya gösterilir (sahte çerez ya da çözücü yok)
        if (isChallenge(res.code, res.text)) PevekUi.requestVerify(request.url)
        return HttpResult(res.okhttpResponse.request.url.toString(), res.code, res.text, res.okhttpResponse.header("Content-Type") ?: "", res.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
    }
}

/** Bir tarifi CloudStream sağlayıcısına çevirir. Pêvek her site için bunu üretir. */
class PevekProvider(private val recipe: Recipe) : MainAPI() {
    override var mainUrl = recipe.baseUrl
    override var name = recipe.name
    override var lang = recipe.lang
    override val hasMainPage = recipe.mainPage.isNotEmpty() || recipe.liveUrl != null
    override val hasQuickSearch = false
    override val supportedTypes = recipe.types
        .mapNotNull { t -> runCatching { TvType.valueOf(t) }.getOrNull() }
        .toSet()
        .ifEmpty { setOf(TvType.Movie, TvType.TvSeries) }
        .let { if (recipe.liveUrl != null) it + TvType.Live else it }
    // Canlı yayın sayfası olan sitelerde ana ekranın ilk satırı "Canlı Yayın" (özel anahtarla).
    override val mainPage = mainPageOf(
        *(listOfNotNull(if (recipe.liveUrl != null) LIVE_KEY to LIVE_ROW else null) +
            recipe.mainPage.mapIndexed { i, p -> i.toString() to p.name }).toTypedArray(),
    )

    private val seriesOnly = supportedTypes.none { it == TvType.Movie }

    // Kullanıcı CloudStream'de alan adını değiştirirse yeni adres kullanılsın.
    // Oturum (kullanıcının kendi girişi ve geçtiği doğrulama çerezi) yalnız sitenin kendi alan adına gider.
    private fun engine() = RecipeEngine(
        recipe.copy(mainUrl = mainUrl),
        SessionFetcher(NiceFetcher(), { RecipeEngine.hostOf(mainUrl) }, { PevekSessions.get(recipe.id, mainUrl) }),
    )

    private val live = "Live" in recipe.types
    private val music = "Music" in recipe.types

    /** Tarifteki canlı yayın sayfası ({mainUrl} doldurulmuş); yoksa null. */
    private fun liveUrlFilled(): String? = recipe.liveUrl?.replace("{mainUrl}", mainUrl.trim().trimEnd('/'))

    private fun SearchItem.toResponse(): SearchResponse {
        val item = this
        if (live) {
            // Kanal/maç adı adresin #… kısmında taşınır (sunucuya gitmez); ayrıntı ekranında ad olarak kullanılır.
            val u = item.url + (if ('#' in item.url) "&" else "#") + TITLE_KEY + "=" + URLEncoder.encode(item.title, "UTF-8")
            return newLiveSearchResponse(item.title, u, TvType.Live, fix = false) { posterUrl = item.poster }
        }
        if (music) {
            return newMovieSearchResponse(item.title, item.url, TvType.Music) {
                posterUrl = item.poster
                year = item.year
            }
        }
        return if (seriesOnly) {
            newTvSeriesSearchResponse(item.title, item.url, TvType.TvSeries) {
                posterUrl = item.poster
                year = item.year
            }
        } else {
            newMovieSearchResponse(item.title, item.url, TvType.Movie) {
                posterUrl = item.poster
                year = item.year
            }
        }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        if (request.data == LIVE_KEY) {
            val u = liveUrlFilled()
            val row = if (page == 1 && u != null) listOf(newLiveSearchResponse("$name Canlı", u, TvType.Live, fix = false)) else emptyList()
            return newHomePageResponse(request.name, row, hasNext = false)
        }
        val index = request.data.toIntOrNull() ?: 0
        val items = engine().mainPage(index, page)
        val pageable = recipe.mainPage.getOrNull(index)?.url?.contains("{page}") == true
        return newHomePageResponse(request.name, items.map { it.toResponse() }, hasNext = pageable && items.isNotEmpty())
    }

    override suspend fun search(query: String): List<SearchResponse> =
        engine().search(query).map { it.toResponse() }

    override suspend fun load(url: String): LoadResponse {
        if (liveUrlFilled() == url) return newLiveStreamLoadResponse(name, url, url) {}
        if (live) {
            val title = Regex("[#&]$TITLE_KEY=([^&]*)").find(url)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }
                ?: Regex("[?&](?:id|ch|channel|kanal)=([^&#]+)").find(url)?.groupValues?.get(1) ?: name
            return newLiveStreamLoadResponse(title, url, url) {}
        }
        val d = engine().load(url)
        val recs = d.recommendations.map { it.toResponse() }
        return if (d.isSeries) {
            val episodes = d.episodes.map { e ->
                newEpisode(e.url) {
                    name = e.name
                    season = e.season
                    episode = e.episode
                    posterUrl = e.poster
                    description = e.plot
                }
            }
            newTvSeriesLoadResponse(d.title, url, TvType.TvSeries, episodes) {
                fill(d, recs)
            }
        } else {
            newMovieLoadResponse(d.title, url, if (music) TvType.Music else TvType.Movie, url) {
                fill(d, recs)
            }
        }
    }

    /** Ayrıntı ekranını doldurur: afiş, özet, yıl, tür, puan, süre, oyuncular, fragman, benzerler. */
    private suspend fun LoadResponse.fill(d: DetailInfo, recs: List<SearchResponse>) {
        posterUrl = d.poster
        backgroundPosterUrl = d.background
        plot = d.plot
        year = d.year
        tags = d.tags
        duration = d.duration
        d.rating?.let { score = Score.from10(it) }
        if (d.actors.isNotEmpty()) addActors(d.actors.map { Actor(it) })
        d.trailer?.let { addTrailer(it) }
        if (recs.isNotEmpty()) recommendations = recs
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val raw = engine().links(data)
        // YouTube/fragman gömülüleri içerik akışı değildir: yalnız fragman varsa "link yok" sayılır
        val result = raw.copy(embeds = raw.embeds.filterNot { YOUTUBE.containsMatchIn(it.url) })
        var found = false
        for (s in result.streams) {
            found = true
            callback(
                newExtractorLink(
                    source = name,
                    name = "$name • ${RecipeEngine.hostOf(s.url)}",
                    url = s.url,
                    type = if (s.isM3u8) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO,
                ) {
                    // Kanal listesinde (M3U) Referer yalnız listede yazılıysa gönderilir
                    referer = s.referer ?: if (recipe.m3u != null) "" else "$mainUrl/"
                    quality = s.quality ?: Qualities.Unknown.value
                    headers = mapOf("User-Agent" to Defaults.USER_AGENT) + s.headers
                },
            )
        }
        if (recipe.links.useExtractors) {
            // loadExtractor bulanık alan adı eşleşmesiyle "buldum" deyip hiç bağlantı vermeyebilir: yalnız gelen bağlantı sayılır
            var given = 0
            val counting: (ExtractorLink) -> Unit = { given++; callback(it) }
            for (e in result.embeds) {
                runCatching { loadExtractor(e.url, e.referer, subtitleCallback, counting) }
            }
            found = found || given > 0
        }
        // Hiçbir şey bulunamadıysa (şifreli ya da sonradan yüklenen oynatıcı): sayfa CloudStream'in görünmez
        // tarayıcısında açılır, oynatıcının istediği video adresi yakalanır. Kod çözmeden her oynatıcıda işe yarar.
        if (!found) {
            val targets = (result.embeds.map { it.url to (it.referer ?: "$mainUrl/") } + (data.substringBefore("#$TITLE_KEY=").substringBefore("&$TITLE_KEY=") to "$mainUrl/")).distinct().take(3)
            val eng = engine()
            // Tarayıcıyla yakalamanın toplam süresi sınırlıdır: bulunamıyorsa kullanıcı uzun süre dönen yükleme görmesin
            val deadline = android.os.SystemClock.elapsedRealtime() + SNIFF_BUDGET_MS
            for ((u, ref) in targets) {
                val left = deadline - android.os.SystemClock.elapsedRealtime()
                if (left < 6_000) break
                // Pêvek'in kendi görünmez tarayıcısı: telefon boyutunda açar, oynatır, giden istekleri toplar.
                val hits = runCatching { PevekSniffer.sniff(u, ref, Defaults.USER_AGENT, minOf(SNIFF_EACH_MS, left)) }.onFailure { android.util.Log.w("PevekSniff", "hata: $it") }.getOrDefault(emptyList())
                val links = ArrayList<StreamLink>()
                // Adı video gibi olanlar açılıp doğrulanır (#EXTM3U ya da içinde video); mp4 doğrudan kabul edilir.
                for (v in hits.filter { PevekSniffer.isVideo(it.url) && !Ads.isNetwork(it.url) && !Ads.isHint(it.url) }.distinctBy { it.url }.take(6)) {
                    // İstekte Referer yoksa (sayfa no-referrer ile açılmıştır) akış da Referer'siz istenir
                    val vRef = v.headers.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: ""
                    links += if (Regex("\\.mp4(\\?|#|$)", RegexOption.IGNORE_CASE).containsMatchIn(v.url)) listOf(StreamLink(v.url, vRef, false, null, u))
                    else runCatching { eng.probeMedia(v.url, vRef) }.getOrDefault(emptyList())
                    if (links.isNotEmpty()) break
                }
                android.util.Log.i("PevekSniff", "video denemesi: ${links.size} akış")
                if (links.isEmpty()) {
                    // Video adresi doğrudan görünmedi: yakalanan txt/json/php/api yanıtları açılıp içleri taranır.
                    // Uzantısız yollar da aday: bazı oynatıcılar yayın listesini ".../m8/<belirteç>" gibi adlarla ister
                    val cands = hits.filter { (CANDIDATE_REQUEST.containsMatchIn(it.url) || NO_EXT_REQUEST.containsMatchIn(it.url)) && !STATIC_REQUEST.containsMatchIn(it.url) && !AD_PATH.containsMatchIn(it.url) && it.url != u }
                    for (r in cands.distinctBy { it.url }.take(16)) {
                        val h = r.headers.filterKeys { it.equals("Referer", true) || it.equals("Origin", true) || it.equals("Authorization", true) || it.startsWith("X-", true) }
                        links += runCatching { eng.probeMedia(r.url, h.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: u, h) }.getOrDefault(emptyList())
                        if (links.isNotEmpty()) break
                    }
                }
                for (l in links.distinctBy { it.url }) {
                    val vRef = l.referer ?: u
                    callback(
                        newExtractorLink(
                            source = name,
                            name = "$name • ${RecipeEngine.hostOf(l.url)}",
                            url = l.url,
                            type = if (l.isM3u8) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO,
                        ) {
                            referer = vRef
                            quality = l.quality ?: Qualities.Unknown.value
                            headers = if (vRef.isEmpty()) mapOf("User-Agent" to Defaults.USER_AGENT) else mapOf("User-Agent" to Defaults.USER_AGENT, "Origin" to originOf(vRef))
                        },
                    )
                    found = true
                }
                if (found) break
            }
        }
        return found
    }

    private fun originOf(u: String): String = Regex("^(https?://[^/?#]+)").find(u)?.groupValues?.get(1) ?: mainUrl

    companion object {
        private val YOUTUBE = Regex("^https?://(www\\.|m\\.)?(youtube\\.com|youtu\\.be|youtube-nocookie\\.com)/", RegexOption.IGNORE_CASE)
        private const val SNIFF_BUDGET_MS = 30_000L
        private const val SNIFF_EACH_MS = 20_000L
        private const val TITLE_KEY = "pevekAd"
        private const val LIVE_KEY = "live"
        private const val LIVE_ROW = "Canlı Yayın"
        /** Video olabilecek ama uzantısı belli olmayan istekler (txt, json, php, api…): içleri ayrıca taranır. */
        private val CANDIDATE_REQUEST = Regex("\\.(txt|json|php|ashx|aspx)(\\?|#|$)|/(api|ajax|source|sources|stream|streams|play|playback|playlist|video|hls|live|manifest|embed|get|token)[/?._-]", RegexOption.IGNORE_CASE)
        private val NO_EXT_REQUEST = Regex("^https?://[^?#]*/[^/.?#]{6,}(\\?|#|$)")
        private val AD_PATH = Regex("/ads?/|/ads?[?/]|/a/c(\\?|$)|/track|/beacon|/pixel|/log_event|/stats", RegexOption.IGNORE_CASE)
        private val STATIC_REQUEST = Regex("\\.(js|css|png|jpe?g|gif|webp|svg|ico|woff2?|ttf|otf|map|ts|m4s|aac|vtt|srt)(\\?|#|$)|google|facebook|doubleclick|analytics|histats|yandex|cloudflareinsights", RegexOption.IGNORE_CASE)
    }
}
