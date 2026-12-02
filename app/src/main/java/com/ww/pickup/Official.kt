package com.ww.pickup

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import org.json.JSONObject
import org.json.JSONTokener
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Official Taobao / Cainiao addresses and the hosts allowed to load inside the app. */
object Official {
    const val TAOBAO_IDENTITY =
        "https://pages-fast.m.taobao.com/wow/z/uniapp/1011717/last-mile-fe/end-collect-platform/identity-code"
    const val TAOBAO_PARCELS =
        "https://pages-fast.m.taobao.com/wow/z/uniapp/1100333/last-mile-fe/m-end-school-tab/home"
    const val CAINIAO_IDENTITY = "https://page.cainiao.com/cn-app-web/identity-code/index.html#/"

    /** Origins where the capture hook and reader are injected at document start. */
    val SCRIPT_ORIGINS = setOf(
        "https://*.taobao.com", "https://*.tmall.com", "https://*.cainiao.com", "https://*.alipay.com",
        "https://pages-fast.m.taobao.com", "https://pages.m.taobao.com", "https://h5.m.taobao.com",
        "https://page.cainiao.com", "https://market.m.taobao.com",
    )

    private val ROOTS = listOf("taobao.com", "tmall.com", "alipay.com", "cainiao.com", "alibaba.com")
    private val IMAGE_ROOTS = ROOTS + listOf("alicdn.com", "taobaocdn.com", "tbcdn.cn")

    private fun httpsHost(url: String?): String? {
        if (url.isNullOrEmpty() || url.length > 8192) return null
        val uri = try { Uri.parse(url) } catch (e: Exception) { return null }
        if (!"https".equals(uri.scheme, true) || uri.userInfo != null) return null
        if (uri.port != -1 && uri.port != 443) return null
        return uri.host?.lowercase(Locale.ROOT)
    }

    private fun under(host: String, roots: List<String>) = roots.any { host == it || host.endsWith(".$it") }

    fun isAllowed(url: String?): Boolean = httpsHost(url)?.let { under(it, ROOTS) } ?: false

    fun isImageAllowed(url: String?): Boolean = httpsHost(url)?.let { under(it, IMAGE_ROOTS) } ?: false

    fun isAuth(url: String?): Boolean {
        val host = httpsHost(url) ?: return false
        if (!under(host, ROOTS)) return false
        if (host.startsWith("login.") || host.startsWith("passport.") || host.startsWith("aq.") || host.startsWith("sec.")) return true
        val path = Uri.parse(url).path?.lowercase(Locale.ROOT) ?: return false
        return Regex(".*(?:^|/)(?:login|punish|verify|baxia)(?:[./_-].*)?").matches(path)
    }

    fun hostOf(url: String?): String = httpsHost(url) ?: ""

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(web: WebView) {
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.textZoom = 100
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)
        s.safeBrowsingEnabled = true
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.mediaPlaybackRequiresUserGesture = true
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(web, true)
    }

    fun readAsset(context: Context, name: String): String =
        context.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }

    /** evaluateJavascript returns a JSON literal; unwrap a returned JSON string into an object. */
    fun parseResult(raw: String?): JSONObject? {
        if (raw.isNullOrEmpty() || raw == "null") return null
        return try {
            val v = JSONTokener(raw).nextValue()
            when (v) {
                is String -> if (v == "install") JSONObject().put("state", "install") else JSONObject(v)
                is JSONObject -> v
                else -> null
            }
        } catch (e: Exception) { null }
    }

    fun decodeDataUrl(data: String): Bitmap? {
        val comma = data.indexOf(',')
        if (!data.startsWith("data:image/") || comma < 0 || !data.substring(0, comma).endsWith(";base64")) return null
        return try {
            val bytes = Base64.decode(data.substring(comma + 1), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) { null }
    }

    /** Fetch an official code image that could not be read from the page canvas. No cookies are sent. */
    fun fetchImage(url: String): Bitmap? {
        if (!isImageAllowed(url)) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000; readTimeout = 8000; instanceFollowRedirects = false; useCaches = false
            }
            if (conn.responseCode != 200) null else conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) { null } finally { conn?.disconnect() }
    }
}
