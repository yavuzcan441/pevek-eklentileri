package com.pevek.core

import java.net.URLEncoder

/** Giriş sonrası oturum: yalnız çerez ve (varsa) jeton başlıkları. Şifre hiçbir yerde tutulmaz. */
data class AuthSession(val cookie: String = "", val headers: Map<String, String> = emptyMap()) {
    val isEmpty: Boolean get() = cookie.isBlank() && headers.isEmpty()
}

data class AuthResult(val ok: Boolean, val session: AuthSession? = null, val message: String = "")

/**
 * Kullanıcının kendi hesabıyla giriş (tarifteki `auth`). Nuvio motorundaki (engine.js) pevekLogin ile aynı kurallar:
 * adres/gövde yer tutucuları, JSON/form gövdesi, çerez ve jeton toplama, başarı ölçütü.
 */
object Auth {

    /** Yer tutucuyu doldurur: gövde JSON ise JSON kaçışı, değilse adres kodlaması. */
    fun fillBody(template: String, user: String, pass: String): String {
        val json = template.trimStart().let { it.startsWith("{") || it.startsWith("[") }
        fun enc(v: String) = if (json) jsonEscape(v) else URLEncoder.encode(v, "UTF-8")
        return template.replace("{user}", enc(user)).replace("{pass}", enc(pass))
    }

    private fun jsonEscape(s: String): String {
        val sb = StringBuilder()
        for (c in s) when {
            c == '"' -> sb.append("\\\"")
            c == '\\' -> sb.append("\\\\")
            c == '\n' -> sb.append("\\n")
            c == '\r' -> sb.append("\\r")
            c == '\t' -> sb.append("\\t")
            c < ' ' -> sb.append(String.format("\\u%04x", c.code))
            else -> sb.append(c)
        }
        return sb.toString()
    }

    /** "a=1; b=2" + "b=3" -> "a=1; b=3" (aynı ad sonrakiyle değişir). */
    fun mergeCookies(vararg lists: String?): String {
        val m = LinkedHashMap<String, String>()
        for (l in lists) {
            if (l.isNullOrBlank()) continue
            for (part in l.split(';')) {
                val p = part.trim()
                val i = p.indexOf('=')
                if (i > 0) m[p.substring(0, i).trim()] = p.substring(i + 1).trim()
            }
        }
        return m.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    @Suppress("UNCHECKED_CAST")
    private fun jsonPath(root: Any?, path: String): Any? {
        var cur: Any? = root
        for (k in path.split('.').filter { it.isNotEmpty() }) {
            cur = when (cur) {
                is Map<*, *> -> cur[k]
                is List<*> -> k.toIntOrNull()?.let { cur.getOrNull(it) }
                else -> null
            }
        }
        return cur
    }

    /** Girişi yapar. Başarısızsa [AuthResult.message] kullanıcıya gösterilecek Türkçe nedeni taşır. */
    suspend fun login(recipe: Recipe, http: HttpFetcher, user: String, pass: String): AuthResult {
        val rule = recipe.auth ?: return AuthResult(false, null, "Bu sitede giriş tanımlı değil.")
        if (user.isBlank() || pass.isEmpty()) return AuthResult(false, null, "E-posta ve şifre gerekli.")
        val base = recipe.baseUrl
        val url = rule.loginUrl.replace("{mainUrl}", base).let { if (it.startsWith("/")) base + it else it }
            .replace("{user}", URLEncoder.encode(user, "UTF-8")).replace("{pass}", URLEncoder.encode(pass, "UTF-8"))
        val body = rule.body?.let { fillBody(it, user, pass) }
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = Defaults.USER_AGENT
        headers["Accept"] = "application/json, text/plain, */*"
        headers["Referer"] = "$base/"
        headers["Origin"] = base
        headers.putAll(recipe.headers)
        if (body != null && rule.method == "POST") {
            val json = body.trimStart().let { it.startsWith("{") || it.startsWith("[") }
            headers["Content-Type"] = if (json) "application/json" else "application/x-www-form-urlencoded; charset=UTF-8"
        }
        headers.putAll(rule.headers)
        val res = runCatching { http.fetch(HttpRequest(url, rule.method, headers, body)) }
            .getOrElse { return AuthResult(false, null, "Siteye ulaşılamadı: ${it.message ?: it::class.java.simpleName}") }
        if (res.code >= 400) {
            return AuthResult(false, null, if (res.code == 401 || res.code == 403 || res.code == 422) "E-posta ya da şifre yanlış (HTTP ${res.code})." else "Giriş başarısız (HTTP ${res.code}).")
        }
        rule.check?.let { c ->
            if (!runCatching { Regex(c, RegexOption.IGNORE_CASE).containsMatchIn(res.body) }.getOrDefault(false)) {
                return AuthResult(false, null, "Giriş yanıtı beklenen ölçütü taşımıyor; e-posta ya da şifre yanlış olabilir.")
            }
        }
        val extra = LinkedHashMap<String, String>()
        rule.tokenPath?.let { path ->
            val tok = runCatching { jsonPath(MiniJson.parse(res.body), path) }.getOrNull()?.toString()?.takeIf { it.isNotBlank() }
            if (tok != null) {
                val line = rule.tokenHeader.replace("{token}", tok)
                val i = line.indexOf(':')
                if (i > 0) extra[line.substring(0, i).trim()] = line.substring(i + 1).trim()
            }
        }
        val session = AuthSession(mergeCookies(res.cookie), extra)
        if (rule.check == null && session.isEmpty) return AuthResult(false, null, "Giriş yanıtında oturum çerezi ya da jetonu gelmedi.")
        return AuthResult(true, session, "Giriş yapıldı.")
    }
}

/**
 * Oturum başlıklarını yalnız sitenin kendi alan adına giden isteklere ekleyen sarmalayıcı (çerez üçüncü taraflara sızmaz).
 * [session] her istekte çağrılır; null ya da boşsa istek aynen geçer.
 */
class SessionFetcher(
    private val inner: HttpFetcher,
    private val siteHost: () -> String,
    private val session: () -> AuthSession?,
) : HttpFetcher {
    override suspend fun fetch(request: HttpRequest): HttpResult {
        val s = session()
        val host = RecipeEngine.hostOf(request.url)
        val site = siteHost()
        if (s == null || s.isEmpty || site.isEmpty() || !(host == site || host.endsWith(".$site"))) return inner.fetch(request)
        val h = LinkedHashMap<String, String>(request.headers)
        val own = h.entries.firstOrNull { it.key.equals("Cookie", true) }
        if (own != null) h.remove(own.key)
        val cookie = Auth.mergeCookies(own?.value, s.cookie)
        if (cookie.isNotBlank()) h["Cookie"] = cookie
        s.headers.forEach { (k, v) -> if (h.keys.none { it.equals(k, true) }) h[k] = v }
        return inner.fetch(request.copy(headers = h))
    }
}
