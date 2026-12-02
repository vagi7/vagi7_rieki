package com.vagi7.rieki

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

/**
 * CameraX + ML Kit（同梱モデル）で EAN-13/JAN を読み取り、
 * 結果を Web UI に返して該当商品のカードを開く。
 */
class BarcodeScannerActivity : ComponentActivity() {

    private lateinit var previewView: PreviewView
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private var camera: Camera? = null
    private var found = false
    private var torchOn = false

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else fail("カメラの権限がありません")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.BLACK

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        previewView = PreviewView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        root.addView(previewView)

        // 読み取りガイド枠
        val frame = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.parseColor("#B3FFFFFF"))
                cornerRadius = dp(18).toFloat()
            }
            layoutParams = FrameLayout.LayoutParams(
                (resources.displayMetrics.widthPixels * 0.82).toInt(),
                dp(180), Gravity.CENTER
            )
        }
        root.addView(frame)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#66000000"))
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        }
        bar.addView(TextView(this).apply {
            text = "JANスキャン"
            setTextColor(Color.WHITE)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(TextView(this).apply {
            text = "🔦"
            textSize = 20f
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener { toggleTorch() }
        })
        bar.addView(TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 20f
            setPadding(dp(12), dp(4), dp(6), dp(4))
            setOnClickListener { finish() }
        })
        root.addView(bar)

        root.addView(TextView(this).apply {
            text = "バーコードを枠内に合わせてください\n読み取ると自動で閉じます"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#66000000"))
            setPadding(dp(16), dp(12), dp(16), dp(28))
            layoutParams = FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        })

        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            bar.setPadding(dp(14), dp(10) + bars.top, dp(14), dp(10))
            insets
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(analysisExecutor, BarcodeAnalyzer { value -> onBarcode(value) })
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) {
                fail("カメラを起動できませんでした: ${e.message ?: ""}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun onBarcode(value: String) {
        if (found) return
        found = true
        runOnUiThread {
            Toast.makeText(this, "JAN: $value", Toast.LENGTH_SHORT).show()
            setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_JAN, value))
            finish()
        }
    }

    private fun toggleTorch() {
        torchOn = !torchOn
        camera?.cameraControl?.enableTorch(torchOn)
    }

    private fun fail(message: String) {
        runOnUiThread {
            setResult(Activity.RESULT_CANCELED, Intent().putExtra("error", message))
            finish()
        }
    }

    override fun onDestroy() {
        analysisExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_JAN = "jan"
    }
}

/**
 * ML Kit バーコード解析（EAN-13/JAN・EAN-8・UPC）。
 *
 * 8桁（EAN-8）は、13桁JANの部分読み（先頭8桁だけ）でもチェックデジットが
 * 偶然正しくなってしまうことがあり、誤った商品を開いてしまう。
 * そのため
 *  - 13桁EAN-13 / UPC-A(12桁) を最優先（同じフレームにあればそちらを採用）
 *  - 8桁は「続けて2回同じ値」が読めたときだけ採用する
 */
private class BarcodeAnalyzer(private val onFound: (String) -> Unit) : ImageAnalysis.Analyzer {

    private val scanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_EAN_8,
                Barcode.FORMAT_UPC_A
            )
            .build()
    )
    private var busy = false
    private var eightCandidate: String? = null
    private var eightCount = 0

    override fun analyze(imageProxy: ImageProxy) {
        if (busy) { imageProxy.close(); return }
        val media = imageProxy.image
        if (media == null) { imageProxy.close(); return }
        busy = true
        val input = InputImage.fromMediaImage(media, imageProxy.imageInfo.rotationDegrees)
        scanner.process(input)
            .addOnSuccessListener { codes -> handle(codes) }
            .addOnCompleteListener {
                busy = false
                imageProxy.close()
            }
    }

    private fun handle(codes: List<Barcode>) {
        val reads = codes.mapNotNull { b ->
            val v = b.rawValue?.trim()?.replace(" ", "") ?: return@mapNotNull null
            if (v.isBlank() || v.any { !it.isDigit() }) null else Triple(b.format, v, v.length)
        }
        if (reads.isEmpty()) {
            eightCandidate = null
            eightCount = 0
            return
        }
        // 13桁（EAN-13/GTIN）を最優先。UPC-Aは先頭に0を付けて13桁として扱う。
        reads.firstOrNull { it.third == 13 }?.let {
            if (it.first == Barcode.FORMAT_EAN_13 || it.first == Barcode.FORMAT_UPC_A) { onFound(it.second); return }
        }
        reads.firstOrNull { it.third == 12 && it.first == Barcode.FORMAT_UPC_A }?.let { onFound(it.second); return }
        // 8桁は部分読みの可能性があるので、連続2回同じ値を要求する
        val eight = reads.firstOrNull { it.third == 8 }?.second
        if (eight == null) {
            eightCandidate = null
            eightCount = 0
            return
        }
        if (!eight.equals(eightCandidate)) {
            eightCandidate = eight
            eightCount = 1
            return
        }
        eightCount++
        if (eightCount >= 2) onFound(eight)
    }
}
