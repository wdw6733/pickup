package com.ww.pickup

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.button.MaterialButton

/** Full-screen, full-brightness view of the official code. Tap to rotate a barcode sideways. */
class CodeViewer(
    context: Context,
    private var images: List<Bitmap>,
    private var code: String,
    private val onClosed: () -> Unit,
) : Dialog(context, R.style.Theme_Pickup_Viewer) {

    private lateinit var image: ImageView
    private lateinit var codeView: TextView
    private lateinit var switchButton: MaterialButton
    private var index = 0
    private var rotated = false

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)
        window?.let { w ->
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            val lp = w.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
            w.attributes = lp
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            w.setWindowAnimations(android.R.style.Animation_Dialog)
        }
        image = findViewById(R.id.viewer_image)
        codeView = findViewById(R.id.viewer_code)
        switchButton = findViewById(R.id.viewer_switch)
        image.setOnClickListener { toggleRotation() }
        findViewById<View>(R.id.viewer_rotate).setOnClickListener { toggleRotation() }
        findViewById<View>(R.id.viewer_close).setOnClickListener { dismiss() }
        switchButton.setOnClickListener {
            index = (index + 1) % images.size
            if (rotated) toggleRotation()
            render(fade = true)
        }
        setOnDismissListener { onClosed() }
        // Barcodes are wide: start sideways so they fill the long edge of the screen.
        image.post {
            render(fade = false)
            if (isWide()) toggleRotation()
        }
    }

    fun update(newImages: List<Bitmap>, newCode: String) {
        if (newImages.isEmpty()) return
        images = newImages
        code = newCode
        if (index >= images.size) index = 0
        if (::image.isInitialized) render(fade = true)
    }

    private fun isWide(): Boolean {
        val b = images.getOrNull(index) ?: return false
        return b.width > b.height * 1.6f
    }

    private fun render(fade: Boolean) {
        val bitmap = images.getOrNull(index) ?: return
        image.setImageBitmap(bitmap)
        val showCode = index == 0 && code.isNotEmpty()
        codeView.text = code
        codeView.visibility = if (showCode && !rotated) View.VISIBLE else View.GONE
        switchButton.visibility = if (images.size > 1) View.VISIBLE else View.GONE
        switchButton.text = if (index == 0) "二维码" else "条形码"
        if (fade) { image.alpha = 0f; image.animate().alpha(1f).setDuration(200).start() }
        applyScale(animate = false)
    }

    private fun toggleRotation() {
        rotated = !rotated
        codeView.visibility = if (!rotated && index == 0 && code.isNotEmpty()) View.VISIBLE else View.GONE
        applyScale(animate = true)
    }

    private fun applyScale(animate: Boolean) {
        val w = image.width.toFloat()
        val h = image.height.toFloat()
        val b = images.getOrNull(index)
        var scale = 1f
        if (rotated && w > 0 && h > 0 && b != null) {
            // Fit the rotated bitmap inside the view: compare its fitted size before and after rotation.
            val ratio = b.width.toFloat() / b.height
            val fitW = minOf(w, h * ratio)
            val fitH = fitW / ratio
            scale = minOf(h / fitW, w / fitH)
        }
        val rotation = if (rotated) 90f else 0f
        if (animate) image.animate().rotation(rotation).scaleX(scale).scaleY(scale).setDuration(280).start()
        else { image.rotation = rotation; image.scaleX = scale; image.scaleY = scale }
    }
}
