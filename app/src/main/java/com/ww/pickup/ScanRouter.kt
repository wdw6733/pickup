package com.ww.pickup

import android.os.SystemClock
import java.net.URLDecoder
import java.util.Locale

/**
 * Decides what to do with the text of a scanned QR code.
 * The content of the station's own QR code is not known yet, so every branch is generic:
 * web links open in the in-app browser (same login), app links are unwrapped to the web link they carry,
 * anything else is shown raw so it can be sent to the developer.
 */
object ScanRouter {

    sealed class Route {
        /** Open [url] (always https) in the in-app browser. [via] says how it was found. */
        data class Web(val url: String, val via: String) : Route()
        /** Not a link the app can open. [scheme] is set for app links (taobao://…) without an embedded web link. */
        data class Raw(val text: String, val scheme: String?) : Route()
    }

    /** Query keys that commonly carry the real H5 page inside an app link, checked first and in this order. */
    private val URL_KEYS = listOf(
        "url", "h5Url", "h5url", "h5_url", "H5Url", "targetUrl", "targeturl", "target_url", "target",
        "redirect", "redirectUrl", "redirect_url", "redirect_uri", "redirectURL", "returnUrl", "return_url",
        "jumpUrl", "jump_url", "jumpurl", "link", "linkUrl", "deeplink", "webUrl", "weburl", "pageUrl", "page",
        "src", "href", "u", "q", "query", "_wv_url", "origin_url", "originUrl", "smburl",
    )

    /** App schemes whose host part is a real web host (taobao://m.tb.cn/xxx → https://m.tb.cn/xxx). */
    private val WEBLIKE_SCHEMES = setOf("taobao", "tbopen", "tmall", "cainiao", "guoguo", "alipays", "alipay", "tbtrip", "ali")
    private val WEB_ROOTS = listOf("taobao.com", "tmall.com", "cainiao.com", "tb.cn", "alipay.com", "alibaba.com", "tmall.hk", "guoguo-app.com")

