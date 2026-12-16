package com.pevek.core

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/**
 * Oturum saklama: giriş yapılmış sitenin çerezi/jetonu (şifre değil) ve kullanıcının kendi doğrulamayı geçtiği siteler.
 * Veri yalnız bu uygulamanın SharedPreferences'ında durur.
 */
object PevekSessions {
    private fun prefs() = PevekSniffer.appContextOrNull()?.getSharedPreferences("pevek_oturum", Context.MODE_PRIVATE)

    fun save(id: String, s: AuthSession) {
        val h = MiniJson.stringify(s.headers, 0)
        prefs()?.edit()?.putString("$id.cookie", s.cookie)?.putString("$id.headers", h)?.apply()
    }

    fun clear(id: String) { prefs()?.edit()?.remove("$id.cookie")?.remove("$id.headers")?.apply() }

    fun saved(id: String): AuthSession? {
        val p = prefs() ?: return null
        val c = p.getString("$id.cookie", null) ?: return null
        @Suppress("UNCHECKED_CAST")
        val h = (runCatching { MiniJson.parse(p.getString("$id.headers", "{}") ?: "{}") }.getOrNull() as? Map<String, Any?>)
            ?.mapNotNull { (k, v) -> v?.let { k to it.toString() } }?.toMap() ?: emptyMap()
        return AuthSession(c, h).takeIf { !it.isEmpty }
    }

    fun markVerified(host: String) { prefs()?.edit()?.putBoolean("dogrulandi.$host", true)?.apply() }
    private fun verified(host: String) = prefs()?.getBoolean("dogrulandi.$host", false) == true

    /** İstek oturumu: kayıtlı giriş çerezi + (kullanıcı doğrulamayı geçtiyse) tarayıcıdaki site çerezleri. */
    fun get(id: String, mainUrl: String): AuthSession? {
        val saved = saved(id)
        val web = runCatching { CookieManager.getInstance().getCookie(mainUrl) }.getOrNull().orEmpty()
        val useWeb = web.isNotBlank() && (web.contains("cf_clearance") || verified(RecipeEngine.hostOf(mainUrl)))
        if (saved == null && !useWeb) return null
        return AuthSession(Auth.mergeCookies(if (useWeb) web else null, saved?.cookie), saved?.headers ?: emptyMap())
    }
}

/** Kullanıcıya gösterilen ekranlar: insan doğrulaması (sitenin kendi sayfası) ve hesap girişi. */
object PevekUi {
    private val asked = HashMap<String, Long>()

    private fun main(block: () -> Unit) { Handler(Looper.getMainLooper()).post { runCatching(block) } }

    /** Askıya alınabilen işi arka plan iş parçacığında başlatır; sonuç ana iş parçacığında verilir. */
    private fun <T> bg(work: suspend () -> T, done: (Result<T>) -> Unit) {
        Thread { work.startCoroutine(Continuation(EmptyCoroutineContext) { r -> main { done(r) } }) }.start()
    }

    /** CloudStream'in o an açık Activity'si (yoksa null). */
    private fun activity(): Activity? {
        runCatching {
            val c = Class.forName("com.lagradost.cloudstream3.CommonActivity")
            val inst = runCatching { c.getField("INSTANCE").get(null) }.getOrNull()
            (c.getMethod("getActivity").invoke(inst) as? Activity)?.let { return it }
        }
        return null
    }

