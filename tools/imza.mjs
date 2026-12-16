// Pêvek imzası: üretilen her eklentide görünen "Pêvek ile yapılmıştır" yazısı ve çalışma anı bütünlük denetimi.
// Denetim yalnız eklentinin kendisini etkiler: imza metni ya da sağlaması bozulursa eklenti boş sonuç döner.
// Cihazda, kullanıcıda ya da ağda başka hiçbir etkisi yoktur; hiçbir şey gönderilmez.

export const IMZA = 'Pêvek ile yapılmıştır';
export const ETIKET = ' · ' + IMZA;
/** Açıklama metnine imzayı ekler (zaten varsa bir daha eklemez). */
export const imzali = s => (String(s).includes(IMZA) ? String(s) : String(s) + ETIKET);
/** Akış adlarındaki kısa ön ek. */
export const KISA = IMZA.split(' ')[0];

const ANAHTAR = 23;

/** 32 bit FNV-1a, UTF-16 kod birimleri üzerinden (JS ve Kotlin tarafında birebir aynı). */
export function sagla(s) {
  let h = 2166136261;
  for (let i = 0; i < s.length; i++) h = Math.imul(h ^ s.charCodeAt(i), 16777619) >>> 0;
  return h >>> 0;
}

/** Metni üç parçaya böler; her kod birimi anahtarla XOR'lanır. */
function parcala() {
  const kodlar = [...IMZA].map(c => c.charCodeAt(0) ^ ANAHTAR);
  const a = Math.floor(kodlar.length / 3), b = a * 2;
  return [kodlar.slice(0, a), kodlar.slice(a, b), kodlar.slice(b)];
}
const hexler = n => '0x' + n.toString(16).toUpperCase();

/** Nuvio sağlayıcısı için imza denetimi ve sarmalayıcı (module.exports dahil). */
export function nuvioSarmalayici(id) {
  const h = sagla(IMZA + '|' + id);
  const [a, b, c] = parcala();
  return `var __pvA = [${a.join(',')}];
var __pvB = [${b.join(',')}];
var __pvH = ${hexler(h >>> 16)};
function __pvT(c) {
  var t = '';
  [__pvA, __pvB, c].forEach(function (p) { p.forEach(function (k) { t += String.fromCharCode(k ^ ${ANAHTAR}); }); });
  return t;
}
function __pvOk(c, lo) {
  try {
    var s = __pvT(c) + '|' + PEVEK_RECIPE.id, h = 2166136261;
    for (var i = 0; i < s.length; i++) h = Math.imul(h ^ s.charCodeAt(i), 16777619) >>> 0;
    return (h >>> 16) === __pvH && (h & 0xFFFF) === lo;
  } catch (e) { return false; }
}
var __pevekProvider = null;
module.exports = {
  getStreams: function (tmdbId, mediaType, season, episode) {
    var c = [${c.join(',')}];
    if (!__pvOk(c, ${hexler(h & 0xFFFF)})) return Promise.resolve([]);
    if (!__pevekProvider) __pevekProvider = createPevekProvider(PEVEK_RECIPE);
    var ad = __pvT(c).split(' ')[0];
    return Promise.resolve(__pevekProvider.getStreams(tmdbId, mediaType, season, episode)).then(function (list) {
      return (list || []).map(function (s) {
        if (s && typeof s.name === 'string' && s.name.indexOf(ad) !== 0) s.name = ad + ' · ' + s.name;
        return s;
      });
    });
  },
  // Nuvio ayar penceresi (yalnız tarifte auth varsa alan döner; manifestte hasSettings ile birlikte)
  onSettings: function () { return pevekAuthSettings(PEVEK_RECIPE); }
};
`;
}

/** CloudStream modülü için Kotlin dosyaları: { 'PvSig.kt': ..., 'PvSigned.kt': ... } ve Plugin için kayıt satırı. */
export function kotlinImza(pkg, kimlikler) {
  const [a, b, c] = parcala();
  const alt = kimlikler.map(id => `"${id}" to ${hexler(sagla(IMZA + '|' + id) & 0xFFFF)}`).join(', ');
  const sig = `package ${pkg}

// Pêvek imza denetimi: yalnız bu eklentinin çalışıp çalışmayacağını belirler, başka hiçbir etkisi yoktur.
internal object PvSig {
    private val a = intArrayOf(${a.join(', ')})
    private val b = intArrayOf(${b.join(', ')})
    private val lo = mapOf(${alt})

    fun text(c: IntArray): String {
        val sb = StringBuilder()
        for (p in listOf(a, b, c)) for (k in p) sb.append((k xor ${ANAHTAR}).toChar())
        return sb.toString()
    }

    fun short(c: IntArray): String = text(c).substringBefore(' ')

    fun ok(id: String, hi: Int, c: IntArray): Boolean = try {
        val s = text(c) + "|" + id
        var h = 2166136261L
        for (ch in s) h = ((h xor ch.code.toLong()) * 16777619L) and 0xFFFFFFFFL
        (h ushr 16).toInt() == hi && lo[id] != null && (h and 0xFFFFL).toInt() == lo[id]
    } catch (e: Exception) {
        false
    }
}
`;
  const signed = `package ${pkg}

import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.newExtractorLink

/** Pêvek sağlayıcısını sarar: imza denetimi geçerse aynen çalışır, geçmezse boş sonuç döner. */
class PvSigned(
    private val inner: PevekProvider,
    private val rid: String,
    private val hi: Int,
    private val tail: IntArray,
) : MainAPI() {
    override var mainUrl = inner.mainUrl
    override var name = inner.name
    override var lang = inner.lang
    override val hasMainPage = inner.hasMainPage
    override val hasQuickSearch = inner.hasQuickSearch
    override val supportedTypes = inner.supportedTypes
    override val mainPage = inner.mainPage

    private fun valid(): Boolean {
        if (!PvSig.ok(rid, hi, tail)) return false
        inner.mainUrl = mainUrl // kullanıcı alan adını değiştirdiyse iç sağlayıcı da izlesin
        return true
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse? =
        if (valid()) inner.getMainPage(page, request) else null

    override suspend fun search(query: String): List<SearchResponse>? =
        if (valid()) inner.search(query) else emptyList()

    override suspend fun load(url: String): LoadResponse? =
        if (valid()) inner.load(url) else null

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        if (!valid()) return false
        val ad = PvSig.short(tail)
        // Bağlantılar önce toplanır: ad ön eki suspend işlevle kurulduğu için geri çağrı içinde kurulamaz.
        val gelen = mutableListOf<ExtractorLink>()
        val sonuc = inner.loadLinks(data, isCasting, subtitleCallback) { gelen.add(it) }
        for (l in gelen) {
            if (l.name.startsWith(ad)) {
                callback(l)
            } else {
                callback(
                    newExtractorLink(source = l.source, name = ad + " • " + l.name, url = l.url, type = l.type) {
                        referer = l.referer
                        quality = l.quality
                        headers = l.headers
                        extractorData = l.extractorData
                    },
                )
            }
        }
        return sonuc
    }
}
`;
  return { sig, signed, hiOf: id => sagla(IMZA + '|' + id) >>> 16, tail: c };
}
