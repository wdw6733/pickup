package com.ww.pickup

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class Phase { LOADING, READY, EMPTY, LOGIN, ACTION, UNKNOWN, ERROR }

    data class Parcel(val station: String, val code: String, val company: String, val time: String, val detail: String)

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var identitySource: SourcePage
    private lateinit var parcelsSource: SourcePage

    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var scroll: NestedScrollView
    private lateinit var loggedOut: View
    private lateinit var identityCard: View
    private lateinit var codeFrame: View
    private lateinit var codeSkeleton: View
    private lateinit var codeImages: View
    private lateinit var barcode: ImageView
    private lateinit var qrcode: ImageView
    private lateinit var codeText: TextView
    private lateinit var codeMessage: View
    private lateinit var codeMessageText: TextView
    private lateinit var codeMessageAction: MaterialButton
    private lateinit var phoneText: TextView
    private lateinit var identityHint: TextView
    private lateinit var parcelsSkeleton: LinearLayout
    private lateinit var parcelsList: LinearLayout
    private lateinit var parcelsState: View
    private lateinit var parcelsStateTitle: TextView
    private lateinit var parcelsStateText: TextView
    private lateinit var parcelsStateAction: MaterialButton
    private lateinit var parcelCount: TextView
    private lateinit var parcelsStateAction2: MaterialButton
    private lateinit var headerBadge: TextView
    private lateinit var parcelsHeader: View
    private lateinit var signedSection: View
    private lateinit var signedList: LinearLayout
    private lateinit var signedCount: TextView
    private lateinit var signedToggle: TextView

    private var identityPhase = Phase.LOADING
    private var parcelsPhase = Phase.LOADING
    private var identityStartedAt = 0L
    private var parcelsStartedAt = 0L
    private var usedCainiaoFallback = false
    private var resumed = false
    private var loggedOutShown = false
    private var showCodeRequested = false
    private var brightnessBoosted = false

    private val imageKeys = arrayOfNulls<String>(2)
    private val bitmaps = arrayOfNulls<Bitmap>(2)
    private var officialCode = ""
    private var parcels: List<Parcel> = emptyList()
    private var signed: List<Parcel> = emptyList()
    private var signedExpanded = false
    private var parcelsSource_: String = ""
    private var lastParcelsResult: JSONObject? = null
    private var identityMtop: JSONObject? = null
    private var parcelsAutoRetried = false
    private var skeletonPulse: ValueAnimator? = null
    private var viewer: CodeViewer? = null

    private val pollLoop = object : Runnable {
        override fun run() {
            if (!resumed) return
            pollSources()
            val settled = identityPhase != Phase.LOADING && parcelsPhase != Phase.LOADING
            handler.postDelayed(this, if (settled) 3000L else 600L)
        }
    }

    private val loginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        CookieManager.getInstance().flush()
        reloadAll(showLoading = true)
    }

    private val officialLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        reloadAll(showLoading = false)
    }

    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val raw = res.data?.getStringExtra(ScanActivity.EXTRA_RESULT) ?: return@registerForActivityResult
        onScanned(raw, res.data?.getStringExtra(ScanActivity.EXTRA_SOURCE).orEmpty())
    }

    /** Pages opened from a scan may finish a pickup; refresh the package list when they close. */
    private val scanWebLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        CookieManager.getInstance().flush()
        reloadAll(showLoading = false)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()

        val script = Official.readAsset(this, "pickup-extract.js")
        val hook = Official.readAsset(this, "pickup-hook.js")
        val host = findViewById<android.widget.FrameLayout>(R.id.source_host)
        identitySource = SourcePage("identity", host, hook, script, ::onIdentity) { msg -> identityFailed(msg) }
        parcelsSource = SourcePage("parcels", host, hook, script, ::onParcels) { msg -> parcelsFailed(msg) }

        showCodeRequested = intent?.action == ACTION_SHOW_CODE
        buildSkeleton()
        reloadAll(showLoading = true)
        if (savedInstanceState == null && intent?.action == ACTION_SCAN) handler.post { openScanner() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_SHOW_CODE) {
            showCodeRequested = true
            if (identityPhase == Phase.READY) openViewer()
        } else if (intent.action == ACTION_SCAN) {
            viewer?.dismiss()
            openScanner()
        }
    }

    private fun bindViews() {
        swipe = findViewById(R.id.swipe)
        scroll = findViewById(R.id.scroll)
        loggedOut = findViewById(R.id.logged_out)
        identityCard = findViewById(R.id.identity_card)
        codeFrame = findViewById(R.id.code_frame)
        codeSkeleton = findViewById(R.id.code_skeleton)
        codeImages = findViewById(R.id.code_images)
        barcode = findViewById(R.id.barcode)
        qrcode = findViewById(R.id.qrcode)
        codeText = findViewById(R.id.code_text)
        codeMessage = findViewById(R.id.code_message)
        codeMessageText = findViewById(R.id.code_message_text)
        codeMessageAction = findViewById(R.id.code_message_action)
        phoneText = findViewById(R.id.phone)
        identityHint = findViewById(R.id.identity_hint)
        parcelsSkeleton = findViewById(R.id.parcels_skeleton)
        parcelsList = findViewById(R.id.parcels_list)
        parcelsState = findViewById(R.id.parcels_state)
        parcelsStateTitle = findViewById(R.id.parcels_state_title)
        parcelsStateText = findViewById(R.id.parcels_state_text)
        parcelsStateAction = findViewById(R.id.parcels_state_action)
        parcelCount = findViewById(R.id.parcel_count)
        parcelsStateAction2 = findViewById(R.id.parcels_state_action2)
        headerBadge = findViewById(R.id.header_badge)
        parcelsHeader = findViewById(R.id.parcels_header)
        signedSection = findViewById(R.id.signed_section)
        signedList = findViewById(R.id.signed_list)
        signedCount = findViewById(R.id.signed_count)
        signedToggle = findViewById(R.id.signed_toggle)
        headerBadge.setOnClickListener { scrollToParcels() }
        findViewById<View>(R.id.signed_header).setOnClickListener {
            signedExpanded = !signedExpanded
            renderSigned()
        }

        swipe.setColorSchemeColors(ContextCompat.getColor(this, R.color.accent))
        swipe.setProgressBackgroundColorSchemeColor(ContextCompat.getColor(this, R.color.card))
        swipe.setOnRefreshListener { reloadAll(showLoading = false) }
        scroll.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> updateBrightness() })

        findViewById<ImageButton>(R.id.identity_refresh).setOnClickListener {
            it.animate().rotationBy(360f).setDuration(500).start()
            reloadIdentity(showLoading = true)
        }
        codeFrame.setOnClickListener { if (identityPhase == Phase.READY) openViewer() }
        findViewById<View>(R.id.login).setOnClickListener { openLogin() }
        findViewById<View>(R.id.scan).setOnClickListener { openScanner() }
        findViewById<View>(R.id.scan_logged_out).setOnClickListener { openScanner() }
        findViewById<View>(R.id.parcels_official).setOnClickListener { openOfficial(Official.TAOBAO_PARCELS, "待取包裹") }
        findViewById<ImageButton>(R.id.more).setOnClickListener { showMenu(it) }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onResume() {
        super.onResume()
        resumed = true
        identitySource.resume(); parcelsSource.resume()
        handler.removeCallbacks(pollLoop)
        handler.post(pollLoop)
        updateBrightness()
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(pollLoop)
        identitySource.pause(); parcelsSource.pause()
        setBoost(false)
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        viewer?.dismiss()
        skeletonPulse?.cancel()
        identitySource.destroy(); parcelsSource.destroy()
        io.shutdownNow()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- loading

    private fun reloadAll(showLoading: Boolean) {
        reloadIdentity(showLoading)
        reloadParcels(showLoading)
        if (!showLoading) swipe.isRefreshing = true
    }

    private fun reloadIdentity(showLoading: Boolean) {
        usedCainiaoFallback = false
        identityStartedAt = SystemClock.elapsedRealtime()
        if (showLoading || identityPhase != Phase.READY) setIdentityPhase(Phase.LOADING)
        identitySource.load(Official.TAOBAO_IDENTITY)
    }

    private fun reloadParcels(showLoading: Boolean, auto: Boolean = false) {
        if (!auto) parcelsAutoRetried = false
        parcelsStartedAt = SystemClock.elapsedRealtime()
        lastParcelsResult = null
        if (showLoading || parcelsPhase != Phase.READY) setParcelsPhase(Phase.LOADING)
        parcelsSource.load(Official.TAOBAO_PARCELS)
    }

    private fun pollSources() {
        val keys = JSONArray().apply { imageKeys.filterNotNull().forEach { put(it) } }
        identitySource.poll("JSON.stringify(PickupExtract.identity($keys))")
        parcelsSource.poll("JSON.stringify(PickupExtract.parcels())")
        val now = SystemClock.elapsedRealtime()
        if (identityPhase == Phase.LOADING) {
            if (!usedCainiaoFallback && now - identityStartedAt > 15_000) {
                usedCainiaoFallback = true
                identitySource.load(Official.CAINIAO_IDENTITY)
            } else if (now - identityStartedAt > 32_000) {
                identityFailed("身份码暂未加载出来")
            }
        }
        if (parcelsPhase == Phase.LOADING) {
            val elapsed = now - parcelsStartedAt
            if (!parcelsSource.isCommitted && elapsed > 7_000 && !parcelsAutoRetried) {
                // The hidden page never started rendering: reload it once.
                parcelsAutoRetried = true
                reloadParcels(showLoading = false, auto = true)
            } else if (elapsed > PARCELS_TIMEOUT) {
                settleParcelsOnTimeout()
            }
        }
        if (swipe.isRefreshing && (identityPhase != Phase.LOADING && parcelsPhase != Phase.LOADING || now - parcelsStartedAt > PARCELS_TIMEOUT)) {
            swipe.isRefreshing = false
        }
    }

    // ---------------------------------------------------------------- identity

    private fun onIdentity(result: JSONObject) {
        when (result.optString("state")) {
            "login" -> onLoggedOut()
            "action" -> setIdentityPhase(Phase.ACTION)
            "ready" -> applyIdentity(result)
            else -> Unit
        }
    }

    private fun applyIdentity(result: JSONObject) {
        val images = result.optJSONArray("images") ?: return
        for (i in 0 until minOf(2, images.length())) {
            val img = images.getJSONObject(i)
            val key = img.optString("key")
            if (img.optBoolean("same") && key == imageKeys[i] && bitmaps[i] != null) continue
            val data = img.optString("data")
            val src = img.optString("src")
            if (data.isEmpty() && src.isEmpty()) continue
            imageKeys[i] = key
            val slot = i
            io.execute {
                val bmp = if (data.isNotEmpty()) Official.decodeDataUrl(data) else Official.fetchImage(src)
                handler.post {
                    if (imageKeys[slot] != key || isFinishing) return@post
                    if (bmp == null) { imageKeys[slot] = null; return@post }
                    bitmaps[slot] = bmp
                    showCodeImages()
                }
            }
        }
        if (images.length() < 2 && bitmaps[1] != null) { bitmaps[1] = null; imageKeys[1] = null; showCodeImages() }
        identityMtop = result.optJSONObject("mtop")
        if (parcelsPhase == Phase.LOGIN) reloadParcels(showLoading = true)
        else if (parcelsPhase != Phase.READY) mergeIdentityPackages()
        officialCode = result.optString("code")
        val phone = result.optString("phone")
        phoneText.text = phone
        identityHint.text = listOf("轻触放大 · 出示给驿站扫码", result.optString("hint")).filter { it.isNotEmpty() }.joinToString(" · ")
        setLoggedOut(false)
    }

    private fun showCodeImages() {
        val main = bitmaps[0] ?: return
        barcode.setImageBitmap(main)
        val second = bitmaps[1]
        qrcode.visibility = if (second != null) View.VISIBLE else View.GONE
        if (second != null) qrcode.setImageBitmap(second)
        codeText.text = officialCode
        codeText.visibility = if (officialCode.isNotEmpty()) View.VISIBLE else View.GONE
        viewer?.update(bitmaps.filterNotNull(), officialCode)
        if (identityPhase != Phase.READY) setIdentityPhase(Phase.READY)
    }

    private fun identityFailed(message: String) {
        if (identityPhase == Phase.LOGIN) return
        codeMessageText.text = message
        setIdentityPhase(Phase.ERROR)
    }

    private fun setIdentityPhase(phase: Phase) {
        identityPhase = phase
        when (phase) {
            Phase.LOADING -> {
                crossfade(show = codeSkeleton, hide = listOf(codeImages, codeMessage))
                startPulse()
            }
            Phase.READY -> {
                crossfade(show = codeImages, hide = listOf(codeSkeleton, codeMessage))
                if (showCodeRequested) { showCodeRequested = false; handler.postDelayed({ openViewer() }, 250) }
            }
            Phase.ACTION -> {
                codeMessageText.text = "官方页面需要你确认一步（如绑定手机号），\n完成后即可显示身份码"
                codeMessageAction.text = "打开官方页面"
                codeMessageAction.setOnClickListener { openOfficial(identitySource.url.ifEmpty { Official.TAOBAO_IDENTITY }, "身份码") }
                crossfade(show = codeMessage, hide = listOf(codeSkeleton, codeImages))
            }
            Phase.ERROR -> {
                codeMessageAction.text = "重试"
                codeMessageAction.setOnClickListener { reloadIdentity(showLoading = true) }
                crossfade(show = codeMessage, hide = listOf(codeSkeleton, codeImages))
            }
            else -> Unit
        }
        updatePulse()
        updateBrightness()
    }

    // ---------------------------------------------------------------- parcels

    private fun parseList(items: JSONArray?, keepCode: Boolean): List<Parcel> {
        if (items == null) return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            val detail = o.optJSONArray("detail")
            Parcel(
                station = o.optString("station"),
                code = if (keepCode) o.optString("code") else "",
                company = o.optString("company"),
                time = o.optString("time"),
                detail = if (detail == null) "" else (0 until detail.length()).map { detail.optString(it) }
                    .filter { it.isNotEmpty() }.joinToString(" · "),
            )
        }
    }

    private fun onParcels(result: JSONObject) {
        lastParcelsResult = result
        val elapsed = SystemClock.elapsedRealtime() - parcelsStartedAt
        when (result.optString("state")) {
            "login" -> {
                // The identity page proves the session works; the package page alone asking to verify is not a logout.
                if (identityPhase == Phase.READY) {
                    if (parcelsPhase == Phase.LOADING) {
                        parcelsStateText.text = "官方包裹页要求重新验证，可打开官方列表完成"
                        setParcelsPhase(Phase.ACTION)
                    }
                } else onLoggedOut()
            }
            "empty" -> {
                updateSigned(parseList(result.optJSONArray("signed"), keepCode = false))
                parcelsSource_ = result.optString("source")
                if (parcelsPhase != Phase.EMPTY || parcels.isNotEmpty()) {
                    parcels = emptyList(); renderParcels(); setParcelsPhase(Phase.EMPTY)
                }
                mergeIdentityPackages()
            }
            "action" -> if (parcelsPhase == Phase.LOADING) {
                parcelsStateText.text = "例如绑定手机号，完成后即可查看待取包裹"
                setParcelsPhase(Phase.ACTION)
            }
            "unknown" -> if (parcelsPhase == Phase.LOADING && elapsed > PARCELS_TIMEOUT / 2) setParcelsPhase(Phase.UNKNOWN)
            "ready" -> {
                val list = parseList(result.optJSONArray("items"), keepCode = true)
                updateSigned(parseList(result.optJSONArray("signed"), keepCode = false))
                parcelsSource_ = result.optString("source")
                if (list != parcels || parcelsPhase != Phase.READY) {
                    parcels = list
                    renderParcels()
                    setParcelsPhase(Phase.READY)
                }
                setLoggedOut(false)
            }
        }
    }

    /** Packages found in JSON the identity page loaded, used when the package page shows none. */
    private fun mergeIdentityPackages() {
        val mtop = identityMtop ?: return
        val list = parseList(mtop.optJSONArray("pending"), keepCode = true)
        if (signed.isEmpty()) updateSigned(parseList(mtop.optJSONArray("signed"), keepCode = false))
        if (list.isEmpty() || parcelsPhase == Phase.READY) return
        parcels = list
        parcelsSource_ = "json(identity)"
        renderParcels()
        setParcelsPhase(Phase.READY)
    }

    /** Hard stop for the package list: never leave the skeleton up. */
    private fun settleParcelsOnTimeout() {
        val r = lastParcelsResult
        mergeIdentityPackages()
        if (parcelsPhase != Phase.LOADING) return
        val count = r?.let { if (it.has("count") && !it.isNull("count")) it.optInt("count", -1) else -1 } ?: -1
        val idCount = identityMtop?.let { if (it.has("count") && !it.isNull("count")) it.optInt("count", -1) else -1 } ?: -1
        if (count == 0 || idCount == 0 || r?.optString("state") == "empty") {
            parcels = emptyList(); renderParcels(); setParcelsPhase(Phase.EMPTY)
        } else {
            parcelsFailed(if (r == null) "官方包裹页没有响应" else "没能从官方页面读到包裹信息")
        }
    }

    private fun parcelsFailed(message: String) {
        if (parcelsPhase == Phase.LOGIN) return
        parcelsStateText.text = message
        setParcelsPhase(Phase.ERROR)
    }

    private fun updateSigned(list: List<Parcel>) {
        if (list == signed) return
        signed = list
        renderSigned()
    }

    private fun renderSigned() {
        signedSection.visibility = if (signed.isEmpty() || loggedOutShown) View.GONE else View.VISIBLE
        signedCount.text = if (signed.isEmpty()) "" else signed.size.toString()
        signedToggle.text = if (signedExpanded) "收起" else "展开"
        signedList.removeAllViews()
        signedList.visibility = if (signedExpanded) View.VISIBLE else View.GONE
        if (!signedExpanded) return
        val inflater = LayoutInflater.from(this)
        signed.forEach { p ->
            val row = inflater.inflate(R.layout.item_signed, signedList, false)
            val title = listOf(p.company, p.station).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "已签收包裹" }
            row.findViewById<TextView>(R.id.signed_title).text = title
            val meta = listOf(p.time, p.detail).filter { it.isNotEmpty() }.joinToString(" · ")
            row.findViewById<TextView>(R.id.signed_meta).apply { text = meta; visibility = if (meta.isEmpty()) View.GONE else View.VISIBLE }
            signedList.addView(row)
        }
    }

    private fun scrollToParcels() {
        scroll.smoothScrollTo(0, maxOf(0, parcelsHeader.top - (8 * resources.displayMetrics.density).toInt()))
        if (parcelsPhase == Phase.ERROR || parcelsPhase == Phase.UNKNOWN) reloadParcels(showLoading = true)
    }

    private fun updateBadge() {
        val (label, accent) = when {
            loggedOutShown -> "未登录" to false
            parcelsPhase == Phase.READY && parcels.isNotEmpty() -> "${parcels.size} 个待取" to true
            parcelsPhase == Phase.READY || parcelsPhase == Phase.EMPTY -> "暂无待取" to false
            parcelsPhase == Phase.LOADING -> "查询中…" to false
            else -> "待取 · 未知" to false
        }
        headerBadge.text = label
        headerBadge.setBackgroundResource(if (accent) R.drawable.bg_pill_accent else R.drawable.bg_pill_muted)
        headerBadge.setTextColor(ContextCompat.getColor(this, if (accent) R.color.accent_fg else R.color.muted))
        headerBadge.contentDescription = "$label，轻触查看包裹"
        findViewById<TextView>(R.id.subtitle).text = when {
            accent -> "有 ${parcels.size} 个快递待取 · 扫码取件"
            else -> "菜鸟驿站 · 扫码取件"
        }
    }

    private fun renderParcels() {
        parcelsList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        parcels.forEachIndexed { index, p ->
            val card = inflater.inflate(R.layout.item_parcel, parcelsList, false)
            val station = card.findViewById<TextView>(R.id.station)
            val meta = card.findViewById<TextView>(R.id.meta)
            val detail = card.findViewById<TextView>(R.id.detail)
            station.text = p.station.ifEmpty { p.company.ifEmpty { "待取包裹" } }
            val metaText = listOf(if (p.station.isEmpty()) "" else p.company, p.time).filter { it.isNotEmpty() }.joinToString(" · ")
            meta.text = metaText
            meta.visibility = if (metaText.isEmpty()) View.GONE else View.VISIBLE
            detail.text = p.detail
            detail.visibility = if (p.detail.isEmpty()) View.GONE else View.VISIBLE
            val codeBox = card.findViewById<View>(R.id.code_box)
            card.findViewById<TextView>(R.id.code).text = p.code
            codeBox.visibility = if (p.code.isEmpty()) View.GONE else View.VISIBLE
            card.findViewById<View>(R.id.show_code).setOnClickListener { showCodeNow() }
            card.contentDescription = listOf(station.text, metaText, if (p.code.isEmpty()) "" else "取件码 ${p.code}")
                .filter { it.isNotEmpty() }.joinToString("，")
            card.alpha = 0f
            card.translationY = 16f * resources.displayMetrics.density
            card.animate().alpha(1f).translationY(0f).setStartDelay(40L * index).setDuration(260).start()
            parcelsList.addView(card)
        }
        parcelCount.text = parcels.size.toString()
        parcelCount.visibility = if (parcels.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showCodeNow() {
        if (identityPhase == Phase.READY) openViewer()
        else {
            showCodeRequested = true
            scroll.smoothScrollTo(0, 0)
            if (identityPhase == Phase.ERROR) reloadIdentity(showLoading = true)
        }
    }

    private fun setParcelsPhase(phase: Phase) {
        parcelsPhase = phase
        parcelsSkeleton.visibility = if (phase == Phase.LOADING) View.VISIBLE else View.GONE
        parcelsList.visibility = if (phase == Phase.READY) View.VISIBLE else View.GONE
        if (phase != Phase.READY) parcelCount.visibility = View.GONE
        val showState = phase == Phase.EMPTY || phase == Phase.ERROR || phase == Phase.UNKNOWN || phase == Phase.ACTION
        parcelsStateAction.visibility = View.GONE
        parcelsStateAction2.visibility = View.GONE
        when (phase) {
            Phase.EMPTY -> {
                parcelsStateTitle.text = "暂无待取包裹"
                parcelsStateText.text = "有新包裹到站后会显示在这里"
                stateAction2("查看官方列表") { openOfficial(Official.TAOBAO_PARCELS, "待取包裹") }
            }
            Phase.UNKNOWN -> {
                parcelsStateTitle.text = "暂时无法整理包裹信息"
                parcelsStateText.text = "官方页面结构可能已更新，可直接查看官方列表"
                stateAction("查看官方列表") { openOfficial(Official.TAOBAO_PARCELS, "待取包裹") }
            }
            Phase.ACTION -> {
                parcelsStateTitle.text = "需要在官方页面完成设置"
                stateAction("打开官方页面") { openOfficial(Official.TAOBAO_PARCELS, "待取包裹") }
            }
            Phase.ERROR -> {
                parcelsStateTitle.text = "读取失败"
                stateAction("重试") { reloadParcels(showLoading = true) }
                stateAction2("查看官方列表") { openOfficial(Official.TAOBAO_PARCELS, "待取包裹") }
            }
            else -> Unit
        }
        updateBadge()
        if (showState && parcelsState.visibility != View.VISIBLE) {
            parcelsState.alpha = 0f
            parcelsState.visibility = View.VISIBLE
            parcelsState.animate().alpha(1f).setDuration(220).start()
        } else if (!showState) parcelsState.visibility = View.GONE
        updatePulse()
    }

    private fun stateAction2(label: String, action: () -> Unit) {
        parcelsStateAction2.text = label
        parcelsStateAction2.setOnClickListener { action() }
        parcelsStateAction2.visibility = View.VISIBLE
    }

    private fun stateAction(label: String, action: () -> Unit) {
        parcelsStateAction.text = label
        parcelsStateAction.setOnClickListener { action() }
        parcelsStateAction.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------------- login / logout

    private fun onLoggedOut() {
        identityPhase = Phase.LOGIN
        clearCodeData()
        parcels = emptyList(); renderParcels()
        signed = emptyList(); identityMtop = null
        setParcelsPhase(Phase.LOGIN)
        swipe.isRefreshing = false
        setLoggedOut(true)
        updatePulse()
        updateBrightness()
    }

    private fun setLoggedOut(value: Boolean) {
        if (value == loggedOutShown) return
        loggedOutShown = value
        if (value) {
            viewer?.dismiss()
            loggedOut.alpha = 0f
            loggedOut.visibility = View.VISIBLE
            loggedOut.animate().alpha(1f).setDuration(240).start()
        } else {
            loggedOut.animate().alpha(0f).setDuration(200).withEndAction { loggedOut.visibility = View.GONE }.start()
        }
        renderSigned()
        updateBadge()
    }

    private fun clearCodeData() {
        imageKeys.fill(null); bitmaps.fill(null)
        barcode.setImageDrawable(null); qrcode.setImageDrawable(null)
        officialCode = ""; phoneText.text = ""
    }

    private fun openLogin() {
        loginLauncher.launch(Intent(this, WebActivity::class.java)
            .putExtra(WebActivity.EXTRA_MODE, WebActivity.MODE_LOGIN)
            .putExtra(WebActivity.EXTRA_URL, Official.TAOBAO_IDENTITY)
            .putExtra(WebActivity.EXTRA_TITLE, "登录淘宝"))
    }

    private fun openOfficial(url: String, title: String) {
        officialLauncher.launch(Intent(this, WebActivity::class.java)
            .putExtra(WebActivity.EXTRA_MODE, WebActivity.MODE_BROWSE)
            .putExtra(WebActivity.EXTRA_URL, url)
            .putExtra(WebActivity.EXTRA_TITLE, title))
    }

    // ---------------------------------------------------------------- scan to pick up

    private fun openScanner() {
        if (isFinishing) return
        scanLauncher.launch(Intent(this, ScanActivity::class.java))
    }

    private fun onScanned(raw: String, source: String) {
        val route = ScanRouter.route(raw)
        ScanState.record(raw, source, route)
        when (route) {
            is ScanRouter.Route.Web -> scanWebLauncher.launch(Intent(this, WebActivity::class.java)
                .putExtra(WebActivity.EXTRA_MODE, WebActivity.MODE_SCAN)
                .putExtra(WebActivity.EXTRA_URL, route.url)
                .putExtra(WebActivity.EXTRA_TITLE, "扫码取件"))
            is ScanRouter.Route.Raw -> showRawScan(raw)
        }
    }

    private fun showRawScan(raw: String) {
        val shown = if (raw.length > 1500) raw.take(1500) + "…" else raw
        MaterialAlertDialogBuilder(this)
            .setTitle("扫码内容")
            .setMessage("$shown\n\n这个码不是网址，请把内容发给开发者")
            .setPositiveButton("复制") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("扫码内容", raw))
                android.widget.Toast.makeText(this, "已复制", android.widget.Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("分享") { _, _ ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "取件 扫码内容")
                    .putExtra(Intent.EXTRA_TEXT, raw)
                startActivity(Intent.createChooser(send, "分享扫码内容"))
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "官方身份码页面")
        menu.menu.add(0, 2, 1, "官方待取包裹页面")
        menu.menu.add(0, 4, 2, "导出诊断信息")
        if (!loggedOutShown) menu.menu.add(0, 3, 3, "退出登录")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> openOfficial(Official.TAOBAO_IDENTITY, "身份码")
                2 -> openOfficial(Official.TAOBAO_PARCELS, "待取包裹")
                3 -> confirmLogout()
                4 -> exportDiagnostics()
            }
            true
        }
        menu.show()
    }

    // ---------------------------------------------------------------- diagnostics

    private fun exportDiagnostics() {
        val sb = StringBuilder()
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        val webPkg = try { androidx.webkit.WebViewCompat.getCurrentWebViewPackage(this)?.let { "${it.packageName} ${it.versionName}" } } catch (e: Exception) { null }
        sb.append("取件 诊断信息\n")
        sb.append("版本 $version · Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}) · WebView ${webPkg ?: "?"}\n")
        sb.append("时间 ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", java.util.Locale.ROOT).format(java.util.Date())}\n")
        sb.append("身份码状态 $identityPhase · 包裹状态 $parcelsPhase · 来源 ${parcelsSource_.ifEmpty { "-" }} · 待取 ${parcels.size} · 近日签收 ${signed.size}\n")
        sb.append("最后包裹结果 ${lastParcelsResult?.let { r -> "state=" + r.optString("state") + " source=" + r.optString("source") + " count=" + r.opt("count") + " apis=" + r.opt("apis") } ?: "-"}\n")
        sb.append("身份码页 JSON 包裹 ${identityMtop?.let { "pending=" + (it.optJSONArray("pending")?.length() ?: 0) + " count=" + it.opt("count") + " apis=" + it.opt("apis") } ?: "-"}\n")
        sb.append("\n===== 最近一次扫码 =====\n")
        val lastScan = ScanState.lastRaw
        if (lastScan == null) sb.append("本次运行未扫码\n")
        else {
            val ago = (SystemClock.elapsedRealtime() - ScanState.lastAt) / 1000
            sb.append("${ago}s 前 · 来源 ${ScanState.lastSource.ifEmpty { "-" }} · 处理 ${ScanState.lastRoute} · 长度 ${lastScan.length}\n")
            sb.append("内容(脱敏): ${ScanRouter.maskForDiagnostics(lastScan)}\n")
            if (ScanState.events.isNotEmpty()) {
                sb.append("扫码页面导航:\n")
                ScanState.events.forEach { sb.append("  ").append(it).append('\n') }
            }
        }
        val sources = listOf(identitySource, parcelsSource)
        val results = arrayOfNulls<JSONObject>(sources.size)
        var pending = sources.size
        val deliver = {
            sources.forEachIndexed { i, src ->
                sb.append("\n===== 隐藏页面: ${src.name} =====\n")
                sb.append("当前 URL: ${Diagnostics.cleanUrl(src.currentUrl)}\n")
                sb.append("标题: ${src.title}\n")
                sb.append("document-start 注入: ${src.documentStart} · 已提交: ${src.isCommitted} · 加载后 ${src.sinceLoad / 1000}s\n")
                sb.append("导航记录:\n")
                src.events.forEach { sb.append("  ").append(it).append('\n') }
                val d = results[i]
                if (d == null) sb.append("页面读取器无响应\n")
                else {
                    sb.append("页面状态: readyState=${d.optString("readyState")} hook=${d.optBoolean("hook")} 捕获=${d.optInt("captured")} DOM变化=${d.optInt("mutations")} 流程=${d.optString("flowStep")} 解析=${d.optString("parcelsState")}\n")
                    sb.append("状态页签: ${d.optString("tabs")} (计数 ${d.opt("tabCount")})\n")
                    sb.append("JSON 包裹: ${d.optJSONObject("jsonPackages")}\n")
                    val apis = d.optJSONArray("apis")
                    sb.append("最近 mtop 接口 (${apis?.length() ?: 0}):\n")
                    if (apis != null) for (k in 0 until apis.length()) {
                        val a = apis.optJSONObject(k) ?: continue
                        sb.append("- ${a.optString("api")} [${a.optString("via")}, ${a.optString("ago")} 前]\n  ${a.optString("json")}\n")
                    }
                    sb.append("页面文字 (截断):\n${d.optString("text")}\n")
                }
            }
            val text = Diagnostics.mask(sb.toString())
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "取件 诊断信息")
                .putExtra(Intent.EXTRA_TEXT, if (text.length > 90_000) text.take(90_000) + "\n…(截断)" else text)
            startActivity(Intent.createChooser(send, "导出诊断信息"))
        }
        android.widget.Toast.makeText(this, "正在收集诊断信息…", android.widget.Toast.LENGTH_SHORT).show()
        sources.forEachIndexed { i, src ->
            src.diag { d ->
                results[i] = d
                pending--
                if (pending == 0 && !isFinishing) deliver()
            }
        }
    }

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(this)
            .setTitle("退出登录？")
            .setMessage("将清除本应用内淘宝、菜鸟页面的登录状态和网页数据。")
            .setNegativeButton("取消", null)
            .setPositiveButton("退出") { _, _ -> logout() }
            .show()
    }

    /** The app only ever loads Taobao / Cainiao (Alibaba) pages, so clearing WebView storage clears exactly their data. */
    private fun logout() {
        identitySource.destroy(); parcelsSource.destroy()
        onLoggedOut()
        WebStorage.getInstance().deleteAllData()
        val cookies = CookieManager.getInstance()
        cookies.removeSessionCookies(null)
        cookies.removeAllCookies { cookies.flush() }
        android.webkit.WebView(this).apply { clearCache(true); clearFormData(); clearHistory(); destroy() }
    }

    // ---------------------------------------------------------------- viewer & brightness

    private fun openViewer() {
        if (identityPhase != Phase.READY || bitmaps[0] == null || viewer != null) return
        val v = CodeViewer(this, bitmaps.filterNotNull(), officialCode) { viewer = null; updateBrightness() }
        viewer = v
        v.show()
        setBoost(false)
    }

    private fun updateBrightness() {
        if (!resumed || viewer != null) { setBoost(false); return }
        val visible = identityPhase == Phase.READY && !loggedOutShown && codeFrame.isShown && run {
            val r = Rect()
            codeFrame.getGlobalVisibleRect(r) && r.height() >= codeFrame.height / 2
        }
        setBoost(visible)
    }

    private fun setBoost(on: Boolean) {
        if (on == brightnessBoosted) return
        brightnessBoosted = on
        val lp = window.attributes
        lp.screenBrightness = if (on) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = lp
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // ---------------------------------------------------------------- motion

    private fun crossfade(show: View, hide: List<View>) {
        hide.forEach { v ->
            if (v.visibility == View.VISIBLE) {
                v.animate().cancel()
                v.animate().alpha(0f).setDuration(180).withEndAction { v.visibility = View.INVISIBLE }.start()
            }
            if (v === codeMessage && v.visibility != View.VISIBLE) v.visibility = View.GONE
        }
        if (show.visibility != View.VISIBLE || show.alpha < 1f) {
            show.animate().cancel()
            if (show.visibility != View.VISIBLE) show.alpha = 0f
            show.visibility = View.VISIBLE
            show.animate().alpha(1f).setDuration(260).start()
        }
    }

    private fun buildSkeleton() {
        val inflater = LayoutInflater.from(this)
        repeat(2) { parcelsSkeleton.addView(inflater.inflate(R.layout.item_parcel_skeleton, parcelsSkeleton, false)) }
    }

    private fun startPulse() {
        if (skeletonPulse != null) return
        skeletonPulse = ValueAnimator.ofFloat(0.45f, 1f).apply {
            duration = 850
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val a = it.animatedValue as Float
                if (identityPhase == Phase.LOADING) codeSkeleton.alpha = a
                if (parcelsPhase == Phase.LOADING) parcelsSkeleton.alpha = a
            }
            start()
        }
    }

    private fun updatePulse() {
        if (identityPhase == Phase.LOADING || parcelsPhase == Phase.LOADING) startPulse()
        else { skeletonPulse?.cancel(); skeletonPulse = null; parcelsSkeleton.alpha = 1f }
    }

    companion object {
        const val ACTION_SHOW_CODE = "com.ww.pickup.action.SHOW_CODE"
        const val ACTION_SCAN = "com.ww.pickup.action.SCAN"
        private const val PARCELS_TIMEOUT = 12_000L
    }
}