    /**
     * Site, kendiliğinden geçilemeyen bir insan doğrulaması (Turnstile/captcha) istedi: sayfa kullanıcıya CloudStream'in
     * kendi tarayıcısında gösterilir; kullanıcı doğrulamayı kendisi geçer. Aynı site için 10 dakikada bir sorulur.
     */
    fun requestVerify(siteUrl: String) {
        val host = RecipeEngine.hostOf(siteUrl)
        val now = System.currentTimeMillis()
        synchronized(asked) {
            if (now - (asked[host] ?: 0L) < 10 * 60_000L) return
            asked[host] = now
        }
        main {
            val a = activity()
            if (a != null && !a.isFinishing) showVerify(a, siteUrl)
            else PevekSniffer.appContextOrNull()?.let {
                Toast.makeText(it, "$host insan doğrulaması istiyor: Eklenti ayarlarından (dişli) siteyi açıp doğrulamayı tamamlayın, sonra yeniden deneyin.", Toast.LENGTH_LONG).show()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun showVerify(ctx: Context, siteUrl: String) {
        val host = RecipeEngine.hostOf(siteUrl)
        val wv = WebView(ctx)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        // Doğrulama çerezi UA'ya bağlıdır: sonraki istekler de aynı UA ile gider (Defaults.USER_AGENT)
        wv.settings.userAgentString = Defaults.USER_AGENT
        runCatching { CookieManager.getInstance().setAcceptCookie(true); CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true) }
        wv.webViewClient = WebViewClient()
        wv.loadUrl(siteUrl)
        val h = (ctx.resources.displayMetrics.heightPixels * 0.62).toInt()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(ctx).apply {
                text = "Açılan sayfada insan doğrulamasını kendiniz tamamlayın. Sayfa açılınca \"Bitti\" düğmesine basın."
                setPadding(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8))
            })
            addView(wv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h))
        }
        AlertDialog.Builder(ctx)
            .setTitle("İnsan doğrulaması: $host")
            .setView(box)
            .setPositiveButton("Bitti") { _, _ ->
                runCatching { CookieManager.getInstance().flush() }
                PevekSessions.markVerified(host)
                Toast.makeText(ctx, "Doğrulama kaydedildi; içeriği yeniden açın.", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Kapat", null)
            .setOnDismissListener { runCatching { wv.stopLoading(); wv.destroy() } }
            .show()
    }

    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    /** Eklenti ayarları (dişli): her site için doğrulama sayfası ve (tarifte `auth` varsa) e-posta/şifre ile giriş. */
    fun showSettings(ctx: Context, recipes: List<Recipe>) {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(ctx, 20), dp(ctx, 8), dp(ctx, 20), dp(ctx, 8)) }
        for (r in recipes) {
            col.addView(TextView(ctx).apply { text = r.name; textSize = 18f; setPadding(0, dp(ctx, 14), 0, dp(ctx, 4)) })
            col.addView(Button(ctx).apply {
                text = "Siteyi aç / insan doğrulaması"
                setOnClickListener { showVerify(ctx, r.baseUrl) }
            })
            val rule = r.auth ?: continue
            val status = TextView(ctx)
            fun refresh() { status.text = if (PevekSessions.saved(r.id) != null) "Oturum açık (şifre saklanmaz)." else "Oturum açık değil." }
            refresh()
            val user = EditText(ctx).apply { hint = "E-posta"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; setSingleLine() }
            val pass = EditText(ctx).apply { hint = "Şifre"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; setSingleLine(); transformationMethod = android.text.method.PasswordTransformationMethod.getInstance() }
            col.addView(TextView(ctx).apply { text = "Kendi hesabınızla giriş (${RecipeEngine.hostOf(rule.loginUrl.replace("{mainUrl}", r.baseUrl).let { if (it.startsWith("/")) r.baseUrl + it else it })})" })
            col.addView(user); col.addView(pass); col.addView(status)
            col.addView(Button(ctx).apply {
                text = "Giriş yap"
                setOnClickListener {
                    val u = user.text.toString().trim(); val p = pass.text.toString()
                    status.text = "Giriş yapılıyor…"
                    bg({ Auth.login(r, NiceFetcher(), u, p) }) { out ->
                        // Şifre alanı hemen temizlenir; yalnız oturum çerezi saklanır
                        pass.setText("")
                        val res = out.getOrElse { AuthResult(false, null, "Giriş yapılamadı: ${it.message}") }
                        if (res.ok && res.session != null) { PevekSessions.save(r.id, res.session); refresh(); Toast.makeText(ctx, res.message, Toast.LENGTH_SHORT).show() }
                        else status.text = res.message
                    }
                }
            })
            col.addView(Button(ctx).apply { text = "Çıkış yap"; setOnClickListener { PevekSessions.clear(r.id); refresh() } })
        }
        AlertDialog.Builder(ctx).setTitle("Pêvek ayarları").setView(ScrollView(ctx).apply { addView(col) }).setPositiveButton("Kapat", null).show()
    }
}
