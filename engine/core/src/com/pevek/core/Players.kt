package com.pevek.core

/**
 * Yaygın gömülü oynatıcıların gizleme yöntemleri için saf yardımcılar.
 * Oynatıcılar alan adıyla değil sayfadaki izle tanınır; aynı oynatıcının yeni aynaları da yakalanır.
 * Yöntemler CloudStream'in açık kaynak çözücülerinden (recloudstream/cloudstream, extractors) öğrenildi.
 * Nuvio motorundaki (engine.js) karşılıklarıyla aynı mantıkta tutulmalıdır.
 */
object Players {
    /** DoodStream ailesi (dood.*, d000d, ds2play, vide0, myvidplay, playmogo…) */
    val DOOD = Regex("/pass_md5/[^'\"\\s<>]+")

    /** StreamTape ailesi: botlink').innerHTML = 'a' + ('xyz').substring(2) … */
    val TAPE = Regex("botlink'\\)\\.innerHTML\\s*=\\s*([^;\\n]+)")
    private val TAPE_PART = Regex("\\(?\\s*['\"]([^'\"]*)['\"]\\s*\\)?((?:\\.substring\\(\\s*\\d+\\s*(?:,\\s*\\d+\\s*)?\\))*)")
    private val SUBSTR = Regex("\\.substring\\(\\s*(\\d+)\\s*(?:,\\s*(\\d+)\\s*)?\\)")

    /** Voe ailesi: <script type="application/json">["şifreli"]</script> */
    val VOE = Regex("type=[\"']application/json[\"'][^>]*>\\s*\\[\\s*\"([^\"]{20,})\"")

    /** ContentX ailesi (contentx, hotlinger, playru, dplayer…): window.openPlayer('kimlik' */
    val OPEN_PLAYER = Regex("window\\.openPlayer\\(\\s*'([^']+)'")

    /** Dailymotion gömme adresi */
    val DAILYMOTION = Regex("dailymotion\\.com/(?:embed/)?video/([kx][A-Za-z0-9]+)|geo\\.dailymotion\\.com/player[^?]*\\?(?:[^#]*&)?video=([kx][A-Za-z0-9]+)")

    /** Sayfanın başka bir adrese JS ya da meta ile yönlenmesi (Voe vb.) */
    val REDIRECT = Regex("window\\.location(?:\\.href)?\\s*=\\s*[\"'](https?://[^\"']+)[\"']|http-equiv=[\"']refresh[\"'][^>]*url=([^\"'>\\s]+)", RegexOption.IGNORE_CASE)

    private val HEX = Regex("\\\\{1,2}x([0-9a-fA-F]{2})")

    /** StreamTape'in dize birleştirmesini hesaplar. */
    fun evalConcat(expr: String): String? {
        val sb = StringBuilder()
        var any = false
        for (m in TAPE_PART.findAll(expr)) {
            var s = m.groupValues[1]
            for (c in SUBSTR.findAll(m.groupValues[2])) {
                val a = c.groupValues[1].toInt().coerceAtMost(s.length)
                val b = c.groupValues[2].takeIf { it.isNotEmpty() }?.toInt()?.coerceIn(a, s.length)
                s = if (b != null) s.substring(a, b) else s.substring(a)
            }
            sb.append(s); any = true
        }
        return sb.toString().takeIf { any && it.startsWith("//") }
    }

    /** Voe şifresi: rot13 → işaretleri at → base64 → karakter kaydır (-3) → ters çevir → base64 → JSON */
    fun voeDecode(p: String): Map<*, *>? = runCatching {
        val r = p.map { c ->
            when (c) {
                in 'A'..'Z' -> ((c - 'A' + 13) % 26 + 'A'.code).toChar()
                in 'a'..'z' -> ((c - 'a' + 13) % 26 + 'a'.code).toChar()
                else -> c
            }
        }.joinToString("")
        var s = r
        for (pat in listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&")) s = s.replace(pat, "_")
        s = s.replace("_", "")
        val a = RecipeEngine.decodeB64(s) ?: return null
        val shifted = a.map { (it.code - 3).toChar() }.joinToString("").reversed()
        val json = RecipeEngine.decodeB64(shifted) ?: return null
        MiniJson.parse(json) as? Map<*, *>
    }.getOrNull()

    /** \x68\x74… biçimindeki kaçışları çözer (RapidVid, VidMoxy…). Değişmezse null. */
    fun unhex(t: String): String? {
        if (!t.contains("\\x")) return null
        val out = HEX.replace(t) { it.groupValues[1].toInt(16).toChar().toString() }
        return out.takeIf { it != t }
    }

    private const val ALPHA = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    /** Dood'un istediği 10 karakterlik rastgele ek. */
    fun randomToken(): String = buildString { repeat(10) { append(ALPHA[(Math.random() * ALPHA.length).toInt()]) } }
}
