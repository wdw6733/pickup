package com.ww.pickup

import android.app.Activity
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.Manifest
import android.content.pm.PackageManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.progressindicator.LinearProgressIndicator

/**
 * Shows an official Taobao / Cainiao page full-screen.
 * MODE_LOGIN: the user signs in on the official page (phone + SMS); closes itself once the identity code is reachable.
 * MODE_BROWSE: plain official page, e.g. to finish a step the official site asks for.
 * MODE_SCAN: the page a scanned QR code points to (any https host), with the same cookie store, so the
 *   official pickup page opens already signed in; a login redirect is completed in place and the page continues.
 */
class WebActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var progress: LinearProgressIndicator
    private lateinit var hostText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var login = false
    private var scan = false
    private lateinit var titleText: TextView
    private var fixedTitle = ""
    private var target = ""
    private var extractScript = ""
    private var chromeScript = ""
    private var checking = false
    private var finishedOk = false
    private var redirects = 0
    private var lastRedirectAt = 0L

    private val loginCheck = object : Runnable {
        override fun run() {
            checkLoggedIn()
            handler.postDelayed(this, 800)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_web)
        login = intent.getStringExtra(EXTRA_MODE) == MODE_LOGIN
        scan = intent.getStringExtra(EXTRA_MODE) == MODE_SCAN
        target = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (scan) target = ScanRouter.webUrl(target)?.let { ScanRouter.stationPage(it) ?: it }.orEmpty()
        if (if (scan) target.isEmpty() else !Official.isAllowed(target)) { finish(); return }
        fixedTitle = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        titleText = findViewById(R.id.title)
        titleText.text = fixedTitle
        hostText = findViewById(R.id.host)
        progress = findViewById(R.id.progress)
        findViewById<View>(R.id.close).setOnClickListener { finish() }
        extractScript = Official.readAsset(this, "pickup-extract.js")
        chromeScript = Official.readAsset(this, "login-chrome.js")

        web = WebView(this)
        Official.configure(web)
        web.setBackgroundColor(getColor(R.color.bg))
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(web, chromeScript, LOGIN_ORIGINS)
            } catch (e: Exception) { /* older WebView: the script is also injected after load */ }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.setProgressCompat(newProgress, true)
                progress.visibility = if (newProgress >= 100) View.INVISIBLE else View.VISIBLE
            }
            override fun onReceivedTitle(view: WebView, title: String?) {
                if (!scan) return
                val t = title.orEmpty().trim()
                // Ignore titles that are just the address while the page loads.
                titleText.text = if (t.isEmpty() || t.startsWith("http") || t.contains("://")) fixedTitle else t
            }
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                if (!scan || !trustedGeoOrigin(origin)) { callback.invoke(origin, false, false); return }
                if (hasLocationPermission()) { callback.invoke(origin, true, false); return }
                pendingGeo = origin to callback
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOCATION)
            }
        }
        if (scan) web.settings.setGeolocationEnabled(true)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (scan) return scanNavigation(view, request, url)
                if (Official.isAllowed(url)) return false
                if (request.isForMainFrame && request.hasGesture()) {
                    Toast.makeText(this@WebActivity, "此链接需在其他应用中打开，已拦截", Toast.LENGTH_SHORT).show()
                }
                return true
            }
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                hostText.text = Official.hostOf(url)
                if (scan) ScanState.event("start", url)
            }
            override fun onPageFinished(view: WebView, url: String?) {
                CookieManager.getInstance().flush()
                hostText.text = Official.hostOf(url)
                if (scan) ScanState.event("finish", url)
                if (Official.isAllowed(url)) view.evaluateJavascript(chromeScript, null)
            }
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    if (scan) ScanState.event("error ${error.errorCode} ${error.description}", request.url.toString())
                    Toast.makeText(this@WebActivity, "网络连接失败，请检查网络", Toast.LENGTH_SHORT).show()
                }
            }
            override fun onReceivedSslError(view: WebView, h: SslErrorHandler, error: SslError) {
                h.cancel()
                Toast.makeText(this@WebActivity, "安全连接验证失败", Toast.LENGTH_SHORT).show()
            }
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                finish()
                return true
            }
        }
        findViewById<FrameLayout>(R.id.web_host).addView(web, FrameLayout.LayoutParams(-1, -1))

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
        web.loadUrl(target)
    }

    /**
     * Scanned pages may live on any https host and may hop through short links and login pages.
     * http is upgraded to https (the app never loads cleartext); app links (taobao://, tbopen://…) are
     * unwrapped to the web page they carry, otherwise blocked and noted for diagnostics.
     */
    private fun scanNavigation(view: WebView, request: WebResourceRequest, url: String): Boolean {
        val lower = url.lowercase(java.util.Locale.ROOT)
        if (lower.startsWith("https://")) {
            val station = if (request.isForMainFrame) ScanRouter.stationPage(url) else null
            if (station != null) { ScanState.event("station-rewrite", station); view.loadUrl(station); return true }
            return false
        }
        if (lower.startsWith("http://")) {
            ScanRouter.webUrl(url)?.let { if (request.isForMainFrame) view.loadUrl(it) }
            return true
        }
        if (lower.startsWith("about:") || lower.startsWith("data:") || lower.startsWith("blob:")) return false
        ScanState.event(if (request.isForMainFrame) "app-link" else "app-link(frame)", url)
        val inner = ScanRouter.embedded(url, 0)
        if (inner != null && (request.isForMainFrame || request.hasGesture())) {
            view.loadUrl(inner)
        } else if (request.isForMainFrame || request.hasGesture()) {
            Toast.makeText(this, "页面想打开其他应用（${url.substringBefore(':')}），已拦截", Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private var pendingGeo: Pair<String, GeolocationPermissions.Callback>? = null

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Location is only offered to the official Taobao / Cainiao pages (the pickup page may check you are at the station). */
    private fun trustedGeoOrigin(origin: String): Boolean {
        val host = origin.removePrefix("https://").substringBefore('/').substringBefore(':').lowercase(java.util.Locale.ROOT)
        if (!origin.startsWith("https://")) return false
        return listOf("taobao.com", "cainiao.com", "tmall.com").any { host == it || host.endsWith(".$it") }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_LOCATION) return
        val (origin, cb) = pendingGeo ?: return
        pendingGeo = null
        cb.invoke(origin, hasLocationPermission(), false)
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        if (login) { handler.removeCallbacks(loginCheck); handler.postDelayed(loginCheck, 1200) }
    }

    override fun onPause() {
        handler.removeCallbacks(loginCheck)
        web.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::web.isInitialized) {
            (web.parent as? FrameLayout)?.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }

    /** Signed in once the official identity code renders, or once the flow lands on a normal (non-login) page. */
    private fun checkLoggedIn() {
        if (checking || finishedOk) return
        val url = web.url
        if (!Official.isAllowed(url) || Official.isAuth(url)) return
        checking = true
        val probe = "window.PickupExtract?JSON.stringify({ready:PickupExtract.identityReady(),login:PickupExtract.loginVisible()}):'install'"
        web.evaluateJavascript("$extractScript\n;$probe") { raw ->
            checking = false
            val r = Official.parseResult(raw) ?: return@evaluateJavascript
            if (r.optBoolean("ready")) {
                succeed()
            } else if (!r.optBoolean("login") && !url.orEmpty().startsWith(target.substringBefore('#'))) {
                // Login finished but landed elsewhere: return to the identity page to confirm.
                val now = System.currentTimeMillis()
                if (redirects < 3 && now - lastRedirectAt > 4000) {
                    redirects++; lastRedirectAt = now
                    web.loadUrl(target)
                }
            }
        }
    }

    private fun succeed() {
        if (finishedOk) return
        finishedOk = true
        CookieManager.getInstance().flush()
        Toast.makeText(this, "登录成功", Toast.LENGTH_SHORT).show()
        setResult(Activity.RESULT_OK)
        finish()
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val MODE_LOGIN = "login"
        const val MODE_BROWSE = "browse"
        const val MODE_SCAN = "scan"
        private const val REQ_LOCATION = 41
        private val LOGIN_ORIGINS = setOf(
            "https://login.m.taobao.com", "https://login.taobao.com", "https://passport.taobao.com",
            "https://login.tmall.com", "https://pages-fast.m.taobao.com", "https://pages.m.taobao.com",
        )
    }
}
