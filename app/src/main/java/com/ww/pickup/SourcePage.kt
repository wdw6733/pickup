package com.ww.pickup

import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.os.SystemClock
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/**
 * One official page running in a WebView kept underneath the app's own UI.
 * The page is read with an injected script and never shown directly.
 */
class SourcePage(
    val name: String,
    private val host: FrameLayout,
    private val hookScript: String,
    private val script: String,
    private val onResult: (JSONObject) -> Unit,
    private val onFailure: (String) -> Unit,
) {
    var web: WebView? = null
        private set
    var url: String = ""
        private set
    private var generation = 0L
    private var committed = false
    private var installed = false
    private var checking = false
    private var checkingSince = 0L
    private var loadedAt = 0L
    var documentStart = false
        private set
    /** Navigation events of this hidden page (query values removed), for diagnostics. */
    val events = ArrayDeque<String>()

    val isCommitted get() = committed
    val currentUrl: String get() = web?.url.orEmpty()
    val title: String get() = web?.title.orEmpty()
    val sinceLoad: Long get() = SystemClock.elapsedRealtime() - loadedAt

    fun load(target: String) {
        url = target
        val view = web ?: create()
        generation++
        committed = false; installed = false; checking = false
        loadedAt = SystemClock.elapsedRealtime()
        log("load", target)
        view.onResume()
        view.loadUrl(target)
    }

    private fun log(kind: String, u: String?) {
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())
        events.addLast("$t $kind ${Diagnostics.cleanUrl(u)}")
        while (events.size > 30) events.removeFirst()
    }

    /** Masked page snapshot from the injected reader; [done] gets null when the page did not answer. */
    fun diag(done: (JSONObject?) -> Unit) {
        val view = web ?: return done(null)
        var answered = false
        val code = "$hookScript\n$script\n;(function(){try{return JSON.stringify(PickupExtract.diag())}catch(e){return JSON.stringify({error:String(e)})}})()"
        view.evaluateJavascript(code) { raw -> if (!answered) { answered = true; done(Official.parseResult(raw)) } }
        view.postDelayed({ if (!answered) { answered = true; done(null) } }, 3000)
    }

    fun reload() { if (url.isNotEmpty()) load(url) }

    fun pause() { web?.onPause() }
    fun resume() { web?.onResume() }

    /** Runs [expression] (a JS expression returning a JSON string) once the reader is installed. */
    fun poll(expression: String) {
        val view = web ?: return
        if (!committed) return
        // A page that never answered must not block polling forever.
        if (checking && SystemClock.elapsedRealtime() - checkingSince < 4000) return
        val token = generation
        checking = true
        checkingSince = SystemClock.elapsedRealtime()
        val guarded = "window.PickupExtract?$expression:'install'"
        val code = if (installed) guarded else "$hookScript\n$script\n;$guarded"
        view.evaluateJavascript(code) { raw ->
            if (view !== web || token != generation) return@evaluateJavascript
            checking = false
            val result = Official.parseResult(raw) ?: return@evaluateJavascript
            if (result.optString("state") == "install") { installed = false; return@evaluateJavascript }
            installed = true
            onResult(result)
        }
    }

    fun destroy() {
        val view = web ?: return
        web = null
        view.stopLoading()
        view.webViewClient = WebViewClient()
        view.webChromeClient = null
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    private fun create(): WebView {
        val view = WebView(host.context)
        Official.configure(view)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                // Capture hook + reader run before the official page's own scripts in every document.
                WebViewCompat.addDocumentStartJavaScript(view, "$hookScript\n$script", Official.SCRIPT_ORIGINS)
                documentStart = true
            } catch (e: Exception) { documentStart = false }
        }
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        view.isFocusable = false
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                val target = request.url.toString()
                if (!Official.isAllowed(target)) { if (request.isForMainFrame) log("blocked", target); return true }
                if (request.isForMainFrame && Official.isAuth(target)) {
                    log("auth", target)
                    onResult(JSONObject().put("state", "login"))
                    return true
                }
                return false
            }

            override fun onPageStarted(v: WebView, started: String?, favicon: Bitmap?) {
                if (v !== web) return
                generation++
                committed = false; installed = false; checking = false
                log("start", started)
                if (Official.isAuth(started)) {
                    v.stopLoading()
                    onResult(JSONObject().put("state", "login"))
                }
            }

            override fun onPageCommitVisible(v: WebView, committedUrl: String?) {
                if (v !== web) return
                committed = true
                // Older WebView without document-start scripts: install the capture hook as early as possible.
                if (!documentStart) v.evaluateJavascript(hookScript, null)
            }

            override fun onPageFinished(v: WebView, finished: String?) {
                CookieManager.getInstance().flush()
                if (v === web) { committed = true; log("finish", finished) }
            }

            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (v === web && request.isForMainFrame) {
                    log("error ${error.errorCode}", request.url.toString())
                    onFailure("网络连接失败，请检查网络后重试")
                }
            }

            override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (v === web) onFailure("安全连接验证失败，请检查网络后重试")
            }

            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (v === web) {
                    destroy()
                    onFailure("页面组件已停止，请刷新")
                }
                return true
            }
        }
        // Full-size and visible (so the page lays out and runs normally), but covered by the opaque UI.
        host.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        web = view
        return view
    }
}
