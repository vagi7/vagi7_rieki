package com.vagi7.rieki

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 利益表PNG（GitHub の data/profit-latest.png）をピンチズームで表示する。
 * 端末キャッシュ → assets → ネットワークの順で読む（オフラインでも開ける）。
 */
class ImageViewerActivity : ComponentActivity() {

    private lateinit var imageView: ZoomableImageView
    private lateinit var progress: ProgressBar
    private lateinit var errorView: TextView
    private lateinit var topBar: LinearLayout
    private var sourceFile: File? = null
    private var saving = false

    /** API 28以下用: 保存前にストレージ権限を取る。 */
    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) doSave() else toast("保存にはストレージの権限が必要です")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val url = intent.getStringExtra(EXTRA_URL) ?: ""

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        imageView = ZoomableImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        root.addView(imageView)

        progress = ProgressBar(this).apply {
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        }
        root.addView(progress)

        errorView = TextView(this).apply {
            text = "画像を読み込めませんでした"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            visibility = TextView.GONE
            layoutParams = FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)
        }
        root.addView(errorView)

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#CC000000"))
            setPadding(dp(14), dp(10), dp(10), dp(10))
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.TOP)
        }
        topBar.addView(TextView(this).apply {
            text = "本日の利益表"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(TextView(this).apply {
            text = "ピンチで拡大"
            setTextColor(Color.parseColor("#CCFFFFFF"))
            textSize = 11f
            setPadding(0, 0, dp(10), 0)
        })
        topBar.addView(TextView(this).apply {
            text = "保存"
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { saveImage() }
        })
        topBar.addView(TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 20f
            setPadding(dp(10), 0, dp(6), 0)
            setOnClickListener { finish() }
        })
        root.addView(topBar)

        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBar.setPadding(dp(14), dp(10) + bars.top, dp(10), dp(10))
            imageView.setPadding(0, 0, 0, bars.bottom)
            insets
        }

        load(url)
    }

    private fun load(url: String) {
        val cached = File(File(filesDir, "data"), "profit-latest.png")
        Thread {
            val bitmap: Bitmap? = when {
                cached.isFile -> decode(cached).also { if (it != null) sourceFile = cached }
                else -> {
                    val fromAsset = runCatching {
                        assets.open("data/profit-latest.png").use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()
                    fromAsset ?: download(url)?.let { bytes ->
                        cached.parentFile?.mkdirs()
                        runCatching { cached.writeBytes(bytes) }
                        decode(cached).also { if (it != null) sourceFile = cached }
                    }
                }
            }
            runOnUiThread {
                progress.visibility = ProgressBar.GONE
                if (bitmap != null) {
                    imageView.setImageBitmap(bitmap)
                    imageView.resetZoom()
                } else {
                    errorView.visibility = TextView.VISIBLE
                    errorView.text = "画像を読み込めませんでした\n通信環境を確認して、もう一度開いてください"
                }
            }
        }.start()
    }

    private fun decode(file: File): Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        var sample = 1
        val maxSide = 2400
        while (opts.outWidth / sample > maxSide || opts.outHeight / sample > maxSide) sample *= 2
        BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun download(url: String): ByteArray? {
        if (!url.startsWith("http")) return null
        return runCatching {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 20000
            conn.setRequestProperty("User-Agent", "RiekiApp/2.0 (Android)")
            try {
                if (conn.responseCode in 200..299) conn.inputStream.use { it.readBytes() } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // ---- ギャラリーへ保存 -------------------------------------------------

    private fun saveImage() {
        if (saving) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        doSave()
    }

    private fun doSave() {
        if (saving) return
        val bytes = imageBytes()
        if (bytes == null || bytes.isEmpty()) {
            toast("画像を読み込んでから保存してください")
            return
        }
        saving = true
        Thread {
            val ok = runCatching { writeToGallery(bytes) }.getOrNull() == true
            runOnUiThread {
                saving = false
                toast(if (ok) "画像を保存しました（Pictures/Rieki）" else "保存できませんでした")
            }
        }.start()
    }

    /** 元のPNGバイト列（フル解像度）。無ければ表示中のビットマップをPNG化する。 */
    private fun imageBytes(): ByteArray? {
        sourceFile?.let { f ->
            if (f.isFile) return runCatching { f.readBytes() }.getOrNull()
        }
        val bmp = (imageView.drawable as? BitmapDrawable)?.bitmap ?: return null
        return runCatching {
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
        }.getOrNull()
    }

    private fun writeToGallery(bytes: ByteArray): Boolean {
        val name = "rieki-profit-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.JAPAN).format(Date()) + ".png"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Rieki")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
            return true
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Rieki")
        if (!dir.exists() && !dir.mkdirs()) return false
        val file = File(dir, name)
        file.writeBytes(bytes)
        MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), arrayOf("image/png"), null)
        return true
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_URL = "url"
    }
}

/** ピンチズーム・ドラッグ・ダブルタップでリセットできる ImageView。 */
class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ImageView(context, attrs) {

    private val baseMatrix = Matrix()
    private var minScale = 1f
    private var currentScale = 1f

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val factor = detector.scaleFactor
            val target = (currentScale * factor).coerceIn(1f, 6f)
            val applied = target / currentScale
            currentScale = target
            imageMatrix.postScale(applied, applied, detector.focusX, detector.focusY)
            invalidate()
            return true
        }
    })

    private val tapDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (currentScale > 1.01f) {
                imageMatrix.postTranslate(-dx, -dy)
                invalidate()
                return true
            }
            return false
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (currentScale > 1.01f) resetZoom()
            else {
                currentScale = 2.5f
                imageMatrix.postScale(2.5f, 2.5f, e.x, e.y)
                invalidate()
            }
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
        setBackgroundColor(Color.BLACK)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyBaseMatrix(w, h)
    }

    private fun applyBaseMatrix(w: Int, h: Int) {
        val d = drawable ?: return
        val iw = d.intrinsicWidth.toFloat()
        val ih = d.intrinsicHeight.toFloat()
        if (iw <= 0f || ih <= 0f || w == 0 || h == 0) return
        val scale = minOf(w / iw, h / ih)
        baseMatrix.reset()
        baseMatrix.postScale(scale, scale)
        baseMatrix.postTranslate((w - iw * scale) / 2f, (h - ih * scale) / 2f)
        minScale = scale
        imageMatrix = Matrix(baseMatrix)
        currentScale = 1f
    }

    fun resetZoom() {
        val d = drawable ?: return
        if (d.intrinsicWidth <= 0) return
        applyBaseMatrix(width, height)
    }

    override fun setImageBitmap(bm: Bitmap?) {
        super.setImageBitmap(bm)
        post { applyBaseMatrix(width, height) }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        tapDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