    private val SCHEME = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*):")
    private val BARE_HOST = Regex("^(?:[a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(?::\\d+)?(?:[/?#].*)?$")

    fun route(raw: String): Route {
        val text = raw.trim()
        if (text.isEmpty()) return Route.Raw(raw, null)
        webUrl(text)?.let { link ->
            stationPage(link)?.let { return Route.Web(it, "station") }
            return Route.Web(link, "link")
        }
        val scheme = SCHEME.find(text)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        if (scheme != null) {
            embedded(text, 0)?.let { return Route.Web(it, "embedded") }
            hostAsWeb(text, scheme)?.let { return Route.Web(it, "scheme-host") }
            return Route.Raw(raw, scheme)
        }
        // A bare link without scheme, e.g. "m.tb.cn/h.abc" printed on some stickers.
        if (BARE_HOST.matches(text) && !text.contains(' ')) {
            val host = text.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':').lowercase(Locale.ROOT)
            if (host.contains('.') && host.any { it.isLetter() }) return Route.Web("https://$text", "bare")
        }
        return Route.Raw(raw, null)
    }

    /** http(s) link → https link the app may load (cleartext is never loaded; http is upgraded). */
    fun webUrl(text: String): String? {
        val t = text.trim()
        val lower = t.lowercase(Locale.ROOT)
        val rest = when {
            lower.startsWith("https://") -> t.substring(8)
            lower.startsWith("http://") -> t.substring(7)
            else -> return null
        }
        if (rest.isEmpty() || rest.length > 8000 || rest.any { it.isWhitespace() }) return null
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.isEmpty() || host.contains('@')) return null
        return "https://$rest"
    }

    /**
     * The station's "扫码取件" sticker points at a Cainiao middle page (page.cainiao.com … combined-pickup-code-relink?stationCode=…&from=YZ).
     * That page only forwards to Taobao's pickup page when it runs inside the Taobao app; in a normal browser it tries to
     * wake an app or sends you to a Cainiao login. Go straight to the Taobao page it would open, which uses the Taobao login
     * this app already holds. Mirrors the middle page's own mapping (from XY → school tab, XN/YZ → pickup platform).
     */
    fun stationPage(url: String): String? {
        if (!url.contains("combined-pickup-code-relink")) return null
        val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').lowercase(Locale.ROOT)
        if (host != "cainiao.com" && !host.endsWith(".cainiao.com")) return null
        val p = params(url).toMap()
        val station = p["stationCode"]?.trim().orEmpty()
        if (station.isEmpty() || !station.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return null
        val from = p["from"]?.trim()?.uppercase(Locale.ROOT).takeUnless { it.isNullOrEmpty() } ?: "XN"
        val (appId, appPath) = if (from == "XY") "1100333" to "m-end-school-tab" else "1100731" to "m-end-pickup-platform"
        val q = LinkedHashMap<String, String>()
        q["forceThemis"] = "true"; q["skeleton"] = "true"
        q["stationCode"] = station; q["from"] = from; q["source"] = "ST_SCAN"
        q["x-ssr"] = "true"; q["exp"] = p["exp"].orEmpty()
        val created = p["createTime"]; val grp = p["cbntGrpId"]
        if (!created.isNullOrEmpty() && !grp.isNullOrEmpty()) {
            q["createTime"] = created; q["cbntGrpId"] = grp; q["checkTime"] = "1"; q["subSource"] = "CABINET"
        }
        val now = System.currentTimeMillis().toString()
        q["middleStart"] = now; q["landStart"] = now
        val qs = q.entries.joinToString("&") { java.net.URLEncoder.encode(it.key, "UTF-8") + "=" + java.net.URLEncoder.encode(it.value, "UTF-8") }
        return "https://pages-fast.m.taobao.com/wow/z/uniapp/$appId/last-mile-fe/$appPath/home?$qs"
    }

    fun isWeb(text: String?): Boolean = text != null && webUrl(text) != null

    fun isAppScheme(url: String?): Boolean {
        val s = url?.let { SCHEME.find(it)?.groupValues?.get(1)?.lowercase(Locale.ROOT) } ?: return false
        return s != "http" && s != "https" && s != "about" && s != "data" && s != "blob" && s != "javascript"
    }

    /** Find an http(s) link carried inside an app link's query/fragment, decoding and unwrapping nested links. */
    fun embedded(text: String, depth: Int): String? {
        if (depth > 4) return null
        val params = params(text)
        val ordered = URL_KEYS.flatMap { k -> params.filter { it.first == k } } +
            params.filter { p -> URL_KEYS.none { it == p.first } }
        for ((_, value) in ordered) {
            var v = value
            repeat(3) {
                webUrl(v)?.let { return it }
                if (isAppScheme(v) && v != text) embedded(v, depth + 1)?.let { return it }
                val decoded = decode(v)
                if (decoded == v) return@repeat
                v = decoded
            }
            webUrl(v)?.let { return it }
            if (isAppScheme(v) && v != text) embedded(v, depth + 1)?.let { return it }
        }
        return null
    }

    private fun hostAsWeb(text: String, scheme: String): String? {
        if (scheme !in WEBLIKE_SCHEMES) return null
        val afterScheme = text.substring(scheme.length + 1)
        if (!afterScheme.startsWith("//")) return null
        val rest = afterScheme.substring(2)
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        if (WEB_ROOTS.none { host == it || host.endsWith(".$it") }) return null
        return webUrl("https://$rest")
    }

    /** Query and fragment-query parameters, values URL-decoded once. Works for opaque and hierarchical URIs. */
    fun params(text: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        val q = text.indexOf('?')
        if (q < 0) return out
        // Split on '#' only for the outer query; a fragment may itself hold "?a=b" (hash routers).
        val query = text.substring(q + 1)
        val parts = query.split('#')
        for ((i, part) in parts.withIndex()) {
            val section = if (i == 0) part else part.substringAfter('?', "")
            for (pair in section.split('&')) {
                if (pair.isEmpty()) continue
                val eq = pair.indexOf('=')
                val key = decode(if (eq < 0) pair else pair.substring(0, eq))
                val value = if (eq < 0) "" else decode(pair.substring(eq + 1))
                if (key.isNotEmpty()) out.add(key to value)
            }
        }
        return out
    }

    private fun decode(s: String): String = try {
        if (s.contains('%') || s.contains('+')) URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") else s
    } catch (e: Exception) { s }

    // ---------------------------------------------------------------- diagnostics

    private val SENSITIVE_KEY = Regex("(?i)token|sign|sid|session|ticket|cookie|csrf|auth|secret|key|nonce|code|pwd|pass|tk|uid|user|nick|phone|mobile|tel|addr")
    private val LONG_OPAQUE = Regex("[A-Za-z0-9_\\-+/=.%]{20,}")

    /** Scheme, host, path and parameter names stay; values that look like tokens or personal data are masked. */
    fun maskForDiagnostics(raw: String?, depth: Int = 0): String {
        if (raw.isNullOrEmpty()) return "-"
        val text = raw.trim()
        val scheme = SCHEME.find(text)?.groupValues?.get(1)
        if (scheme == null || depth > 3) {
            // Not a link: keep the shape, mask long opaque runs and phone numbers.
            val masked = LONG_OPAQUE.replace(Diagnostics.mask(text)) { m -> m.value.take(4) + "…[${m.value.length}]" }
            return masked.take(600)
        }
        val base = text.substringBefore('?').substringBefore('#')
        val sb = StringBuilder(Diagnostics.mask(base).take(300))
        val ps = params(text)
        if (ps.isNotEmpty()) {
            sb.append(" ?")
            ps.forEachIndexed { i, (k, v) ->
                if (i > 0) sb.append('&')
                sb.append(k).append('=')
                sb.append(
                    when {
                        v.isEmpty() -> ""
                        webUrl(decode(v)) != null || isAppScheme(v) -> "{" + maskForDiagnostics(decode(v), depth + 1) + "}"
                        SENSITIVE_KEY.containsMatchIn(k) || v.length > 16 || LONG_OPAQUE.containsMatchIn(v) -> "***[${v.length}]"
                        else -> Diagnostics.mask(v)
                    }
                )
            }
        }
        val hash = text.indexOf('#')
        if (hash >= 0) {
            val frag = text.substring(hash + 1).substringBefore('?')
            sb.append(" #").append(Diagnostics.mask(frag).take(60))
        }
        return sb.toString()
    }
}

/** What was scanned last, kept in memory only (never written to disk), for "导出诊断信息". */
object ScanState {
    var lastRaw: String? = null
        private set
    var lastAt = 0L
        private set
    var lastRoute: String = ""
    var lastSource: String = ""
    val events = ArrayDeque<String>()

    fun record(raw: String, source: String, route: ScanRouter.Route) {
        lastRaw = raw
        lastAt = SystemClock.elapsedRealtime()
        lastSource = source
        lastRoute = when (route) {
            is ScanRouter.Route.Web -> "web(${route.via})"
            is ScanRouter.Route.Raw -> if (route.scheme != null) "raw(scheme=${route.scheme})" else "raw"
        }
        events.clear()
    }

    /** In-app browser navigation after a scan; URLs are reduced to host/path/parameter names before storing. */
    fun event(kind: String, url: String?) {
        val t = (SystemClock.elapsedRealtime() - lastAt) / 100 / 10.0
        events.addLast("+${t}s $kind ${ScanRouter.maskForDiagnostics(url)}".take(500))
        while (events.size > 30) events.removeFirst()
    }
}
