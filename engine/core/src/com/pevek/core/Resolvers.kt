package com.pevek.core

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Oynatıcı çözücülerinin sonucu: doğrudan akışlar ve izlenmesi gereken gömülü sayfalar. */
data class Resolved(val streams: List<StreamLink>, val frames: List<String>)

/**
 * Gömülü oynatıcıların gizleme yöntemleri için saf (ağsız) çözücüler.
 * engine.js içindeki pevekDec* işlevleriyle aynı mantıkta tutulmalıdır.
 */
object Dec {
    private val HTTP = Regex("https?://[^\\s\"'<>\\\\]+")

    fun rot13(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in 'a'..'z' -> 'a' + (c - 'a' + 13) % 26
                in 'A'..'Z' -> 'A' + (c - 'A' + 13) % 26
                else -> c
            },
        )
    }

    /** base64 çözer; her bayt bir karakter (ISO-8859-1). Geçersizse null. */
    fun latin(s: String): String? = RecipeEngine.decodeB64Bytes(s.filter { !it.isWhitespace() })?.toString(Charsets.ISO_8859_1)

    fun firstUrl(s: String): String? = HTTP.find(s)?.value?.trimEnd(')', ']', '}', ',', ';')

    fun unescape(s: String): String =
        Regex("\\\\u([0-9a-fA-F]{4})").replace(s) { it.groupValues[1].toInt(16).toChar().toString() }.replace("\\/", "/")

    /** JavaScript unescape(): yalnız %XX ve %uXXXX çözülür (artı işareti boşluk olmaz). */
    fun jsUnescape(s: String): String = Regex("%u([0-9a-fA-F]{4})|%([0-9a-fA-F]{2})").replace(s) { m ->
        (m.groupValues[1].ifEmpty { m.groupValues[2] }).toInt(16).toChar().toString()
    }

    /** CloseLoad/Rapid/RapidVid: her karakterden (399756995 % (i+5)) çıkarılır. */
    fun shift(s: String): String = buildString(s.length) {
        s.forEachIndexed { i, c -> append(((c.code - (399756995L % (i + 5)).toInt() + 256) % 256).toChar()) }
    }

    /** dc_hello("…"): base64 → ters → base64 → adres. */
    fun dcHello(b64: String): String? {
        val a = latin(b64) ?: return null
        val b = latin(a.reversed()) ?: return null
        return firstUrl(b)
    }

    /**
     * dc_xxx([parçalar]) ve av("…"): sürümlere göre adım sırası değişir; hepsi denenir, adres çıkan kazanır.
     * A: rot13 → base64 → ters → kaydır (HDFilmCehennemi)   B: ters → base64 → rot13 → kaydır (FilmMakinesi)
     * C: ters → base64 → kaydır (RapidVid av)               D: base64 → kaydır
     */
    fun dcUrl(payload: String): String? {
        val steps = listOf<() -> String?>(
            { latin(rot13(payload))?.reversed()?.let { shift(it) } },
            { latin(payload.reversed())?.let { shift(rot13(it)) } },
            { latin(payload.reversed())?.let { shift(it) } },
            { latin(payload)?.let { shift(it) } },
        )
        for (st in steps) {
            val u = runCatching { st() }.getOrNull()?.let { firstUrl(it) }
            if (u != null) return u
        }
        return null
    }

    /** CloseLoad sürüm 1: base64 → bayt dizisini ters çevir → base64 → "…|adres". */
    fun closeV1(data: String): String? {
        val b = RecipeEngine.decodeB64Bytes(data) ?: return null
        val t = RecipeEngine.decodeB64(String(b.reversedArray(), Charsets.ISO_8859_1)) ?: return null
        return firstUrl(t.split("|").getOrElse(1) { t })
    }

    /** HDFilmCehennemi 2026: "yük".split("ayraç") çağrısındaki parçalı şifre. */
    fun hdc(payload: String, sep: String): String? = runCatching {
        val raw = payload.split(sep)
        if (raw.size < 3) return null
        val chunks = raw.toMutableList()
        val n = chunks.size - 2
        val i1 = n % 7
        val i2 = 8 + (n % 5)
        if (i1 >= chunks.size || i2 >= chunks.size) return null
        val a = chunks.removeAt(i2)
        val b = chunks.removeAt(i1)
        var s = chunks.joinToString("")
        if (a.length > 2048) s = s.reversed()
        var k = 0
        var z = 0
        for (i in b.indices) {
            val c = b[i].code
            k = (k * 37 + c) % 241
            z = (z + ((c shl 1) xor i)) and 255
        }
        val seed = (k * 3 + z) % 256
        val step = (z % 11) + 5
        val lcg = ((z * 251 + k) % 65519) + 1
        for (i in a.length - 1 downTo 0) {
            val ch = a[i]
            s = when (ch) {
                '7' -> latin(s) ?: return null
                '3' -> s.reversed()
                else -> caesar(s, (26 - ((ch.code - 96) % 26)) % 26)
            }
        }
        if (b.length > 4096) s = latin(s) ?: return null
        if (s.length < 2) return null
        var x = seed
        val out = StringBuilder(s.length)
        for (c in unshuffle(s, lcg, 97, 41, 65519)) {
            x = (x * 5 + step) % 256
            out.append((c.code xor x).toChar())
            x = (x + c.code) % 256
        }
        out.toString()
    }.getOrNull()

    private fun caesar(s: String, d: Int): String = buildString(s.length) {
        for (c in s) append(
            if (c in 'A'..'Z' || c in 'a'..'z') {
                val base = if (c <= 'Z') 65 else 97
                ((c.code - base + d) % 26 + base).toChar()
            } else c,
        )
    }

    /** Karıştırmanın tersi: sondan başa LCG ile takas dizisi üretilir, sonra baştan uygulanır. */
    private fun unshuffle(s: String, seed: Int, mul: Int, add: Int, mod: Int): String {
        val len = s.length
        if (len < 2) return s
        var p = seed
        val swaps = IntArray(len)
        for (i in len - 1 downTo 1) {
            p = (p * mul + add) % mod
            swaps[i] = p % (i + 1)
        }
        val a = s.toCharArray()
        for (i in 1 until len) {
            val j = swaps[i]
            val t = a[i]; a[i] = a[j]; a[j] = t
        }
        return String(a)
    }

    /** Rapid (2026): paketten çıkan `var X = fn(["parça",…])` ve fn gövdesindeki tohum/işlem dizgileri. */
    fun rapid(src: String): String? = runCatching {
        val vm = Regex("(?:var|let|const)\\s+(\\w+)\\s*=\\s*(\\w+)\\s*\\(\\s*\\[(.*?)\\]\\s*\\)", RegexOption.DOT_MATCHES_ALL).find(src) ?: return null
        val parts = Regex("\"([^\"]*)\"").findAll(vm.groupValues[3]).map { it.groupValues[1].replace("\\/", "/").replace("\\\"", "\"") }.toList()
        val body = funcBody(src, vm.groupValues[2]) ?: return null
        val sm = Regex("var\\s+(\\w+)\\s*=\\s*\"([^\"]+)\"\\s*;\\s*var\\s+(\\w+)\\s*=\\s*\"([^\"]+)\"").find(body) ?: return null
        val seedStr = sm.groupValues[2]
        val ops = sm.groupValues[4]
        var u = parts.joinToString("")
        var g = 0
        var m = 0
        for (i in seedStr.indices) {
            val c = seedStr[i].code
            g = (g * 31 + c) % 251
            m = (m xor (c + i)) and 255
        }
        val ghi = (g + m) % 256
        val cv = (g % 13) + 3
        val prng = ((g * 256 + m) % 65521) + 1
        for (i in ops.length - 1 downTo 0) {
            val ch = ops[i]
            u = when (ch) {
                'b' -> latin(u) ?: return null
                'v' -> u.reversed()
                else -> caesar(u, (26 - ((ch.code - 64) % 26)) % 26)
            }
        }
        val sb = StringBuilder(u.length)
        var x = ghi
        for (c in unshuffle(u, prng, 75, 74, 65537)) {
            x = (x + cv) % 256
            sb.append((c.code xor x).toChar())
            x = (x + c.code) % 256
        }
        sb.toString().trim().takeIf { it.startsWith("http") }
    }.getOrNull()

    private fun funcBody(js: String, name: String): String? {
        val start = js.indexOf("function $name").takeIf { it >= 0 } ?: return null
        val open = js.indexOf('{', start).takeIf { it >= 0 } ?: return null
        var depth = 1
        var i = open + 1
        while (depth > 0 && i < js.length) {
            when (js[i]) { '{' -> depth++; '}' -> depth-- }
            i++
        }
        return if (depth == 0) js.substring(open + 1, i - 1) else null
    }

    /** Vixolity: hex → ters → base64 → ofset → base64 → kaynak kodu; içindeki `kaynak` (manifest adresi). */
    fun vixolity(html: String): String? = runCatching {
        val m = Regex("\\}\\)\\(\\s*'([0-9a-fA-F]+)'(?:,\\s*'?([0-9]+)'?)?").find(html) ?: return null
        val ofs = m.groupValues[2].toIntOrNull() ?: 0
        val hex = m.groupValues[1]
        val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }.reversedArray()
        val st2 = latin(String(bytes, Charsets.ISO_8859_1)) ?: return null
        val st3 = buildString { for (c in st2) append(((c.code - ofs + 256) % 256).toChar()) }
        val src = RecipeEngine.decodeB64(st3) ?: return null
        Regex("[\"']?kaynak[\"']?\\s*:\\s*[\"']([^\"']+)[\"']").find(src)?.groupValues?.get(1)?.replace("\\/", "/")
    }.getOrNull()

    // ---------------- ContentX kapısı (NP_GATE iş kanıtı) ----------------

    private const val GATE_LIMIT = 8_000_000

    fun npGate(page: String, n: String, b: Int?): String? = runCatching { gateCustom(page, n) ?: gateFallback(n, b ?: 12) }.getOrNull()

    private fun gateCustom(page: String, n: String): String? {
        val f = Regex("NP_GATE\\s*=\\s*function\\s*\\(\\s*([\\w$]+)\\s*,\\s*([\\w$]+)\\s*\\)\\s*\\{([\\s\\S]*?)\\}\\s*;").find(page) ?: return null
        val pN = f.groupValues[1]
        val pH = f.groupValues[2]
        val body = f.groupValues[3]
        val consts = HashMap<String, String>()
        Regex("var\\s+([\\w$]+)\\s*=\\s*String\\.fromCharCode\\(([\\d\\s,]+)\\)").findAll(body).forEach { m ->
            consts[m.groupValues[1]] = m.groupValues[2].split(",").mapNotNull { it.trim().toIntOrNull()?.toChar() }.joinToString("")
        }
        Regex("var\\s+([\\w$]+)\\s*=\\s*([\"'])([^\"']*)\\2\\s*[;,]").findAll(body).forEach { m -> consts[m.groupValues[1]] = m.groupValues[3] }
        val loop = Regex("var\\s+([\\w$]+)\\s*=\\s*[\\w$]+\\.toString\\(\\s*(\\d+)\\s*\\)").find(body) ?: return null
        val counter = loop.groupValues[1]
        val radix = loop.groupValues[2].toInt().takeIf { it in 2..36 } ?: return null
        val call = Regex(Regex.escape(pH) + "\\(([^()]*)\\)\\s*\\[\\s*(\\d+)\\s*]\\s*&\\s*(\\d+)\\s*\\)?\\s*===?\\s*0").find(body)
            // (h(...)[6]>>>20)===0 biçimi: üst bitlerin sıfır olması, maskeye çevrilir
            ?: Regex(Regex.escape(pH) + "\\(([^()]*)\\)\\s*\\[\\s*(\\d+)\\s*]\\s*>>>\\s*(\\d+)\\s*\\)?\\s*===?\\s*0").find(body)
            ?: return null
        val word = call.groupValues[2].toInt().takeIf { it in 0..7 } ?: return null
        val mask = if (call.value.contains(">>>")) call.groupValues[3].toInt().takeIf { it in 1..31 }?.let { (0xFFFFFFFFL shl (32 - it)) and 0xFFFFFFFFL } ?: return null
        else call.groupValues[3].toLong()
        val parts: List<String?> = call.groupValues[1].split("+").map { it.trim() }.map { p ->
            when {
                p == pN -> n
                p == counter -> null
                consts.containsKey(p) -> consts.getValue(p)
                Regex("^([\"'])(.*)\\1$").matches(p) -> p.substring(1, p.length - 1)
                else -> return null
            }
        }
        if (parts.none { it == null }) return null
        val md = MessageDigest.getInstance("SHA-256")
        for (i in 0 until GATE_LIMIT) {
            val s = i.toString(radix)
            val h = md.digest(parts.joinToString("") { it ?: s }.toByteArray(Charsets.UTF_8))
            if ((wordAt(h, word) and mask) == 0L) return s
        }
        return null
    }

    private fun gateFallback(n: String, b: Int): String? {
        val sh = 32 - b.coerceIn(1, 31)
        val md = MessageDigest.getInstance("SHA-256")
        for (i in 0 until GATE_LIMIT) {
            if ((wordAt(md.digest("$n:$i".toByteArray(Charsets.UTF_8)), 0) ushr sh) == 0L) return i.toString()
        }
        return null
    }

    private fun wordAt(h: ByteArray, i: Int): Long {
        val o = i * 4
        return ((h[o].toLong() and 0xff) shl 24) or ((h[o + 1].toLong() and 0xff) shl 16) or ((h[o + 2].toLong() and 0xff) shl 8) or (h[o + 3].toLong() and 0xff)
    }

    // ---------------- bePlayer AES (EVP-KDF, MD5) ----------------

    private fun hexBytes(h: String) = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** OpenSSL EVP_BytesToKey (MD5, tek tur): anahtar+iv baytları. */
    fun evpKdf(pass: ByteArray, salt: ByteArray, len: Int): ByteArray {
        val md = MessageDigest.getInstance("MD5")
        val out = java.io.ByteArrayOutputStream()
        var prev = ByteArray(0)
        while (out.size() < len) {
            md.reset(); md.update(prev); md.update(pass); md.update(salt)
            prev = md.digest(); out.write(prev)
        }
        return out.toByteArray()
    }

    /**
     * bePlayer('parola', '{"ct":"<b64>","iv":"<hex>","s":"<hex tuz>"}'): AES-256-CBC. Tuz varsa anahtar EVP-KDF ile,
     * yoksa MD5(parola); iv JSON'daki değerdir (yoksa KDF çıktısından). Çözülen metinde "video_location" aranır.
     */
    fun bePlayer(pass: String, json: String): String? = runCatching {
        val m = MiniJson.parse(json.replace("\\\"", "\"").replace("\\/", "/")) as? Map<*, *> ?: return null
        val ct = RecipeEngine.decodeB64Bytes(m["ct"] as? String ?: return null) ?: return null
        val salt = (m["s"] as? String)?.takeIf { it.isNotEmpty() }?.let { hexBytes(it) } ?: ByteArray(0)
        val p = pass.toByteArray(Charsets.UTF_8)
        val key: ByteArray
        var iv: ByteArray? = (m["iv"] as? String)?.takeIf { it.isNotEmpty() }?.let { hexBytes(it) }
        if (salt.isNotEmpty()) {
            val kd = evpKdf(p, salt, 48)
            key = kd.copyOfRange(0, 32)
            if (iv == null) iv = kd.copyOfRange(32, 48)
        } else {
            key = MessageDigest.getInstance("MD5").digest(p)
            if (iv == null) iv = ByteArray(16)
        }
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        String(c.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()

    fun md5Hex(b: ByteArray): String = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

    /** AES-CTR (128 bit büyük-endian sayaç); anahtar 16/24/32 bayt, [iv] sayacın başlangıç bloğu. */
    fun aesCtr(key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/CTR/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return c.doFinal(data)
    }

    /** vidrame: her karakter = sayı XOR anahtar[i % uzunluk] XOR ((i*17 + 13) & 255). */
    fun vidrame(arr: List<Int>, key: String): String {
        if (key.isEmpty()) return ""
        return buildString { arr.forEachIndexed { i, n -> append((n xor key[i % key.length].code xor ((i * 17 + 13) and 255)).toChar()) } }
    }

    /** turbovid: onaltılık veri, anahtarla (döngülü) XOR. */
    fun xorHex(hex: String, key: String): String? {
        if (key.isEmpty() || hex.length % 2 != 0) return null
        return buildString { for (i in 0 until hex.length / 2) append((hex.substring(i * 2, i * 2 + 2).toInt(16) xor key[i % key.length].code).toChar()) }
    }

    private fun numText(v: Any?): String = when (v) {
        is Double -> if (v == Math.floor(v) && Math.abs(v) < 1e15) v.toLong().toString() else v.toString()
        is Float -> numText(v.toDouble())
        null -> ""
        else -> v.toString()
    }

    /** Abyss/Hydrax belirteç anahtarı için tohum: yalnız rakam/./:/- ise her rakamın sayısal değeri bayt olur. */
    fun abyssSeed(seed: String): ByteArray =
        if (seed.isNotEmpty() && seed.all { it.isDigit() || it == '.' || it == ':' || it == '-' }) ByteArray(seed.length) { (if (seed[it].isDigit()) seed[it] - '0' else seed[it].code).toByte() }
        else seed.toByteArray(Charsets.UTF_8)

    private fun b64NoPad(b: ByteArray) = java.util.Base64.getEncoder().withoutPadding().encodeToString(b)

    /**
     * Abyss/Hydrax: `datas` (base64 JSON: slug, md5_id, user_id, media) → AES-256-CTR (anahtar = MD5 onaltılığının ASCII'si,
     * sayaç = anahtarın ilk 16 baytı) → mp4 kaynakları; her kaynak için /sora/<size>/<jeton> adresi.
     */
    fun abyss(d: Map<*, *>): List<String> = runCatching {
        val slug = numText(d["slug"]); val md5Id = numText(d["md5_id"]); val userId = numText(d["user_id"])
        var media: Any? = d["media"]
        val packed = media as? String
        if (packed != null) {
            val bytes = ByteArray(packed.length) { (packed[it].code and 0xFF).toByte() }
            val key = md5Hex("$userId:$slug:$md5Id".toByteArray(Charsets.UTF_8)).toByteArray(Charsets.US_ASCII)
            media = MiniJson.parse(String(aesCtr(key, key.copyOf(16), bytes), Charsets.UTF_8).trim())
        }
        val m = media as? Map<*, *> ?: return emptyList()
        val out = ArrayList<String>()
        val mp4 = m["mp4"] as? Map<*, *>
        if (mp4 != null) {
            val domains = (mp4["domains"] as? List<*>).orEmpty().mapNotNull { it as? String }
            val srcs = (mp4["sources"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }.sortedByDescending { (numText(it["size"]).toLongOrNull() ?: 0L) }
            for (s in srcs) {
                val size = numText(s["size"]); val res = numText(s["res_id"]); val sub = numText(s["sub"])
                val domain = domains.firstOrNull { sub.isNotEmpty() && sub in it }
                    ?: sub.takeIf { '.' in it }
                    ?: Regex("^https?://([^/]+)").find(numText(s["url"]))?.groupValues?.get(1) ?: continue
                val path = "/mp4/$md5Id/$res/$size?v=$slug"
                out += "https://$domain/sora/$size/" + abyssToken(size, path)
            }
        }
        (m["hls"] as? Map<*, *>)?.let { h ->
            for (k in listOf("file", "url", "master", "src", "source")) (h[k] as? String)?.takeIf { it.startsWith("http") }?.let { out += it }
        }
        out
    }.getOrDefault(emptyList())

    /** Abyss/Hydrax belirteci üretimi (CTR şifreleme = çözme ile aynı işlem); sınama için de kullanılır. */
    fun abyssToken(size: String, path: String): String {
        val k2 = md5Hex(abyssSeed(size)).toByteArray(Charsets.US_ASCII)
        val t1 = b64NoPad(aesCtr(k2, k2.copyOf(16), path.toByteArray(Charsets.UTF_8)))
        return b64NoPad(t1.toByteArray(Charsets.US_ASCII))
    }
}

/**
 * Gömülü oynatıcı çözücüleri. Hiçbiri alan adına bakmaz: sayfadaki iz (betik adı, değişken, adres yolu) tanınır,
 * böylece aynı oynatıcının yeni aynaları da çalışır. Her akışla Referer ve Origin başlığı döner.
 * engine.js içindeki pevekResolvers ile aynı mantıkta tutulmalıdır.
 */
class Resolvers(private val http: HttpFetcher, private val headersFor: (String?) -> Map<String, String>) {

    private class Ctx(
        val body: String, val doc: Document, val loc: String, val referer: String, val depth: Int,
        val origin: String, val texts: List<String>,
    ) {
        val streams = ArrayList<StreamLink>()
        val frames = LinkedHashSet<String>()

        fun stream(u: String, ref: String?, m3u8: Boolean? = null, extra: Map<String, String> = emptyMap()) {
            val url = u.trim().replace("\\/", "/")
            if (!url.startsWith("http") || url.any { it.isWhitespace() } || streams.any { it.url == url }) return
            streams += StreamLink(url, ref, m3u8 ?: RecipeEngine.isM3u8(url), RecipeEngine.qualityOf(url), loc, mapOf("Origin" to origin) + extra)
        }

        fun frame(u: String) {
            val full = Sel.absolutize(loc, u.trim().replace("\\/", "/"))
            if (full.startsWith("http") && full != loc) frames += full
        }
    }

    private suspend fun fetch(url: String, ref: String?, method: String = "GET", body: String? = null, extra: Map<String, String> = emptyMap()): HttpResult? {
        val h = LinkedHashMap(headersFor(ref))
        if (method == "POST") {
            h["Content-Type"] = "application/x-www-form-urlencoded; charset=UTF-8"
            h["X-Requested-With"] = "XMLHttpRequest"
        }
        h.putAll(extra)
        return runCatching { http.fetch(HttpRequest(url, method, h, body)) }.getOrNull()?.takeIf { it.code < 400 }
    }

    private fun json(s: String): Any? = runCatching { MiniJson.parse(s.trim()) }.getOrNull()

    /** Sayfa gövdesinde `ad` den sonraki ilk süslü parantez nesnesini (dizeleri gözeterek) metin olarak döndürür. */
    private fun objectAfter(src: String, name: String): String? {
        val at = src.indexOf(name).takeIf { it >= 0 } ?: return null
        val first = src.indexOf('{', at).takeIf { it >= 0 } ?: return null
        var depth = 0
        var inStr = false
        var i = first
        while (i < src.length) {
            val c = src[i]
            if (inStr) {
                if (c == '\\') i++ else if (c == '"') inStr = false
            } else when (c) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return src.substring(first, i + 1) }
            }
            i++
        }
        return null
    }

    // ---------------- adres düzeltmeleri (iframe adresi çekilmeden önce) ----------------

    /** Çerçeve adresini oynatıcının beklediği biçime getirir (DiziBox wmode=opaque, Vidmoly /w/<kimlik>). */
    fun fixFrame(u: String): String {
        var s = u
        if (DIZIBOX.containsMatchIn(s)) s = DIZIBOX_Q.replace(s) { it.groupValues[1] + "?wmode=opaque&" }
        VIDMOLY_W.find(s)?.let { s = it.groupValues[1] + "/embed-" + it.groupValues[2] + ".html" }
        s = WISH_SHELL.replace(s) { it.groupValues[1] + "hanerix.com/" }
        return s
    }

    /** İstek başlığı için Set-Cookie değerlerinden yalnız "ad=değer" çiftleri. */
    private fun cookieHeader(raw: String) = raw.split(Regex("[;,]\\s*")).filter { COOKIE_PAIR.matches(it) && !COOKIE_ATTR.matches(it) }.joinToString("; ")

    /**
     * JS yönlendirme kapısı: küçük bir "Loading…" sayfası `location.replace('…')` ile aynı alan adındaki asıl adrese gönderir
     * ve oturum çerezi verir (Vidmoly .to). Tarayıcının yaptığı gibi yönlendirme adresi çerezle bir kez daha istenir.
     * Doğrulama/captcha sayfası değildir; yalnız aynı alan adına, tek sıçramalık yönlendirme izlenir.
     */
    suspend fun followGate(res: HttpResult, reqUrl: String, headers: Map<String, String>): HttpResult {
        if (res.body.length > 2048 || res.code >= 400) return res
        val to = GATE_REPLACE.find(res.body)?.groupValues?.get(1)?.replace("\\/", "/") ?: return res
        val base = res.url.ifBlank { reqUrl }
        val full = Sel.absolutize(base, to)
        if (!full.startsWith("http") || ORIGIN.find(full)?.value != ORIGIN.find(base)?.value || full == base) return res
        val h = LinkedHashMap(headers)
        cookieHeader(res.cookie).takeIf { it.isNotEmpty() }?.let { h["Cookie"] = listOfNotNull(h["Cookie"], it).joinToString("; ") }
        return runCatching { http.fetch(HttpRequest(full, "GET", h)) }.getOrNull()?.takeIf { it.code < 400 } ?: res
    }

    /** İstek başlıklarına eklenecekler: iframe gezintisi ve DiziBox çerezleri. */
    fun requestHeaders(url: String, depth: Int): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        if (depth > 0) {
            h["Sec-Fetch-Dest"] = "iframe"
            h["Sec-Fetch-Mode"] = "navigate"
        }
        if (DIZIBOX.containsMatchIn(url)) h["Cookie"] = "LockUser=true; isTrustedUser=true; dbxu=" + System.currentTimeMillis()
        return h
    }

    // ---------------- ana giriş ----------------

    suspend fun resolve(body: String, doc: Document, loc: String, referer: String, depth: Int, texts: List<String>): Resolved {
        val origin = ORIGIN.find(loc)?.value ?: return Resolved(emptyList(), emptyList())
        val c = Ctx(body, doc, loc, referer, depth, origin, texts)
        runCatching { contentX(c) }
        runCatching { closeLoad(c) }
        runCatching { scx(c) }
        runCatching { hiddenFrames(c) }
        runCatching { scriptB64Frames(c) }
        runCatching { trstx(c) }
        runCatching { videoSeyred(c) }
        runCatching { okRu(c) }
        runCatching { mailRu(c) }
        runCatching { pixelDrain(c) }
        runCatching { bePlayer(c) }
        runCatching { getVideo(c) }
        runCatching { setFilm(c) }
        runCatching { setPlay(c) }
        runCatching { vixolity(c) }
        runCatching { pilavyer(c) }
        runCatching { streamCore(c) }
        runCatching { videoPlays(c) }
        runCatching { royal(c) }
        runCatching { encPlayer(c) }
        runCatching { sourceLists(c) }
        runCatching { templated(c) }
        runCatching { dataPaths(c) }
        runCatching { keyedFrames(c) }
        runCatching { onclickFrames(c) }
        runCatching { pageAes(c) }
        runCatching { tokenButtons(c) }
        runCatching { sourceButtons(c) }
        runCatching { signedSources(c) }
        runCatching { linkButtons(c) }
        runCatching { fastPlay(c) }
        runCatching { p8Player(c) }
        runCatching { scriptVar(c) }
        runCatching { ultraEmbed(c) }
        runCatching { botumEmbed(c) }
        runCatching { vidrame(c) }
        runCatching { okRuApi(c) }
        runCatching { vidmoly(c) }
        runCatching { linksVar(c) }
        runCatching { wishShell(c) }
        runCatching { turbo(c) }
        runCatching { abyss(c) }
        runCatching { episodePlayer(c) }
        runCatching { liveHls(c) }
        runCatching { tmdPlayer(c) }
        runCatching { liveTable(c) }
        return Resolved(c.streams, c.frames.toList())
    }

    // ---------------- 1. ContentX ailesi ----------------

    private suspend fun contentX(c: Ctx) {
        if ("NP_CONFIG" in c.body) {
            val np = objectAfter(c.body, "NP_CONFIG")
            if (np != null) {
                val gate = NP_GATE.find(np)?.let { Dec.npGate(c.body, it.groupValues[1], it.groupValues[2].toIntOrNull()) }
                fun proof(u: String) = if (gate == null) u else u + (if ('?' in u) "&" else "?") + "p=$gate"
                val srcs = NP_SOURCES.find(np)?.groupValues?.get(1) ?: NP_SOURCES_ALL.find(np)?.groupValues?.get(1)
                var any = false
                if (srcs != null) NP_MASTER.findAll(srcs).forEach { m ->
                    val u = Dec.unescape(m.groupValues[1]).let { if (it.startsWith("http")) it else c.origin + "/" + it.trimStart('/') }
                    c.stream(proof(u), c.loc, true)
                    any = true
                }
                if (any) return
            }
        }
        val id = Players.OPEN_PLAYER.find(c.body)?.groupValues?.get(1) ?: return
        val ids = arrayListOf(id)
        DUBLAJ.find(c.body)?.groupValues?.get(1)?.takeIf { it != id }?.let { ids += it }
        for (v in ids) {
            val t = fetch(c.origin + "/source2.php?v=" + v, c.referer)?.body ?: continue
            SOURCE_FILE.find(t)?.groupValues?.get(1)?.replace("\\", "")?.let { c.stream(it, c.loc, true) }
        }
    }

    // ---------------- 2. CloseLoad / Rapid / Rapidrame / RapidVid / VidMoxy ----------------

    private fun closeLoad(c: Ctx) {
        val found = LinkedHashSet<String>()
        for (t in c.texts) {
            DC_CALL.findAll(t).take(8).forEach { m ->
                val arg = m.groupValues[2]
                val payload = (if (arg.startsWith("[")) QUOTED.findAll(arg).joinToString("") { it.groupValues[1] } else arg.substring(1, arg.length - 1)).replace("\\/", "/")
                (if (m.groupValues[1] == "dc_hello") Dec.dcHello(payload) else Dec.dcUrl(payload))?.let(found::add)
            }
            HDC_SPLIT.findAll(t).take(8).forEach { m ->
                Dec.hdc(m.groupValues[1].replace("\\/", "/"), m.groupValues[2])?.takeIf { plausible(it) }?.let(found::add)
            }
            FILE_LINK.find(t)?.let { m -> Dec.latin(m.groupValues[1])?.let { Dec.firstUrl(it) }?.let(found::add) }
            if ("function" in t && "([" in t) Dec.rapid(t)?.let(found::add)
            V1.find(t)?.let { Dec.closeV1(it.groupValues[1]) }?.let(found::add)
        }
        val slug = SLUG.find(c.loc)?.groupValues?.get(1)
        found.filter { plausible(it) }.sortedBy { if (slug != null && slug in it) 0 else 1 }.forEach { c.stream(it, c.loc, !it.contains(".mp4")) }
    }

    private fun plausible(u: String) = u.startsWith("http") && u.length < 4096 && u.none { it.isWhitespace() }

    // ---------------- scx (FullHDFilmizlesene) ve gizli iframe'ler ----------------

    private fun scx(c: Ctx) {
        val m = SCX.find(c.body) ?: return
        val obj = objectAfter(c.body.substring(m.range.first), "scx") ?: return
        val root = json(obj) as? Map<*, *> ?: return
        for (v in root.values) {
            val sx = (v as? Map<*, *>)?.get("sx") as? Map<*, *> ?: continue
            for (k in listOf("p", "t")) {
                val items = when (val x = sx[k]) { is List<*> -> x; is Map<*, *> -> x.values.toList(); else -> emptyList() }
                for (entry in items) {
                    val raw = (entry as? String)?.takeIf { s -> s.length > 8 } ?: continue
                    val u = Dec.latin(Dec.rot13(raw))?.trim() ?: continue
                    if (u.startsWith("http") || u.startsWith("//")) c.frame(if (u.startsWith("//")) "https:$u" else u)
                }
            }
        }
    }

    /** unescape("…") ve atob içinden çıkan gizli <iframe src> (DiziBox moly/haydi, base64 sayfalar). */
    private fun hiddenFrames(c: Ctx) {
        for (t in c.texts.drop(1).take(24)) IFRAME_SRC.findAll(t).take(6).forEach { c.frame(it.groupValues[1]) }
        UNESCAPE.findAll(c.body).take(3).forEach { m ->
            val html = RecipeEngine.decodeB64(Dec.jsUnescape(m.groupValues[1])) ?: return@forEach
            IFRAME_SRC.findAll(html).take(6).forEach { c.frame(it.groupValues[1]) }
        }
    }

    // ---------------- 3. TRsTX, VideoSeyred, OkRu, MailRu, PixelDrain ----------------

    private suspend fun trstx(c: Ctx) {
        if (c.depth == 0) return
        val file = REL_FILE.find(c.body)?.groupValues?.get(1)?.replace("\\", "") ?: return
        if (STATIC_FILE.containsMatchIn(file)) return
        val list = json(fetch(c.origin + "/" + file.trimStart('/'), c.referer, "POST")?.body ?: return) as? List<*> ?: return
        val seen = HashSet<String>()
        for (item in list.drop(1).take(12)) {
            val f = ((item as? Map<*, *>)?.get("file") as? String)?.takeIf { it.length > 1 } ?: continue
            val txt = fetch(c.origin + "/playlist/" + f.substring(1) + ".txt", c.referer, "POST")?.body?.trim() ?: continue
            if (seen.add(txt)) c.stream(txt, c.referer)
        }
    }

    private suspend fun videoSeyred(c: Ctx) {
        if (c.depth == 0) return
        val id = EMBED_ID.find(c.loc)?.groupValues?.get(1) ?: return
        if (".m3u8" in c.body || ".mp4" in c.body) return
        val list = json(fetch(c.origin + "/playlist/$id.json", c.loc)?.body ?: return) as? List<*> ?: return
        for (item in list.take(4)) {
            ((item as? Map<*, *>)?.get("sources") as? List<*>)?.forEach { s ->
                (s as? Map<*, *>)?.get("file")?.let { f -> c.stream(f.toString(), c.origin + "/") }
            }
        }
    }

    private fun okRu(c: Ctx) {
        for (t in c.texts.take(6)) {
            val clean = RecipeEngine.cleanText(t).replace("\\\\", "\\")
            val arr = OK_VIDEOS.find(Dec.unescape(clean))?.groupValues?.get(1) ?: continue
            val list = json(arr) as? List<*> ?: continue
            val named = list.mapNotNull { it as? Map<*, *> }.filter { (it["name"] as? String)?.lowercase() in OK_QUALITY }
            for (v in named.sortedByDescending { OK_QUALITY[(it["name"] as String).lowercase()] ?: 0 }) {
                val u = (v["url"] as? String)?.let { if (it.startsWith("//")) "https:$it" else it } ?: continue
                c.stream(u, c.origin + "/", false)
            }
            if (named.isNotEmpty()) return
        }
    }

    private suspend fun mailRu(c: Ctx) {
        val id = MAILRU_EMBED.find(c.loc)?.groupValues?.get(1) ?: return
        val res = fetch(c.origin + "/+/video/meta/$id", c.loc) ?: return
        val root = json(res.body) as? Map<*, *> ?: return
        val cookie = res.cookie.split(';').map { it.trim() }.firstOrNull { it.startsWith("video_key=") }
        for (v in (root["videos"] as? List<*>).orEmpty()) {
            val m = v as? Map<*, *> ?: continue
            val u = (m["url"] as? String)?.let { if (it.startsWith("//")) "https:$it" else it } ?: continue
            c.stream(u, c.loc, false, if (cookie != null) mapOf("Cookie" to cookie) else emptyMap())
        }
    }

    private suspend fun pixelDrain(c: Ctx) {
        if (c.depth == 0) return
        val id = PIXEL_PATH.find(c.loc)?.groupValues?.get(1) ?: return
        if (!c.body.contains("pixeldrain", true)) return
        c.stream(c.origin + "/api/file/$id?download", c.loc, false)
    }

    /**
     * Betikteki nesne/dizi içinde duran base64 değerleri (`pdata['prt_0'] = '…'`, `{a:'…'}`): çözülünce <iframe src> ya da
     * adres çıkıyorsa gömülü sayılır. Değerin baştan kırpılmış olması (fullhdfilmizlesene: `<iframe ` öneki betikte ayrı) için
     * önce olduğu gibi, sonra `<iframe ` önekiyle, sonra baştan 1-3 karakter atılarak çözülür.
     */
    private fun scriptB64Frames(c: Ctx) {
        var n = 0
        for (m in SCRIPT_B64.findAll(c.body)) {
            if (n >= 24) break
            val v = m.groupValues[1]
            for (cand in listOf(v, IFRAME_B64_PREFIX + v, v.drop(1), v.drop(2), v.drop(3))) {
                val d = RecipeEngine.decodeB64(cand) ?: continue
                val src = (if (d.contains("<iframe", true)) IFRAME_SRC.find(d)?.groupValues?.get(1) else null)
                    ?: Regex("(?:^|[\\s\"'])src=[\"']?((?:https?:)?//[^\\s\"'>]+)").find(d)?.groupValues?.get(1)
                    ?: d.trim().takeIf { (it.startsWith("http") || it.startsWith("//")) && it.none { ch -> ch.isWhitespace() } }
                if (src == null) continue
                n++
                c.frame(src.replace(Regex("[\\r\\n]+"), "").trim())
                break
            }
        }
    }

    // ---------------- 4. bePlayer AES ailesi ----------------

    private fun bePlayer(c: Ctx) {
        for (t in c.texts.take(6)) {
            val m = BEPLAYER.find(t.replace("\\\"", "\"").replace("\\/", "/")) ?: continue
            val plain = Dec.bePlayer(m.groupValues[1], m.groupValues[2]) ?: continue
            VIDEO_LOCATION.find(plain)?.groupValues?.get(1)?.replace("\\", "")?.let { c.stream(it, c.loc, true) }
            return
        }
        // beHLS: <div id="be-player-config" data-config="{&quot;videoId&quot;:…,&quot;settings&quot;:&quot;{ct,iv,s}&quot;}">
        c.doc.selectFirst("#be-player-config[data-config]")?.attr("data-config")?.let { raw ->
            val cfg = runCatching { MiniJson.parse(raw) }.getOrNull() as? Map<*, *>
            val vid = cfg?.get("videoId")?.toString()
            val set = cfg?.get("settings")?.toString()
            val plain = if (vid != null && set != null) Dec.bePlayer(vid, set) else null
            val loc = plain?.let { VIDEO_LOCATION.find(it)?.groupValues?.get(1)?.replace("\\", "") }
            if (loc != null) { c.stream(loc, c.loc, true); return }
        }
        // FilmModu: var ilkpartkod = '<base64 iframe>'
        PART_KOD.findAll(c.body).take(4).forEach { m ->
            val html = RecipeEngine.decodeB64(m.groupValues[1]) ?: return@forEach
            IFRAME_SRC.find(html)?.groupValues?.get(1)?.let { c.frame(it.replace(Regex("[\\r\\n]+"), "").trim()) }
        }
    }

    // ---------------- 5. do=getVideo ailesi, SetFilmIzle, SetPlay ----------------

    private suspend fun getVideo(c: Ctx) {
        if ("getVideo" !in c.body) return
        val path = c.loc.substringBefore('#').substringBefore('?')
        val tipA = "/video/" in path
        val id = (if (tipA) path.substringAfter("/video/").trimEnd('/') else null)?.takeIf { it.isNotEmpty() }
            ?: Regex("[?&]data=([^&#]+)").find(c.loc)?.groupValues?.get(1)
            ?: GET_HASH.find(c.body)?.groupValues?.get(1) ?: return
        val url = if (tipA) "$path?do=getVideo" else "${c.origin}/player/index.php?data=$id&do=getVideo"
        val form = "hash=" + URLEncoder.encode(id, "UTF-8") + "&r=" + URLEncoder.encode(c.referer, "UTF-8") + "&s="
        val text = fetch(url, c.referer, "POST", form)?.body ?: return
        val root = json(text) as? Map<*, *> ?: return
        var u = (root["securedLink"] as? String)?.takeIf { it.startsWith("http") } ?: (root["videoSource"] as? String)?.takeIf { it.startsWith("http") }
        if (u == null) u = ((root["videoSources"] as? List<*>)?.lastOrNull() as? Map<*, *>)?.get("file") as? String
        if (u != null) c.stream(u, if (u.contains("disk.yandex")) null else c.referer, root["hls"] == true || RecipeEngine.isM3u8(u))
        (root["videoSrc"] as? String)?.takeIf { it.startsWith("http") }?.let { c.frame(it) }
    }

    private suspend fun setFilm(c: Ctx) {
        // Düğmede kimlik yoksa sayfadaki ilk data-post-id (oynatıcı kutusunda durur) kullanılır
        val pageId = c.doc.select("[data-post-id]").firstOrNull()?.attr("data-post-id").orEmpty()
        val players = c.doc.select("[data-player-name]").take(6)
        if (players.isEmpty()) return
        // Sayfada birden çok nonce olabilir (ss_l18n, videoAjax…): oynatma isteğininki önce, sonra hepsi sırayla denenir
        val nonces = LinkedHashSet<String>()
        NONCE_VIDEO.find(c.body)?.groupValues?.get(1)?.let { nonces += it }
        NONCE_VIDEO_AJAX.find(c.body)?.groupValues?.get(1)?.let { nonces += it }
        NONCE_ANY.findAll(c.body).take(6).forEach { nonces += it.groupValues[1] }
        if (nonces.isEmpty()) return
        var nonce = nonces.first()
        var tried = false
        val ajax = AJAX_URL.find(c.body)?.groupValues?.get(1)?.replace("\\/", "/")?.let { Sel.absolutize(c.loc, it) } ?: (c.origin + "/wp-admin/admin-ajax.php")
        for (p in players) {
            if (p.attr("data-player-name").isBlank()) continue
            if (!tried) {
                // Geçerli nonce'u bulmak için ilk oyuncuyla adaylar denenir
                tried = true
                for (n in nonces.take(4)) {
                    val f = "action=get_video_url&nonce=" + URLEncoder.encode(n, "UTF-8") + "&post_id=" + URLEncoder.encode(p.attr("data-post-id").ifEmpty { pageId }, "UTF-8") +
                        "&player_name=" + URLEncoder.encode(p.attr("data-player-name"), "UTF-8") + "&part_key=" + URLEncoder.encode(p.attr("data-part-key"), "UTF-8")
                    val ok = (json(fetch(ajax, c.loc, "POST", f)?.body ?: continue) as? Map<*, *>)?.get("success") == true
                    if (ok) { nonce = n; break }
                }
            }
            val form = "action=get_video_url&nonce=" + URLEncoder.encode(nonce, "UTF-8") + "&post_id=" + URLEncoder.encode(p.attr("data-post-id").ifEmpty { pageId }, "UTF-8") +
                "&player_name=" + URLEncoder.encode(p.attr("data-player-name"), "UTF-8") + "&part_key=" + URLEncoder.encode(p.attr("data-part-key"), "UTF-8")
            val root = json(fetch(ajax, c.loc, "POST", form)?.body ?: continue) as? Map<*, *> ?: continue
            val data = root["data"] as? Map<*, *> ?: continue
            ((data["stream"] as? Map<*, *>)?.get("url") as? String)?.let { c.stream(it, c.origin + "/") }
            (data["url"] as? String)?.trim()?.let { v ->
                val src = if (v.contains("<iframe", true)) IFRAME_SRC.find(v)?.groupValues?.get(1) else v.takeIf { it.startsWith("http") || it.startsWith("//") }
                src?.let { s -> c.frame(if (s.startsWith("//")) "https:$s" else s) }
            }
        }
    }

    private suspend fun setPlay(c: Ctx) {
        // SetPlay / ExPlay: "videoUrl":"/yol","videoServer":"1"
        val vu = VIDEO_URL.find(c.body)?.groupValues?.get(1)
        val vs = VIDEO_SERVER.find(c.body)?.groupValues?.get(1)
        if (vu != null && vs != null && !vu.startsWith("http")) c.stream(c.origin + vu.replace("\\", "") + "?s=" + vs, c.loc, true)
        // SetPrime: embed?i=… → embed/get?i=… (POST), yanıtta "Links":["/yol"]
        if ("embed?i=" in c.loc && c.depth > 0) {
            val t = fetch(c.loc.replace("embed?i=", "embed/get?i="), c.loc, "POST", "")?.body ?: return
            LINKS_ARR.find(t)?.groupValues?.get(1)?.replace("\\", "")?.takeIf { it.startsWith("/") }?.let { c.stream(c.origin + it, c.loc, true) }
        }
    }

    // ---------------- Vixolity, pilavyer, StreamCore, VideoPlays ----------------

    private fun vixolity(c: Ctx) {
        val m = Dec.vixolity(c.body) ?: return
        c.stream(m, c.loc, true)
    }

    private fun pilavyer(c: Ctx) {
        if ("__PLAYER__" !in c.body) return
        val obj = objectAfter(c.body, "__PLAYER__") ?: return
        STREAM_KEY.find(obj)?.groupValues?.get(1)?.replace("\\u0026", "&")?.let { c.stream(it, c.origin + "/", true) }
    }

    private fun streamCore(c: Ctx) {
        if (c.depth == 0) return
        val u = CONST_SRC.find(c.body)?.groupValues?.get(1) ?: return
        c.stream(Sel.absolutize(c.loc, u), c.loc, true)
    }

    private suspend fun videoPlays(c: Ctx) {
        if (c.depth == 0) return
        val id = VIDEO_PARAM.find(c.loc)?.groupValues?.get(1) ?: return
        if (".m3u8" in c.body) return
        val t = fetch(c.origin + "/api/videos/$id/token?embed_referrer=" + URLEncoder.encode(c.referer, "UTF-8"), c.loc)?.body ?: return
        val root = json(t) as? Map<*, *> ?: return
        val list = root["playlist_url"] as? String
        val token = root["token"] as? String
        val u = list ?: token?.let { c.origin + "/api/videos/$id/master.m3u8?token=$it" } ?: return
        c.stream(if (u.startsWith("http")) u else c.origin + u, c.loc, true)
    }

    // ---------------- 7. Betikle sonradan yüklenen oynatıcılar ----------------

    private val encPass = HashMap<String, String>()
    private val scriptCache = HashMap<String, String>()
    private val endpointCache = HashMap<String, String>()

    private fun unesc(s: String) = s.replace("\\u0022", "\"").replace("\\\"", "\"").replace("&quot;", "\"").replace("\\/", "/")

    /** Sayfanın kendi alan adındaki betik dosyaları (en çok [max]); aynı adres bir daha indirilmez. */
    private suspend fun ownScripts(c: Ctx, max: Int): List<String> {
        val host = c.origin.substringAfter("://")
        val out = ArrayList<String>()
        for (src in c.doc.select("script[src]").map { Sel.absolutize(c.loc, it.attr("src")) }.filter { it.startsWith("http") && it.substringAfter("://").substringBefore('/') == host }.distinct().take(max)) {
            val js = scriptCache[src] ?: (fetch(src, c.loc)?.body ?: continue).also { scriptCache[src] = it }
            out += js
        }
        return out
    }

    private fun decUrl(ct: String, iv: String, salt: String, pass: String): String? =
        RecipeEngine.pbkdfAesDecrypt(ct, iv, salt, pass)?.trim()?.takeIf { it.length < 2000 && ENC_URL.matches(it) }?.let { if (it.startsWith("//")) "https:$it" else it }

    /**
     * Şifreli oynatıcı adresi: {"ciphertext","iv","salt"} (PBKDF2-SHA512 999 tur + AES-256-CBC).
     * Parola ya blobun yanında ("k"; Next.js siteleri) ya da sayfanın betiğinde sabit uzun bir dizedir (DooPlay türevi "rm-k" temaları).
     */
    private suspend fun encPlayer(c: Ctx) {
        if ("ciphertext" !in c.body) return
        val blobs = ENC_BLOB.findAll(unesc(c.body)).take(4).toList()
        if (blobs.isEmpty()) return
        var cands: List<String>? = null
        for (m in blobs) {
            val (ct, iv, salt, k) = m.destructured
            var url: String? = null
            for (p in listOfNotNull(k.takeIf { it.isNotEmpty() }, encPass[c.origin])) {
                url = decUrl(ct, iv, salt, p)
                if (url != null) break
            }
            if (url == null) {
                if (cands == null) cands = (listOf(c.body) + ownScripts(c, 10)).flatMap { t -> PASS_CONST.findAll(t).map { it.groupValues[1] }.toList() }.distinct().sortedByDescending { it.length }.take(10)
                for (p in cands) {
                    url = decUrl(ct, iv, salt, p)
                    if (url != null) { encPass[c.origin] = p; break }
                }
            }
            url?.let { c.frame(it) }
        }
    }

    /** Dizi biçiminde gömülü kaynak listesi: "sources":[{"name":"Turbo","url":"https://…"}] (Next.js akış verisi). */
    private fun sourceLists(c: Ctx) {
        val text = unesc(c.body)
        var n = 0
        for (m in SRC_ARRAY.findAll(text).take(6)) {
            val open = m.range.last
            var depth = 0
            var inStr = false
            var i = open
            var end = -1
            while (i < text.length && i - open < 30000) {
                val ch = text[i]
                if (inStr) { if (ch == '\\') i++ else if (ch == '"') inStr = false }
                else when (ch) { '"' -> inStr = true; '[' -> depth++; ']' -> { depth--; if (depth == 0) { end = i; break } } }
                i++
            }
            if (end < 0) continue
            for (u in SRC_URL.findAll(text.substring(open, end)).map { it.groupValues[1] }) {
                if (n >= 12) return
                val v = u.replace("\\u0026", "&").replace("&amp;", "&")
                if (STATIC_ASSET.containsMatchIn(v)) continue
                c.frame(v); n++
            }
        }
    }

    /** Şablonlu kaynak: {"link":"kod","template":"<base64 iframe>{url}…"} (şablon kodla doldurulur). */
    private fun templated(c: Ctx) {
        if ("template" !in c.body) return
        for (m in TPL_OBJ.findAll(unesc(c.body)).take(8)) {
            val obj = m.value
            val link = TPL_LINK.find(obj)?.groupValues?.get(1) ?: continue
            val slug = TPL_SLUG.find(obj)?.groupValues?.get(1).orEmpty()
            val tpl = RecipeEngine.decodeB64(m.groupValues[1]) ?: continue
            if ("{url}" !in tpl && "{link}" !in tpl && "{id}" !in tpl) continue
            val html = tpl.replace("{url}", link).replace("{link}", link).replace("{id}", link).replace("{slug}", slug)
            IFRAME_SRC.find(html)?.groupValues?.get(1)?.let { c.frame(it) }
        }
    }

    /** Motor 19: sayfa verisinde (Next.js akışı dahil) anahtarla verilen oynatıcı adresi: "iframeUrl":"https://…". */
    private fun keyedFrames(c: Ctx) {
        var n = 0
        for (m in KEYED_FRAME.findAll(unesc(c.body))) {
            if (n >= 8) return
            val v = m.groupValues[1].replace("\\u0026", "&").replace("&amp;", "&")
            if (STATIC_ASSET.containsMatchIn(v) || YT_HOST.containsMatchIn(v)) continue
            c.frame(v); n++
        }
        // eval(atob("…")) ile yazılan `innerHTML="<iframe src=\"https:\/\/…\">"` (kaçışlı tırnaklı çerçeve)
        for (t in c.texts) {
            if ("<iframe" !in t || "\\\"" !in t) continue
            for (m in ESC_IFRAME.findAll(t).take(4)) {
                if (n >= 8) return
                val v = m.groupValues[1].replace("\\/", "/")
                if (STATIC_ASSET.containsMatchIn(v) || YT_HOST.containsMatchIn(v)) continue
                c.frame(v); n++
            }
        }
    }

    /** Motor 19: ön yüz düğmesi `onclick="loadFilmPlayer(this, 'https://…')"`; işlev adında player/video/film/embed/source geçer. */
    private fun onclickFrames(c: Ctx) {
        var n = 0
        for (e in c.doc.select("[onclick]")) {
            val m = ONCLICK_FRAME.find(e.attr("onclick")) ?: continue
            if (ONCLICK_SKIP.containsMatchIn(m.groupValues[1])) continue
            val v = m.groupValues[2]
            if (STATIC_ASSET.containsMatchIn(v) || YT_HOST.containsMatchIn(v)) continue
            if (v.startsWith("/") && !v.startsWith("//") && !DATA_PATH_HINT.containsMatchIn(v)) continue
            if (n++ >= 8) return
            c.frame(v)
        }
    }

    /**
     * Motor 19: sayfanın kendi betiğiyle çözdüğü gömülü içerik: `<div data-enc="…" data-iv="…">` +
     * `const pass = "…"` → anahtar SHA-256(parola), AES-CBC. Çözülen HTML'deki iframe/video adresleri alınır.
     */
    private fun pageAes(c: Ctx) {
        val els = c.doc.select("[data-enc][data-iv]").take(3)
        if (els.isEmpty()) return
        val passes = (PASS_VAR.findAll(c.body).map { it.groupValues[1] } + PASS_CONST.findAll(c.body).map { it.groupValues[1] }).distinct().take(8).toList()
        if (passes.isEmpty()) return
        for (e in els) {
            val ct = RecipeEngine.decodeB64Bytes(e.attr("data-enc").trim()) ?: continue
            val iv = RecipeEngine.decodeB64Bytes(e.attr("data-iv").trim()) ?: continue
            if (iv.size != 16) continue
            for (p in passes) {
                val html = runCatching {
                    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(p.toByteArray(Charsets.UTF_8)), "AES"), IvParameterSpec(iv))
                    String(cipher.doFinal(ct), Charsets.UTF_8)
                }.getOrNull()?.takeIf { it.length in 8..20000 } ?: continue
                val d = org.jsoup.Jsoup.parse(html, c.loc)
                d.select("iframe[src], iframe[data-src], [data-embed], [data-iframe]").forEach {
                    val u = it.attr("src").ifBlank { it.attr("data-src") }.ifBlank { it.attr("data-embed") }.ifBlank { it.attr("data-iframe") }
                    if (u.isNotBlank() && !YT_HOST.containsMatchIn(u)) c.frame(u)
                }
                for (u in HTML_VIDEO.findAll(html).map { it.groupValues[1] }.distinct().take(4)) if (RecipeEngine.isM3u8(u) || MP4_URL.containsMatchIn(u)) c.stream(u, c.loc) else c.frame(u)
                break
            }
        }
    }

    /**
     * Motor 19: düğme niteliklerinden kurulan betik çağrısı. Sayfa betiği
     * `var pid = btn.dataset.pid; fetch('/api/player-token.php?pid=' + pid + '&_s=' + encodeURIComponent(sig))` yapıyorsa aynı uç,
     * düğmenin `data-*` değerleriyle (sayfanın kendi verdiği imza dahil) aranır; JSON'daki `url` çerçeve olur. Yalnız aynı alan adı, yalnız GET.
     */
    private suspend fun tokenButtons(c: Ctx) {
        if (c.depth > 0 || "fetch(" !in c.body) return
        if ("dataset" !in c.body && "getAttribute" !in c.body && ".data(" !in c.body) return
        val vars = HashMap<String, String>()
        for (m in DATA_VAR.findAll(c.body)) {
            val attr = m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[4] }
            vars[m.groupValues[1]] = "data-" + attr.removePrefix("data-").replace(Regex("([A-Z])")) { "-" + it.value.lowercase() }
        }
        if (vars.isEmpty()) return
        var calls = 0
        for (m in FETCH_CONCAT.findAll(c.body)) {
            if (calls++ >= 3) return
            val parts = ArrayList<Pair<Boolean, String>>() // (değişken mi, değer)
            parts += false to m.groupValues[2]
            var ok = true
            for (t in splitPlus(m.groupValues[3])) {
                val tt = t.trim()
                val lit = LITERAL.matchEntire(tt)
                val enc = ENC_CALL.matchEntire(tt)
                when {
                    lit != null -> parts += false to lit.groupValues[2]
                    enc != null && enc.groupValues[1] in vars -> parts += true to ("enc:" + enc.groupValues[1])
                    tt in vars -> parts += true to tt
                    else -> { ok = false; break }
                }
            }
            if (!ok) continue
            val need = parts.filter { it.first }.map { vars[it.second.removePrefix("enc:")]!! }.distinct()
            if (need.isEmpty()) continue
            val sel = need.joinToString("") { "[$it]" }
            val seen = HashSet<String>()
            for (el in c.doc.select(sel).take(6)) {
                val url = parts.joinToString("") { (isVar, v) ->
                    if (!isVar) v else {
                        val raw = el.attr(vars[v.removePrefix("enc:")]!!)
                        if (v.startsWith("enc:")) URLEncoder.encode(raw, "UTF-8") else raw
                    }
                }
                val full = Sel.absolutize(c.loc, url)
                if (!full.startsWith(c.origin) || !seen.add(full) || TOKEN_SKIP.containsMatchIn(full)) continue
                val res = fetch(full, c.loc, "GET", null, mapOf("Accept" to "application/json, text/plain, */*")) ?: continue
                val root = json(res.body)
                val u = ((root as? Map<*, *>)?.let { r -> listOf("url", "src", "embed", "iframe", "link", "file", "stream").firstNotNullOfOrNull { r[it] as? String } } ?: res.body.trim().takeIf { it.startsWith("http") })
                    ?.let { if (it.contains("<iframe", true)) IFRAME_SRC.find(it)?.groupValues?.get(1) else it } ?: continue
                if (!(u.startsWith("http") || u.startsWith("//"))) continue
                if (RecipeEngine.isM3u8(u) || MP4_URL.containsMatchIn(u)) c.stream(u, c.loc) else c.frame(u)
            }
        }
    }

    /** Sayfaya bağlı betik dosyası (başka alan adında olabilir); aynı adres bir daha indirilmez. */
    private suspend fun scriptText(src: String, ref: String): String? =
        scriptCache[src] ?: fetch(src, ref)?.body?.also { scriptCache[src] = it }

    /**
     * Motor 19: TMD (tmgrup) oynatıcı kabı `data-vp="tmdvpcontainer"` (atv, a haber, minika…). Kurulum betiğindeki açık uç
     * `<baseRequestUrl>/getvideo/<siteKimliği>/<videoKimliği>` (canlıda `/getvideo/livechannel/…`) JSON'unda `VideoUrl` gelir;
     * `IsZtkTokenActive` ise sitenin kendi jeton ucu (`…/webtv/secure?url=`) aynı sayfa Referer'ıyla imzalı adresi verir.
     */
    private suspend fun tmdPlayer(c: Ctx) {
        if (c.depth > 1 || "tmdvpcontainer" !in c.body) return
        val setup = TMD_SETUP.find(c.body)?.groupValues?.get(1) ?: return
        val js = scriptText(Sel.absolutize(c.loc, setup.replace("\\/", "/")), c.loc) ?: return
        val base = TMD_BASE.find(js)?.groupValues?.get(1)?.trimEnd('/') ?: return
        val tokenEp = TMD_TOKEN.find(js)?.groupValues?.get(1)
        var n = 0
        for (tag in TMD_TAG.findAll(c.body)) {
            if (n++ >= 3) break
            fun attr(name: String) = Regex("data-$name=\\\\?[\"']([^\"'\\\\]*)", RegexOption.IGNORE_CASE).find(tag.value)?.groupValues?.get(1).orEmpty()
            val site = attr("websiteid"); val vid = attr("videoid"); val chan = attr("livechannelname")
            if (site.isEmpty() || vid.isEmpty()) continue
            val req = if (chan.isNotEmpty() && attr("type") == "playerlive") "$base/getvideo/livechannel/$site/$vid/$chan" else "$base/getvideo/$site/$vid"
            val root = json(fetch(req, c.loc, "GET", null, mapOf("Accept" to "application/json"))?.body ?: continue) as? Map<*, *> ?: continue
            if (root["success"] != true) continue
            val v = root["video"] as? Map<*, *> ?: continue
            val url = listOf("VideoUrl", "VideoMobileUrl", "VideoSmilUrl").firstNotNullOfOrNull { (v[it] as? String)?.trim()?.takeIf { u -> u.startsWith("http") } } ?: continue
            var final = url
            if (v["IsZtkTokenActive"] == true && tokenEp != null) {
                val tj = json(fetch(tokenEp + "?url=" + URLEncoder.encode(url, "UTF-8"), c.loc, "GET", null, mapOf("Accept" to "application/json"))?.body ?: "") as? Map<*, *>
                final = (tj?.get("Url") as? String)?.takeIf { it.startsWith("http") } ?: continue
            }
            c.stream(final, c.origin + "/", RecipeEngine.isM3u8(final))
        }
    }

    /**
     * Motor 19: canlı yayın oynatıcısının ortak betiği (`…/js/build.js`, dygdigital: startv, ntv…) akış adreslerini anahtarlı bir tabloda
     * taşır: `Startv:{development:"…",production:"https://…m3u8?app=…"}`. Sayfanın kendi parçası `new LiveBroadcastPlayer({site:"Startv",playerId:…})`
     * ile anahtarı verir; tablodaki `production` adresi akış olur.
     */
    private suspend fun liveTable(c: Ctx) {
        if (c.depth > 0) return
        var build = BUILD_JS.find(c.body)?.value?.replace("\\/", "/")
        var site = SITE_KEY.find(c.body)?.groupValues?.get(1)
        var chunk: String? = if (build != null) c.body else null
        if (build == null || site == null) {
            val srcs = c.doc.select("script[src]").map { Sel.absolutize(c.loc, it.attr("src")) }
                .filter { it.startsWith("http") && !THIRD_PARTY.containsMatchIn(it) }.distinct()
            for (u in srcs.sortedBy { if (LIVE_CHUNK.containsMatchIn(it)) 0 else 1 }.take(14)) {
                val t = scriptText(u, c.loc) ?: continue
                if (build == null) BUILD_JS.find(t)?.let { build = it.value.replace("\\/", "/"); chunk = t }
                if (site == null) site = SITE_KEY.find(t)?.groupValues?.get(1)
                if (build != null && site != null) break
            }
        }
        val b = build ?: return
        val table = scriptText(b, c.loc) ?: return
        // Anahtar işlevle hesaplanıyorsa (site:(e=>…)(e),playerId) tablodaki anahtarlar arasından betikteki değişmezlerle seçilir
        if (site == null) chunk?.let { site = liveKey(it, c.body, table) }
        val key = site ?: c.origin.substringAfter("://").removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() }
        val url = Regex("\\b" + Regex.escape(key) + "\\s*:\\s*\\{[^{}]{0,400}?production\\s*:\\s*\"(https?://[^\"]+)\"").find(table)?.groupValues?.get(1) ?: return
        c.stream(url, c.origin + "/", RecipeEngine.isM3u8(url))
    }

    /**
     * Canlı oynatıcı anahtarı bir işlevle hesaplanıyorsa: işlevdeki "Anahtar" değişmezlerinden tabloda olanlar, deneme/geliştirme olmayanlar,
     * betiğin `LiveBroadcastPlayer(fn("ntv"))` bağımsız değişkeniyle biten tek anahtar (JS: pevekLiveKey).
     */
    private fun liveKey(chunk: String, body: String, table: String): String? {
        val si = Regex("\\bsite\\s*:\\s*\\(").find(chunk)?.range?.first ?: return null
        val ei = chunk.indexOf("playerId", si)
        val expr = chunk.substring(si, if (ei > si && ei - si < 1500) ei else minOf(chunk.length, si + 1200))
        val keys = LIVE_LITERAL.findAll(expr).map { it.groupValues[1] }.distinct().filter {
            Regex("\\b$it\\s*:\\s*\\{[^{}]{0,400}?production\\s*:\\s*\"https?://").containsMatchIn(table) && !LIVE_TEST_KEY.containsMatchIn(it)
        }.toList()
        val arg = (LIVE_ARG.find(chunk) ?: LIVE_AREA.find(chunk) ?: LIVE_AREA.find(body))?.groupValues?.get(1)
        if (arg != null) keys.filter { it.lowercase().endsWith(arg.lowercase()) }.singleOrNull()?.let { return it }
        return keys.singleOrNull()
    }

    private fun splitPlus(expr: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var q = '\u0000'
        var depth = 0
        for (ch in expr) {
            if (q != '\u0000') { sb.append(ch); if (ch == q) q = '\u0000'; continue }
            when (ch) {
                '\'', '"', '`' -> { q = ch; sb.append(ch) }
                '(' -> { depth++; sb.append(ch) }
                ')' -> { depth--; sb.append(ch) }
                '+' -> if (depth == 0) { out += sb.toString(); sb.setLength(0) } else sb.append(ch)
                else -> sb.append(ch)
            }
        }
        out += sb.toString()
        return out
    }


    /** Düğmeye yazılmış oynatıcı yolu: <button data-hhs="/vid/ply/kod"> (alternatif oynatıcı listeleri). */
    private fun dataPaths(c: Ctx) {
        var n = 0
        for (e in c.doc.select(DATA_SELECTOR)) {
            for (name in DATA_ATTRS) {
                val v = e.attr(name).trim()
                if (v.isEmpty() || !DATA_PATH.matches(v) || !DATA_PATH_HINT.containsMatchIn(v) || STATIC_ASSET.containsMatchIn(v)) continue
                if (n++ >= 12) return
                c.frame(v)
            }
        }
    }

    /** JetFilmizle teması: .player-source-btn[data-source-index][data-player-type] + film_id → POST jetplayer (iframe döner). */
    private suspend fun sourceButtons(c: Ctx) {
        if (c.depth > 0) return
        val btns = c.doc.select("[data-source-index][data-player-type]").take(8)
        if (btns.isEmpty()) return
        val filmId = c.doc.selectFirst("input[name=film_id]")?.attr("value")?.takeIf { it.isNotBlank() } ?: return
        val endpoint = endpointCache["btn:" + c.origin] ?: run {
            val found = ownScripts(c, 10).firstNotNullOfOrNull { JET_ENDPOINT.find(it)?.groupValues?.get(1) } ?: "jetplayer"
            endpointCache["btn:" + c.origin] = found
            found
        }
        val baseHref = c.doc.selectFirst("base[href]")?.attr("href")?.takeIf { it.startsWith("http") } ?: c.loc
        val url = Sel.absolutize(baseHref, endpoint)
        val seen = HashSet<String>()
        for (b in btns) {
            val idx = b.attr("data-source-index")
            val type = b.attr("data-player-type")
            if (!seen.add("$type/$idx")) continue
            val form = "film_id=" + URLEncoder.encode(filmId, "UTF-8") + "&source_index=" + URLEncoder.encode(idx, "UTF-8") + "&player_type=" + URLEncoder.encode(type, "UTF-8")
            val t = fetch(url, c.loc, "POST", form, mapOf("Origin" to c.origin))?.body ?: continue
            IFRAME_SRC.find(t)?.groupValues?.get(1)?.let { c.frame(it) }
        }
    }

    /** Alpine/Laravel teması: x-data="bx(JSON.parse('[{i,s}]'))" + csrf meta → POST /px {i,s} → {"u":"oynatıcı adresi"}. */
    private suspend fun signedSources(c: Ctx) {
        if (c.depth > 0) return
        c.doc.selectFirst("[x-data^=\"bx(\"]") ?: return
        // Oturum çerezi ve csrf belirteci aynı yanıttan alınmalı: sayfa bir kez daha indirilir
        val page = fetch(c.loc, c.referer) ?: return
        val token = CSRF_META.find(page.body)?.groupValues?.get(1) ?: return
        val xd = org.jsoup.Jsoup.parse(page.body, c.loc).selectFirst("[x-data^=\"bx(\"]")?.attr("x-data") ?: return
        val raw = Regex("JSON\\.parse\\('(.*)'\\)").find(xd)?.groupValues?.get(1) ?: return
        val items = json(raw.replace("\\u0022", "\"").replace("&quot;", "\"")) as? List<*> ?: return
        val endpoint = endpointCache["bx:" + c.origin] ?: run {
            val found = (ownScripts(c, 6) + assetScripts(c, page.body)).firstNotNullOfOrNull { BX_ENDPOINT.find(it)?.groupValues?.get(1) } ?: "/px"
            endpointCache["bx:" + c.origin] = found
            found
        }
        val cookie = page.cookie.split(Regex("[;,]\\s*")).filter { COOKIE_PAIR.matches(it) && !COOKIE_ATTR.matches(it) }.joinToString("; ")
        for (it in items.take(3)) {
            val m = it as? Map<*, *> ?: continue
            val i = m["i"]?.toString()?.removeSuffix(".0") ?: continue
            val sg = m["s"]?.toString() ?: continue
            val extra = linkedMapOf("X-CSRF-TOKEN" to token, "Accept" to "application/json", "Origin" to c.origin)
            if (cookie.isNotEmpty()) extra["Cookie"] = cookie
            val res = fetch(Sel.absolutize(c.loc, endpoint), c.loc, "POST", "i=" + URLEncoder.encode(i, "UTF-8") + "&s=" + URLEncoder.encode(sg, "UTF-8"), extra) ?: continue
            ((json(res.body) as? Map<*, *>)?.get("u") as? String)?.let { c.frame(it) }
        }
    }

    /** Sayfaya betikle yüklenen, aynı alan adındaki build/assets altındaki .js dosyaları (inline yükleyicide adı geçer). */
    private suspend fun assetScripts(c: Ctx, body: String): List<String> {
        val out = ArrayList<String>()
        for (p in ASSET_JS.findAll(body).map { it.value }.distinct().take(6)) {
            val src = c.origin + p
            out += scriptCache[src] ?: (fetch(src, c.loc)?.body ?: continue).also { scriptCache[src] = it }
        }
        return out
    }

    /** data-link + data-hash + data-querytype düğmeleri → POST /ajax/service (videoGet): JSON'daki api_iframe. */
    private suspend fun linkButtons(c: Ctx) {
        if (c.depth > 0) return
        val btns = c.doc.select("[data-link][data-hash][data-querytype]").take(6)
        if (btns.isEmpty()) return
        val endpoint = endpointCache["lnk:" + c.origin] ?: run {
            val found = ownScripts(c, 12).firstNotNullOfOrNull { LINK_ENDPOINT.find(it)?.groupValues?.get(1) } ?: "/ajax/service"
            endpointCache["lnk:" + c.origin] = found
            found
        }
        for (b in btns) {
            val form = "link=" + URLEncoder.encode(b.attr("data-link"), "UTF-8") + "&hash=" + URLEncoder.encode(b.attr("data-hash"), "UTF-8") +
                "&querytype=" + URLEncoder.encode(b.attr("data-querytype"), "UTF-8") + "&type=videoGet"
            val res = fetch(Sel.absolutize(c.loc, endpoint), c.loc, "POST", form, mapOf("Origin" to c.origin, "Accept" to "application/json, text/javascript, */*; q=0.01")) ?: continue
            val root = json(res.body) as? Map<*, *> ?: continue
            (root["api_iframe"] as? String)?.trim()?.takeIf { it.startsWith("http") || it.startsWith("//") || it.startsWith("/") }?.let { c.frame(it) }
        }
    }

    /** FastPlay / SPG oynatıcı sarmalayıcısı: SPG.cerceve("kimlik","veri","anahtar") XOR ile iç çerçeve; FSP.stream + X-Sp kanıtı. */
    private fun fastPlay(c: Ctx) {
        if ("SPG" !in c.body && "FSP" !in c.body) return
        SPG_FRAME.find(c.body)?.let { m ->
            val a = Dec.latin(m.groupValues[1].replace("\\/", "/")) ?: return@let
            val k = Dec.latin(m.groupValues[2].replace("\\/", "/")) ?: return@let
            if (k.isEmpty()) return@let
            val u = buildString { a.forEachIndexed { i, ch -> append((ch.code xor k[i % k.length].code).toChar()) } }.substringBefore('|')
            if (u.startsWith("http")) c.frame(u)
        }
        val stream = FSP_STREAM.find(c.body)?.groupValues?.get(1)?.replace("\\/", "/") ?: return
        val full = Sel.absolutize(c.loc, stream)
        val extra = LinkedHashMap<String, String>()
        SPG_A.find(c.body)?.let { m ->
            val sp = m.groupValues[1]
            val n = m.groupValues[2].toLong() + 1
            if (sp.isNotEmpty() && n > 1) {
                val r = java.lang.Long.toString((Math.random() * 2176782336.0).toLong(), 36)
                var h = 2166136261L
                for (ch in "$sp|$n|$r") { h = h xor ch.code.toLong(); h = (h * 16777619L) and 0xFFFFFFFFL }
                extra["X-Sp"] = "$n.$r." + java.lang.Long.toString(h, 16)
            }
        }
        c.stream(full, c.origin + "/", true, extra)
    }

    /** Yeni RapidVid: window._p8='<ters base64 + kaydırma>' → JSON {cm: "ana liste adresi"}. */
    private fun p8Player(c: Ctx) {
        val m = P8.find(c.body) ?: return
        val rev = Dec.latin(m.groupValues[2].reversed()) ?: return
        val shifted = buildString { rev.forEachIndexed { i, ch -> append((ch.code - ("K9L"[i % 3].code % 5 + 1)).toChar()) } }
        val root = json(RecipeEngine.decodeB64(shifted) ?: return) as? Map<*, *> ?: return
        val u = (root["cm"] as? String)?.takeIf { it.startsWith("http") } ?: (root["tm"] as? String)?.takeIf { it.startsWith("http") } ?: return
        c.stream(u, c.origin + "/", true)
    }

    /** Oynatıcı betiğinde değişkene yazılmış akış adresi: var src="https://…" + hls.js/video.js, player.src([{src:"/v/…mp4"}]) (Sibnet). */
    private fun scriptVar(c: Ctx) {
        if (!SCRIPT_PLAYER.containsMatchIn(c.body)) return
        SCRIPT_VAR.find(c.body)?.groupValues?.get(1)?.let { u ->
            if (!NOT_VIDEO_EXT.containsMatchIn(u) && !Ads.isHint(u) && !Ads.isNetwork(u)) c.stream(u, c.loc, !MP4_URL.containsMatchIn(u))
        }
        PLAYER_SRC.find(c.body)?.groupValues?.get(1)?.let { u -> c.stream(Sel.absolutize(c.loc, u), c.loc, !u.contains(".mp4")) }
    }

    // ---------------- 8. Gömülü oynatıcı aileleri (motor 18) ----------------
    // Hiçbiri captcha/bot doğrulamasına dokunmaz; doğrulama isteyen oynatıcılar sessizce atlanır.

    /** oynatloload / verseneload: sayfadaki __ULTRA_EAUTH jetonu ile /api/video-bilgi/<kimlik> uçundan ana liste. */
    private suspend fun ultraEmbed(c: Ctx) {
        val token = ULTRA_EAUTH.find(c.body)?.groupValues?.get(1) ?: return
        val id = LAST_SEGMENT.find(c.loc.substringBefore('#').substringBefore('?'))?.groupValues?.get(1) ?: return
        val res = fetch(c.origin + "/api/video-bilgi/" + id + "?eauth=" + URLEncoder.encode(token, "UTF-8"), c.loc, "GET", null,
            mapOf("Origin" to c.origin, "Accept" to "application/json")) ?: return
        val root = json(res.body) as? Map<*, *> ?: return
        (root["src"] as? String)?.let { c.stream(it, c.origin + "/", true) }
        for (s in (root["sources"] as? List<*>).orEmpty()) {
            val f = ((s as? Map<*, *>)?.get("file") as? String) ?: continue
            c.stream(f, c.origin + "/", ".m3u8" in f)
        }
    }

    /**
     * botum-player gömülüsü (ultrahdfilmizle): sayfa betiği `/embed/<kimlik>/k/<jeton>/resolve` ucundan kaynakları alır, gömen sitenin
     * alan adını `a` ile bildirir. Uç `{"sources":[{"file":"…","type":"hls"}]}` verir; içerik kaynakta kapalıysa yalnız fragman döner
     * (`error` + `trailer`), o zaman akış yoktur. Tıklama gerektirmez.
     */
    private suspend fun botumEmbed(c: Ctx) {
        val path = BOTUM_RESOLVE.find(c.body)?.groupValues?.get(1) ?: return
        val ancestor = RecipeEngine.hostOf(c.referer).takeIf { it.isNotEmpty() && it != RecipeEngine.hostOf(c.loc) }
        val res = fetch(c.origin + path + (if (ancestor != null) "?a=" + URLEncoder.encode(ancestor, "UTF-8") else ""), c.loc, "GET", null,
            mapOf("Accept" to "application/json")) ?: return
        val root = json(res.body) as? Map<*, *> ?: return
        for (s in (root["sources"] as? List<*>).orEmpty()) {
            val m = s as? Map<*, *> ?: continue
            val f = (m["file"] as? String)?.takeIf { it.startsWith("http") } ?: continue
            c.stream(f, c.origin + "/", (m["type"] as? String) == "hls" || ".m3u8" in f)
        }
    }

    /** vidrame: JW kurulumunda file:(function(d,k){…})([sayılar],"anahtar") → XOR ile ana liste. */
    private fun vidrame(c: Ctx) {
        val m = VIDRAME.find(c.body) ?: return
        val arr = (json(m.groupValues[1]) as? List<*>)?.map { (it as? Number)?.toInt() ?: return } ?: return
        val u = Dec.vidrame(arr, m.groupValues[2])
        if (u.startsWith("http") && u.none { it.isWhitespace() || it.code > 126 }) c.stream(u, c.origin + "/", true)
    }

    /** ok.ru: videoembed/<kimlik> sayfasında POST /dk cmd=videoPlayerMetadata. */
    private suspend fun okRuApi(c: Ctx) {
        val id = OK_EMBED.find(c.loc)?.groupValues?.get(1) ?: return
        if (!OK_HINT.containsMatchIn(c.body) && !OK_HOST.containsMatchIn(c.origin.substringAfter("://"))) return
        val res = fetch(c.origin + "/dk", c.loc, "POST", "cmd=videoPlayerMetadata&mid=$id", mapOf("Origin" to c.origin)) ?: return
        val root = json(res.body) as? Map<*, *> ?: return
        fun abs(u: String) = if (u.startsWith("//")) "https:$u" else u
        for (k in listOf("hlsManifestUrl", "hlsMasterPlaylistUrl")) (root[k] as? String)?.takeIf { it.isNotBlank() }?.let { c.stream(abs(it), c.origin + "/", true) }
        val vids = (root["videos"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }.filter { (it["name"] as? String)?.lowercase() in OK_QUALITY }
        for (v in vids.sortedByDescending { OK_QUALITY[(it["name"] as String).lowercase()] ?: 0 }) (v["url"] as? String)?.let { c.stream(abs(it), c.origin + "/", false) }
    }

    /**
     * Vidmoly: JW `sources:[{file:"…"}]`. Sayfa boş ya da kapıdaysa (.to) aynı kimlik .biz / .net üzerinden de denenir;
     * kapı (location.replace + oturum çerezi) normal yönlendirme gibi izlenir.
     */
    private suspend fun vidmoly(c: Ctx) {
        fun take(body: String, origin: String): Boolean {
            val u = JW_FILE.find(body)?.groupValues?.get(1)?.replace("\\/", "/") ?: return false
            if (u.contains(".mpd") || u.contains(".smil") || !u.startsWith("http")) return false
            c.stream(u, "$origin/", u.contains(".m3u8"))
            return true
        }
        if (take(c.body, c.origin)) return
        val id = VIDMOLY_EMBED.find(c.loc)?.groupValues?.get(1) ?: return
        if ("vidmoly" !in c.origin) return
        for (tld in listOf("biz", "net")) {
            val u = "https://vidmoly.$tld/embed-$id.html"
            if (u == c.loc) continue
            val h = LinkedHashMap(headersFor(u)); h["Sec-Fetch-Dest"] = "iframe"
            val r0 = runCatching { http.fetch(HttpRequest(u, "GET", h)) }.getOrNull()?.takeIf { it.code < 400 } ?: continue
            val r = followGate(r0, u, h)
            if (take(r.body, ORIGIN.find(r.url.ifBlank { u })?.value ?: "https://vidmoly.$tld")) return
        }
    }

    /** VidHide / FileLions / StreamWish ailesi: `var links = {"hls4":…,"hls3":…,"hls2":…}` ya da sources:[{file}] (paketli betik açılmış metinlerde). */
    private fun linksVar(c: Ctx) {
        for (t in c.texts.take(8)) {
            val obj = LINKS_VAR.find(t)?.groupValues?.get(1)
            var u: String? = null
            if (obj != null) for (k in listOf("hls4", "hls3", "hls2")) {
                u = Regex("[\"']?$k[\"']?\\s*:\\s*[\"']([^\"']+)[\"']").find(obj)?.groupValues?.get(1)?.replace("\\/", "/")
                if (u != null) break
            }
            if (u == null && "sources" in t) u = JW_FILE.find(t)?.groupValues?.get(1)?.replace("\\/", "/")?.takeIf { LINKS_SOURCE_HINT.containsMatchIn(c.body) || obj != null }
            if (u == null || u.contains(".smil") || u.contains(".mpd")) continue
            val full = Sel.absolutize(c.loc, u)
            if (!full.startsWith("http")) continue
            c.stream(full, c.origin + "/", !full.contains(".mp4"))
            return
        }
    }

    /** hgcloud/hglink gibi yükleyici kabuğu ("Page is loading…" + /main.js) ham HTML'de akış taşımaz; aynı yol hanerix.com'da düz sayfadır. */
    private fun wishShell(c: Ctx) {
        if (c.body.length > 4096 || !WISH_LOADING.containsMatchIn(c.body)) return
        val path = Regex("^https?://[^/]+(/e/[A-Za-z0-9_-]+)").find(c.loc)?.groupValues?.get(1) ?: return
        c.frame("https://hanerix.com$path")
    }

    /** turbovid (apkey/xxid + juice anahtarı XOR) ve turboviplay (urlPlay / data-hash doğrudan adres). */
    private suspend fun turbo(c: Ctx) {
        TURBO_PLAY.find(c.body)?.groupValues?.get(1)?.let { u ->
            c.stream(if (u.startsWith("//")) "https:$u" else u, c.origin + "/", !u.contains(".mp4"))
        }
        val m = TURBO_KEYS.find(c.body) ?: return
        val xh = mapOf("X-Requested-With" to "XMLHttpRequest")
        val key = JUICE_KEY.find(fetch(c.origin + "/api/cucked/juice_key", c.loc, "GET", null, xh)?.body ?: return)?.groupValues?.get(1) ?: return
        val data = JUICE_DATA.find(fetch(c.origin + "/api/cucked/the_juice/?" + m.groupValues[1] + "=" + m.groupValues[2], c.loc, "GET", null, xh)?.body ?: return)?.groupValues?.get(1) ?: return
        val u = Dec.xorHex(data, key) ?: return
        if (u.startsWith("http") && u.none { it.isWhitespace() || it.code > 126 }) c.stream(u, c.origin + "/", !u.contains(".mp4"))
    }

    /** Abyss / Hydrax: `datas` base64 JSON → md5 anahtarlı AES-256-CTR → mp4 kaynakları (sora jetonu). */
    private fun abyss(c: Ctx) {
        val b64 = ABYSS_DATAS.find(c.body)?.groupValues?.get(1) ?: return
        val raw = RecipeEngine.decodeB64Bytes(b64) ?: return
        val d = json(String(raw, Charsets.UTF_8)) as? Map<*, *> ?: return
        for (u in Dec.abyss(d)) c.stream(u, c.origin + "/", u.contains(".m3u8"))
    }

    /**
     * WordPress bölüm oynatıcısı (dizipod): `[data-post-id]` taşıyan oynatıcı kutusu + betikteki `action=get_episode_player`
     * benzeri eylem → admin-ajax'tan dönen iframe çerçeve olarak izlenir.
     */
    private suspend fun episodePlayer(c: Ctx) {
        val el = c.doc.select("[data-post-id]").firstOrNull { (it.id() + " " + it.className()).contains("player", true) } ?: return
        val pid = el.attr("data-post-id").trim().takeIf { it.isNotEmpty() } ?: return
        val scripts = listOf(c.body) + ownScripts(c, 6)
        val actions = LinkedHashSet<String>()
        for (t in scripts) {
            EP_ACTION.findAll(t).take(8).forEach { actions += it.groupValues[1] }
            EP_ACTION_Q.findAll(t).take(8).forEach { actions += it.groupValues[1] }
        }
        actions.remove("doo_player_ajax")
        if (actions.isEmpty()) return
        val ajax = scripts.firstNotNullOfOrNull { ADMIN_AJAX.find(it)?.groupValues?.get(1) }?.replace("\\/", "/")?.let { Sel.absolutize(c.loc, it) }
            ?: (c.origin + "/wp-admin/admin-ajax.php")
        val xh = mapOf("X-Requested-With" to "XMLHttpRequest", "Accept" to "application/json, text/javascript, */*; q=0.01")
        for (a in actions.take(3)) {
            val q = "action=" + URLEncoder.encode(a, "UTF-8") + "&post_id=" + URLEncoder.encode(pid, "UTF-8")
            val res = fetch(ajax + (if ('?' in ajax) "&" else "?") + q, c.loc, "GET", null, xh) ?: fetch(ajax, c.loc, "POST", q, xh) ?: continue
            val root = json(res.body) as? Map<*, *> ?: continue
            val data = root["data"]
            val text = when (data) {
                is String -> data
                is Map<*, *> -> listOf("iframe", "url", "src", "embed", "embed_url", "link").firstNotNullOfOrNull { data[it] as? String }
                else -> null
            } ?: continue
            val u = (if (text.contains("<iframe", true)) IFRAME_SRC.find(text)?.groupValues?.get(1) else text.trim().takeIf { it.startsWith("http") || it.startsWith("//") }) ?: continue
            c.frame(u.replace("\\/", "/"))
        }
    }

    /**
     * Resmi kanal sitelerinin canlı yayın sayfası: betik değişkeni (`var liveUrl = "…m3u8"`), data-* niteliği ya da JSON'daki
     * doğrudan HLS adresi. Sayfa güvenli jeton ucunu (securevideotoken…/secure?url=) kullanıyorsa imzalı adres o uçtan alınır.
     */
    private suspend fun liveHls(c: Ctx) {
        if (c.depth > 1) return
        val found = LinkedHashSet<String>()
        fun add(raw: String) {
            val u = Sel.absolutize(c.loc, raw.trim().replace("\\/", "/").replace("\\u0026", "&").replace("&amp;", "&"))
            if (u.startsWith("http") && u.none { it.isWhitespace() } && u.length < 2048 && !Ads.isHint(u) && !Ads.isNetwork(u)) found += u
        }
        LIVE_DATA.findAll(c.body).take(12).forEach { add(it.groupValues[1]) }
        for (t in c.texts.take(4)) LIVE_VAR.findAll(t).take(6).forEach { add(it.groupValues[1]) }
        val tok = TOKEN_ENDPOINT.find(c.body)?.groupValues?.get(1)
        if (tok != null) {
            val explicit = TOKEN_URL_ARG.findAll(c.body).take(3).map { java.net.URLDecoder.decode(it.groupValues[1], "UTF-8") }.toList()
            explicit.forEach { add(it) }
            val cands = LinkedHashSet<String>(explicit.filter { it in found })
            found.filterTo(cands) { it.contains(".m3u8") && "?st=" !in it }
            for (u in cands.take(3)) {
                val r = fetch(tok + "?url=" + URLEncoder.encode(u, "UTF-8"), c.loc) ?: continue
                val signed = TOKEN_URL.find(r.body)?.groupValues?.get(1)?.replace("\\/", "/")?.replace("\\u0026", "&") ?: continue
                c.stream(signed, c.origin + "/", true)
                found.remove(u)
            }
        }
        for (u in found) c.stream(u, c.origin + "/", !u.contains(".mp4"))
    }

    // ---------------- 6. Canlı yayın şablonları ----------------

    /** ROYAL: oynatıcı sayfasında `domainUrl:"https://…"` → {"baseurl": …} → baseurl/<kimlik>/mono.m3u8 */
    private suspend fun royal(c: Ctx) {
        val id = LIVE_ID.find(c.loc)?.groupValues?.get(1) ?: return
        val dom = DOMAIN_URL.find(c.body)?.groupValues?.get(1) ?: return
        val root = json(fetch(dom, c.loc)?.body ?: return) as? Map<*, *> ?: return
        val baseUrl = (root["baseurl"] as? String)?.trimEnd('/') ?: return
        c.stream("$baseUrl/$id/mono.m3u8", c.origin + "/", true)
    }

    /**
     * TRGoals/InatTV şablonu: kanal kartında data-target + data-source bulunur ("viptv"/"vip": kanal kimliği,
     * "m3u8": doğrudan adres). Kart adresi sayfa adresine #pevekch=hedef:kimlik eklenerek kurulur.
     */
    fun liveCardUrl(el: Element, loc: String): String? {
        val page = loc.substringBefore('#')
        var target = el.attr("data-target").trim()
        var src = el.attr("data-source").trim()
        if (src.startsWith("[")) {
            val first = (json(src) as? List<*>)?.firstOrNull() as? Map<*, *> ?: return null
            src = (first["link"] as? String)?.trim().orEmpty()
            target = (first["tip"] as? String)?.trim()?.ifEmpty { null } ?: "viptv"
        }
        if (src.isEmpty()) return null
        return when {
            (target == "viptv" || target == "vip") && LIVE_KEY.matches(src) -> "$page#pevekch=$target:$src"
            target == "m3u8" && src.startsWith("http") -> "$page#pevekch=m3u8:" + URLEncoder.encode(src, "UTF-8")
            else -> null
        }
    }

    /** `#pevekch=` adresli kanal: ana sayfadaki phptojs ayarıyla auth.php'den {URL,TOKEN} alınır, usertoken/pl başlıklarıyla akar. */
    suspend fun liveChannel(pageUrl: String): List<StreamLink>? {
        val m = LIVE_FRAG.find(pageUrl) ?: return null
        val target = m.groupValues[1]
        val id = java.net.URLDecoder.decode(m.groupValues[2], "UTF-8")
        val page = pageUrl.substringBefore('#')
        val origin = ORIGIN.find(page)?.value ?: return emptyList()
        val hdr = mapOf("Origin" to origin)
        if (target == "m3u8") return listOf(StreamLink(id, "$origin/", RecipeEngine.isM3u8(id), RecipeEngine.qualityOf(id), page, hdr))
        val html = fetch(page, "$origin/")?.body ?: return emptyList()
        val cfg = PHPTOJS.find(html)?.groupValues?.get(1).orEmpty()
        val server = Regex("['\"]stream_server_cdn_url['\"]\\s*:\\s*['\"]([^'\"]*)['\"]").find(cfg)?.groupValues?.get(1) ?: "/"
        val site = Regex("['\"]site_name['\"]\\s*:\\s*['\"]([^'\"]*)['\"]").find(cfg)?.groupValues?.get(1).orEmpty()
        val auth = if (server.startsWith("http")) server.trimEnd('/') + "/auth.php" else origin + "/" + server.trim('/').let { if (it.isEmpty()) "" else "$it/" } + "auth.php"
        val form = (if (target == "vip") "id=" else "channel=") + URLEncoder.encode(id, "UTF-8")
        val res = fetch(auth, "$origin/", "POST", form, mapOf("Origin" to origin, "Accept" to "application/json, text/javascript, */*; q=0.01")) ?: return emptyList()
        val j = json(res.body) as? Map<*, *> ?: return emptyList()
        val url = (j["URL"] as? String)?.takeIf { it.startsWith("http") } ?: return emptyList()
        val token = (j["TOKEN"] as? String).orEmpty()
        val h = LinkedHashMap<String, String>(hdr)
        if (token.isNotEmpty() && token.length <= 2048 && token.none { it == '\n' || it == '\r' }) {
            h["usertoken"] = token
            if (site.isNotEmpty()) h["pl"] = site
        }
        // Liste gerçekten HLS mi? (değilse akış verilmez)
        val pl = fetch(url, "$origin/", "GET", null, h) ?: return emptyList()
        if (!pl.body.trimStart().startsWith("#EXTM3U")) return emptyList()
        return listOf(StreamLink(pl.url.ifBlank { url }, "$origin/", true, RecipeEngine.qualityOf(url), page, h))
    }

    companion object {
        private val ORIGIN = Regex("^https?://[^/]+")
        private val BOTUM_RESOLVE = Regex("[\"'](/embed/[A-Za-z0-9_./-]+/resolve)[\"']")
        private val ULTRA_EAUTH = Regex("__ULTRA_EAUTH\\s*=\\s*\"([^\"]+)\"")
        private val LAST_SEGMENT = Regex("/([A-Za-z0-9_-]{3,64})/?$")
        private val VIDRAME = Regex("file\\s*:\\s*\\(function\\(d,k\\)\\{[\\s\\S]*?\\}\\)\\s*\\(\\s*(\\[[^\\]]+\\])\\s*,\\s*['\"]([^'\"]+)['\"]\\s*\\)")
        private val OK_EMBED = Regex("^https?://[^/]+/videoembed/(\\d{5,20})")
        private val OK_HINT = Regex("OKVideo|videoPlayerMetadata")
        private val OK_HOST = Regex("(?:^|\\.)(?:ok\\.ru|odnoklassniki\\.ru)$")
        private val JW_FILE = Regex("sources\\s*:\\s*\\[\\s*\\{\\s*[\"']?file[\"']?\\s*:\\s*[\"']([^\"']+)[\"']")
        private val VIDMOLY_EMBED = Regex("^https?://[^/]+/embed-([a-z0-9]{8,16})\\.html")
        private val LINKS_VAR = Regex("(?:var|let|const)\\s*links\\s*=\\s*(\\{[^;]+\\})")
        private val LINKS_SOURCE_HINT = Regex("jwplayer|jwSetup|setup\\(", RegexOption.IGNORE_CASE)
        private val WISH_SHELL = Regex("^(https?://)(?:www\\.)?(?:hgcloud\\.to|hglink\\.to|dhcplay\\.com)/")
        private val WISH_LOADING = Regex("Page is loading", RegexOption.IGNORE_CASE)
        private val GATE_REPLACE = Regex("(?:window\\.)?location\\.replace\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)")
        private val TURBO_PLAY = Regex("(?:urlPlay|data-hash)\\s*=\\s*['\"]((?:https?:)?//[^\"']+)['\"]")
        private val TURBO_KEYS = Regex("const\\s+apkey\\s*=\\s*\"([^\"]+)\"[\\s\\S]{0,600}?const\\s+xxid\\s*=\\s*\"([^\"]+)\"")
        private val JUICE_KEY = Regex("\"juice\"\\s*:\\s*\"([^\"]+)\"")
        private val JUICE_DATA = Regex("\"data\"\\s*:\\s*\"([0-9a-fA-F]+)\"")
        private val ABYSS_DATAS = Regex("(?:const|var|let)\\s+datas\\s*=\\s*\"([A-Za-z0-9+/=_-]{40,})\"")
        private val EP_ACTION = Regex("action['\"]?\\s*[:=]\\s*['\"]([A-Za-z0-9_]*(?:episode|player)[A-Za-z0-9_]*)['\"]")
        private val EP_ACTION_Q = Regex("[?&]action=([A-Za-z0-9_]*(?:episode|player)[A-Za-z0-9_]*)")
        private val ADMIN_AJAX = Regex("['\"]((?:https?:)?[^'\"\\s?]*admin-ajax\\.php)['\"]")
        private val LIVE_DATA = Regex("\\sdata-[\\w-]+\\s*=\\s*[\"']((?:https?:)?//[^\"'\\s]+\\.m3u8[^\"'\\s]*)[\"']", RegexOption.IGNORE_CASE)
        private val LIVE_VAR = Regex("(?:(?:var|let|const)\\s+\\w*(?:url|src|source|stream|hls|link|file|live)\\w*\\s*=|[\"']\\w*(?:url|src|source|stream|hls|link|file|live)\\w*[\"']\\s*:)\\s*[\"']((?:https?:)?(?:\\\\?/){2}[^\"'\\s]+?\\.m3u8[^\"'\\s]*)[\"']", RegexOption.IGNORE_CASE)
        private val TOKEN_ENDPOINT = Regex("(https?://[^\\s\"'<>?]+/secure)\\?url=")
        private val TOKEN_URL_ARG = Regex("secure\\?url=(https?[^\"'&\\s]+)")
        private val TOKEN_URL = Regex("\"Url\"\\s*:\\s*\"([^\"]+)\"")
        private val ENC_URL = Regex("^(https?:)?//\\S+$")
        private val ENC_BLOB = Regex("\"ciphertext\"\\s*:\\s*\"([A-Za-z0-9+/=]+)\"\\s*,\\s*\"iv\"\\s*:\\s*\"([0-9a-fA-F]{32})\"\\s*,\\s*\"salt\"\\s*:\\s*\"([0-9a-fA-F]+)\"(?:\\s*\\}\\s*,\\s*\"k\"\\s*:\\s*\"([^\"]{4,200})\")?")
        private val PASS_CONST = Regex("[\"']([A-Za-z0-9]{40,300})[\"']")
        private val SRC_ARRAY = Regex("\"(?:sources|servers|players|embeds|alternatives|mirrors|videoAlternatives|iframes)\"\\s*:\\s*\\[")
        private val SRC_URL = Regex("\"(?:url|src|embed|embedUrl|embed_url|iframe|iframeUrl|iframe_url|iframeSrc|sourceUrl|source_url|playerUrl|player_url|link|file)\"\\s*:\\s*\"((?:https?:)?//[^\"\\s]{4,500})\"")
        private val STATIC_ASSET = Regex("\\.(js|css|png|jpe?g|gif|webp|svg|ico|woff2?|vtt|srt)(\\?|$)", RegexOption.IGNORE_CASE)
        private val TPL_OBJ = Regex("\\{[^{}]*\"template\"\\s*:\\s*\"([A-Za-z0-9+/=]{16,})\"[^{}]*\\}")
        private val TPL_LINK = Regex("\"(?:link|url|code|video)\"\\s*:\\s*\"([^\"]+)\"")
        private val TPL_SLUG = Regex("\"slug\"\\s*:\\s*\"([^\"]*)\"")
        private val TMD_SETUP = Regex("(https?:(?:\\\\?/){2}[^\"'\\s<>\\\\]*?(?:\\\\?/)tmdplayersetup[^\"'\\s<>]*?\\.js[^\"'\\s<>\\\\]*)")
        private val TMD_BASE = Regex("baseRequestUrl\\s*=\\s*['\"](https?://[^'\"]+)['\"]")
        private val TMD_TOKEN = Regex("['\"](https?://[^'\"?]+/webtv/secure)\\?")
        private val TMD_TAG = Regex("<div[^>]*data-vp=\\\\?[\"']tmdvpcontainer[^>]*>", RegexOption.IGNORE_CASE)
        private val BUILD_JS = Regex("https?:(?:\\\\?/){2}[^\"'\\s<>\\\\]*(?:player|live)[^\"'\\s<>\\\\]*(?:\\\\?/)js(?:\\\\?/)build\\.js", RegexOption.IGNORE_CASE)
        private val SITE_KEY = Regex("\\bsite\\s*:\\s*\\\\?\"([A-Za-z][A-Za-z0-9_]*)\\\\?\"\\s*,\\s*playerId")
        private val LIVE_LITERAL = Regex("[\"']([A-Z][A-Za-z0-9]{2,})[\"']")
        private val LIVE_TEST_KEY = Regex("(Test|Dev|Staging|Stage|Beta)$")
        private val LIVE_ARG = Regex("LiveBroadcastPlayer\\(\\s*[^\"')]*\\(\\s*[\"'](\\w+)[\"']\\s*\\)")
        private val LIVE_AREA = Regex("playerArea-(\\w+)")
        private val THIRD_PARTY = Regex("doubleclick|googletagmanager|prebid|pigeoon|gemius|facebook|analytics|polyfills|webpack", RegexOption.IGNORE_CASE)
        private val LIVE_CHUNK = Regex("canli|live|yayin|player", RegexOption.IGNORE_CASE)
        private val KEYED_FRAME = Regex("\"(?:iframeUrl|iframe_url|iframeSrc|iframe_src|embed_url|embedSrc|embed_src|playerUrl|player_url|sourceUrl|source_url|videoIframe)\"\\s*:\\s*\"((?:https?:)?//[^\"\\s]{6,500})\"")
        private val ESC_IFRAME = Regex("<iframe[^>]*?\\ssrc=\\\\+[\"']((?:[^\"'\\\\]|\\\\/)+)", RegexOption.IGNORE_CASE)
        private val YT_HOST = Regex("youtube(?:-nocookie)?\\.com|youtu\\.be", RegexOption.IGNORE_CASE)
        private val ONCLICK_FRAME = Regex("\\b(\\w*(?:player|video|film|embed|source|frame|server|kaynak)\\w*)\\s*\\(\\s*(?:this\\s*,\\s*)?['\"]((?:https?:)?//[^'\"\\s]+|/[^'\"\\s/][^'\"\\s]*)['\"]", RegexOption.IGNORE_CASE)
        private val ONCLICK_SKIP = Regex("trailer|fragman|share|login|report|cookie", RegexOption.IGNORE_CASE)
        private val PASS_VAR = Regex("(?:const|let|var)\\s+(?:pass(?:word|phrase)?|secret|key|k)\\s*=\\s*[\"']([^\"']{6,200})[\"']", RegexOption.IGNORE_CASE)
        private val HTML_VIDEO = Regex("(?:src|href|data-src|file)\\s*[=:]\\s*[\"'](https?://[^\"'\\s]+\\.(?:m3u8|mp4)[^\"'\\s]*)[\"']", RegexOption.IGNORE_CASE)
        private val DATA_VAR = Regex("(?:var|let|const)\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*[\\w$.()\\[\\]]*?(?:\\.dataset\\.([A-Za-z]\\w*)|getAttribute\\(\\s*['\"](data-[\\w-]+)['\"]\\s*\\)|\\.data\\(\\s*['\"]([\\w-]+)['\"]\\s*\\))")
        private val FETCH_CONCAT = Regex("fetch\\(\\s*(['\"])([^'\"]+)\\1\\s*\\+\\s*([\\s\\S]{1,300}?)\\)\\s*\\.then\\(")
        private val LITERAL = Regex("(['\"])([^'\"]*)\\1")
        private val ENC_CALL = Regex("encodeURIComponent\\(\\s*([A-Za-z_$][\\w$]*)\\s*\\)")
        private val TOKEN_SKIP = Regex("comment|search|like|rate|vote|report|track|stat|login|logout", RegexOption.IGNORE_CASE)
        private val DATA_ATTRS = listOf("data-hhs", "data-src", "data-url", "data-link", "data-embed", "data-iframe", "data-player", "data-video", "data-frame", "data-stream", "data-source", "data-file", "data-ply", "data-play", "data-player-url", "data-embed-url", "data-iframe-url", "data-video-url", "data-stream-url")
        private val DATA_SELECTOR = DATA_ATTRS.joinToString(", ") { "[$it]" }
        private val DATA_PATH = Regex("^(?:https?:)?//\\S+$|^/[^\\s/]\\S*$")
        private val DATA_PATH_HINT = Regex("embed|player|/ply/|/play|/vid/|/video|iframe|/e/|/v/|/watch|/stream|/source", RegexOption.IGNORE_CASE)
        private val JET_ENDPOINT = Regex("fetch\\(\\s*[\"']([^\"']+)[\"']\\s*,\\s*\\{\\s*method\\s*:\\s*[\"']POST[\"'][^`]{0,300}?body\\s*:\\s*`film_id=")
        private val CSRF_META = Regex("name=[\"']csrf-token[\"']\\s+content=[\"']([^\"']+)[\"']")
        private val BX_ENDPOINT = Regex("\\(\\s*[\"'](/[A-Za-z0-9/_-]{1,40})[\"']\\s*,\\s*\\{\\s*i\\s*:\\s*[\\w$]+\\.i\\s*,\\s*s\\s*:\\s*[\\w$]+\\.s\\s*\\}")
        private val ASSET_JS = Regex("/build/assets/[A-Za-z0-9_.-]+\\.js")
        private val COOKIE_PAIR = Regex("^\\s*[A-Za-z0-9_.%-]+=.+$")
        private val COOKIE_ATTR = Regex("^\\s*(?:path|expires|domain|max-age|samesite|secure|httponly)\\b.*$", RegexOption.IGNORE_CASE)
        private val LINK_ENDPOINT = Regex("url\\s*:\\s*[\"']([^\"']+)[\"']\\s*,\\s*dataType\\s*:\\s*[\"']json[\"']\\s*,\\s*data\\s*:\\s*\\{\\s*link\\s*:")
        private val SPG_FRAME = Regex("SPG\\.cerceve\\(\\s*\"[^\"]+\"\\s*,\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]+)\"")
        private val FSP_STREAM = Regex("FSP\\s*=\\s*\\{[\\s\\S]{0,400}?\\bstream\\s*:\\s*\"([^\"]+)\"")
        private val SPG_A = Regex("SPG_A\\s*=\\s*\\{[^}]*\"sp\"\\s*:\\s*\"([0-9a-fA-F]*)\"\\s*,\\s*\"spT\"\\s*:\\s*(\\d+)")
        private val SCRIPT_PLAYER = Regex("\\bHls\\b|hls\\.js|shaka|video\\.js|videojs|player\\.src\\(", RegexOption.IGNORE_CASE)
        private val SCRIPT_VAR = Regex("(?:var|let|const)\\s+(?:src|source|videoSrc|videoUrl|streamUrl|hlsUrl|hlsSrc|playUrl)\\s*=\\s*[\"'](https?://[^\"'\\s]{12,})[\"']")
        private val NOT_VIDEO_EXT = Regex("\\.(js|css|png|jpe?g|gif|svg|webp|vtt|srt|json)(\\?|$)", RegexOption.IGNORE_CASE)
        private val MP4_URL = Regex("\\.mp4(\\?|$)")
        private val PLAYER_SRC = Regex("player\\.src\\(\\s*\\[?\\s*\\{\\s*src\\s*:\\s*[\"']([^\"']+\\.(?:mp4|m3u8)[^\"']*)[\"']")
        private val P8 = Regex("window\\.(_p\\d+)\\s*=\\s*'([A-Za-z0-9+/=_-]{200,})'")
        private val DIZIBOX = Regex("/player/(?:king/king|moly/moly|haydi)\\.php")
        private val DIZIBOX_Q = Regex("((?:king|moly|haydi)\\.php)\\?(?!wmode)")
        private val VIDMOLY_W = Regex("^(https?://[^/]+)/w/([a-z0-9]{8,16})(?:[/?#]|$)")
        private val NP_GATE = Regex("\"gate\"\\s*:\\s*\\{\\s*\"n\"\\s*:\\s*\"([^\"]+)\"(?:\\s*,\\s*\"b\"\\s*:\\s*(\\d+))?")
        private val NP_SOURCES = Regex("\"sources\"\\s*:\\s*\\[(.*?)]\\s*,\\s*\"(?:subtitles|vast|download|track)\"", RegexOption.DOT_MATCHES_ALL)
        private val NP_SOURCES_ALL = Regex("\"sources\"\\s*:\\s*\\[(.*)]", RegexOption.DOT_MATCHES_ALL)
        private val NP_MASTER = Regex("\\{[^{}]*?\"master\"\\s*:\\s*\"([^\"]+)\"[^{}]*?\\}")
        private val DUBLAJ = Regex(",\"([^'\"]+)\",\"Türkçe")
        private val SOURCE_FILE = Regex("file\\\\?\":\\\\?\"([^\"]+)")
        private val DC_CALL = Regex("\\b(dc_\\w+|av)\\s*\\(\\s*(\\[[^\\]]*\\]|\"[^\"]*\"|'[^']*')\\s*\\)")
        private val QUOTED = Regex("[\"']([^\"']*)[\"']")
        private val HDC_SPLIT = Regex("=\\s*[A-Za-z0-9_$]+\\(\"([^\"]*)\"\\.split\\(\"([^\"]+)\"\\)\\)")
        private val FILE_LINK = Regex("file_link\\s*=\\s*[\"']([^\"']+)[\"']")
        private val V1 = Regex("return result\\}var .*?=.*?\\(\"(.*?)\"\\)")
        private val SLUG = Regex("/(?:embed|rplayer|playerr)/([^/?#]+)")
        private val SCX = Regex("\\bscx\\s*=\\s*\\{")
        private val IFRAME_SRC = Regex("<iframe[^>]+src=[\\\"']([^\\\"']+)", RegexOption.IGNORE_CASE)
        private val UNESCAPE = Regex("unescape\\(\\s*[\"']([^\"']+)[\"']\\s*\\)")
        private val REL_FILE = Regex("\"file\"\\s*:\\s*\"((?!https?:|//)[^\"\\s]{4,200})\"")
        private val STATIC_FILE = Regex("\\.(js|css|png|jpe?g|gif|webp|svg|ico|woff2?|vtt|srt|mp4|m3u8|php)(\\?|$)", RegexOption.IGNORE_CASE)
        private val EMBED_ID = Regex("^https?://[^/]+/embed/([A-Za-z0-9_-]{6,40})(?:[/?#]|$)")
        private val OK_VIDEOS = Regex("\"videos\"\\s*:\\s*(\\[[^\\]]*\\])")
        private val OK_QUALITY = mapOf("mobile" to 144, "lowest" to 240, "low" to 360, "sd" to 480, "hd" to 720, "full" to 1080, "quad" to 1440, "ultra" to 2160)
        private val MAILRU_EMBED = Regex("/video/embed/([A-Za-z0-9_/.-]+)")
        private val PIXEL_PATH = Regex("^https?://[^/]+/u/([A-Za-z0-9]{6,12})(?:[/?#]|$)")
        private val BEPLAYER = Regex("bePlayer\\(\\s*'([^']+)'\\s*,\\s*'(\\{[^}]+\\})'\\s*\\)")
        private val VIDEO_LOCATION = Regex("\"video_location\"\\s*:\\s*\"([^\"]+)\"")
        private val SCRIPT_B64 = Regex("(?:\\]\\s*=\\s*|\\s=\\s+|[:,\\[]\\s*)[\"']([A-Za-z0-9+/]{40,}={0,2})[\"']")
        private const val IFRAME_B64_PREFIX = "PGlmcmFtZSB"
        private val PART_KOD = Regex("(?:var|let|const)\\s+ilkpartkod\\s*=\\s*['\"]([^'\"]+)['\"]")
        private val GET_HASH = Regex("hash\\s*[:=]\\s*[\"']([A-Za-z0-9]{16,})[\"']")
        private val NONCE_VIDEO = Regex("nonces\\s*:\\s*\\{[^}]*video\\s*:\\s*[\"']([^\"']+)[\"']")
        private val NONCE_VIDEO_AJAX = Regex("videoAjax\\s*=\\s*\\{[^}]*nonce\\s*:\\s*[\"']([A-Za-z0-9]{6,32})[\"']")
        private val NONCE_ANY = Regex("[\"']?nonce[\"']?\\s*:\\s*[\"']([A-Za-z0-9]{6,32})[\"']")
        private val AJAX_URL = Regex("ajax_?url[\"']?\\s*[:=]\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val VIDEO_URL = Regex("videoUrl\"\\s*:\\s*\"([^\",]+)")
        private val VIDEO_SERVER = Regex("videoServer\"\\s*:\\s*\"([^\",]+)")
        private val LINKS_ARR = Regex("Links\"\\s*:\\s*\\[\"([^\"\\]]+)")
        private val STREAM_KEY = Regex("\"stream\"\\s*:\\s*\"(https?:[^\"]+)\"")
        private val CONST_SRC = Regex("const\\s+src\\s*=\\s*'([^']+)'")
        private val VIDEO_PARAM = Regex("[?&]video=(\\d+)")
        private val LIVE_ID = Regex("[?&]id=([A-Za-z0-9_-]{2,60})")
        private val DOMAIN_URL = Regex("domainUrl\\s*:\\s*[\"'](https?://[^\"']+)[\"']")
        private val LIVE_KEY = Regex("[0-9A-Za-z_-]{1,40}")
        private val LIVE_FRAG = Regex("#pevekch=([a-z0-9]+):(.+)$")
        private val PHPTOJS = Regex("var\\s+phptojs\\s*=\\s*\\{(.*?)\\};", RegexOption.DOT_MATCHES_ALL)
    }
}
