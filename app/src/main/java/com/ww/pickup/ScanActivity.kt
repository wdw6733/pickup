package com.ww.pickup

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ResultPoint
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import java.util.EnumMap
import java.util.concurrent.Executors

/** Portrait camera QR scanner with torch toggle and "pick from gallery". Returns the raw text in [EXTRA_RESULT]. */
class ScanActivity : AppCompatActivity() {

    private lateinit var scanner: DecoratedBarcodeView
    private lateinit var torch: ImageButton
    private lateinit var permissionPanel: View
    private var torchOn = false
    private var delivered = false
    private val io = Executors.newSingleThreadExecutor()

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        updatePermissionUi()
        if (granted) scanner.resume()
        else Toast.makeText(this, "未授予相机权限，可从相册选择二维码图片", Toast.LENGTH_LONG).show()
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) decodeImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scan)
        scanner = findViewById(R.id.scanner)
        torch = findViewById(R.id.torch)
        permissionPanel = findViewById(R.id.permission_panel)

        scanner.barcodeView.decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
        scanner.setStatusText("")
        scanner.decodeContinuous(object : BarcodeCallback {
            override fun barcodeResult(result: BarcodeResult) {
                val text = result.text ?: return
                scanner.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                deliver(text, "camera")
            }
            override fun possibleResultPoints(resultPoints: MutableList<ResultPoint>) = Unit
        })

        findViewById<View>(R.id.close).setOnClickListener { finish() }
        findViewById<View>(R.id.gallery).setOnClickListener { pickImage.launch("image/*") }
        findViewById<View>(R.id.grant).setOnClickListener { requestCamera() }
        val hasFlash = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
        torch.visibility = if (hasFlash) View.VISIBLE else View.GONE
        torch.setOnClickListener { setTorch(!torchOn) }
        findViewById<TextView>(R.id.hint).text = "对准驿站贴的「扫码取件」二维码"

        updatePermissionUi()
        if (!hasCamera()) requestCamera()
    }

    override fun onResume() {
        super.onResume()
        if (hasCamera() && !delivered) scanner.resume()
    }

    override fun onPause() {
        setTorch(false)
        scanner.pause()
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun hasCamera() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun requestCamera() = cameraPermission.launch(Manifest.permission.CAMERA)

    private fun updatePermissionUi() {
        val ok = hasCamera()
        permissionPanel.visibility = if (ok) View.GONE else View.VISIBLE
        torch.isEnabled = ok
    }

    private fun setTorch(on: Boolean) {
        if (on == torchOn) return
        if (on && !hasCamera()) return
        torchOn = on
        if (on) scanner.setTorchOn() else scanner.setTorchOff()
        torch.setImageResource(if (on) R.drawable.ic_flash_on else R.drawable.ic_flash_off)
        torch.contentDescription = if (on) "关闭手电筒" else "打开手电筒"
    }

    private fun deliver(text: String, source: String) {
        if (delivered) return
        delivered = true
        scanner.pause()
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_RESULT, text).putExtra(EXTRA_SOURCE, source))
        finish()
    }

    // ---------------------------------------------------------------- gallery

    private fun decodeImage(uri: Uri) {
        Toast.makeText(this, "正在识别图片…", Toast.LENGTH_SHORT).show()
        io.execute {
            val text = try { loadBitmap(uri)?.let { decodeBitmap(it) } } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (text != null) deliver(text, "gallery")
                else Toast.makeText(this, "图片里没有识别到二维码", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadBitmap(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 2000 || bounds.outHeight / sample > 2000) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    companion object {
        const val EXTRA_RESULT = "scan_result"
        const val EXTRA_SOURCE = "scan_source"

        /** Decode a QR code from a still image, trying both binarizers, an inverted copy and a smaller copy. */
        fun decodeBitmap(original: Bitmap): String? {
            val hints = EnumMap<DecodeHintType, Any>(DecodeHintType::class.java).apply {
                put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
                put(DecodeHintType.TRY_HARDER, true)
                put(DecodeHintType.CHARACTER_SET, "UTF-8")
            }
            val candidates = ArrayList<Bitmap>()
            candidates.add(original)
            if (original.width > 900 || original.height > 900) {
                val scale = 800f / maxOf(original.width, original.height)
                candidates.add(Bitmap.createScaledBitmap(original, (original.width * scale).toInt().coerceAtLeast(1),
                    (original.height * scale).toInt().coerceAtLeast(1), true))
            }
            for (bmp in candidates) {
                val px = IntArray(bmp.width * bmp.height)
                bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                val source: LuminanceSource = RGBLuminanceSource(bmp.width, bmp.height, px)
                for (src in listOf(source, source.invert())) {
                    for (bin in listOf(HybridBinarizer(src), GlobalHistogramBinarizer(src))) {
                        try {
                            val reader = MultiFormatReader()
                            return reader.decode(BinaryBitmap(bin), hints).text
                        } catch (e: Exception) { /* try next */ }
                    }
                }
            }
            return null
        }
    }
}
