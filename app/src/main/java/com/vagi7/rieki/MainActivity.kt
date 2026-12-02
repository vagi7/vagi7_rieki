package com.vagi7.rieki

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * v2 の本体。WebView シェルとして web/index.html を表示し、
 * 端末機能（カメラ/OCR/ログインブラウザ/画像ビューア/クリップボード）を RiekiBridge 経由で公開する。
 */
class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var store: LocalStore
    private val worker = Executors.newSingleThreadExecutor()

    private var reloadedForNewHtml = false
    private var syncStarted = false
    private var lastSyncError: String? = null
    private var lastSyncOk: Int = 0
    private var fetchedAt: Long = 0L
    private var online: Boolean = true

    private val bridge = RiekiBridge(this)

    private val scannerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val jan = result.data?.getStringExtra(BarcodeScannerActivity.EXTRA_JAN)
            if (!jan.isNullOrBlank()) callJs("window.RiekiWeb&&window.RiekiWeb.onJan(${JSONObject.quote(jan)})")
            else callJs("window.RiekiWeb&&window.RiekiWeb.onError(${JSONObject.quote("JANを読み取れませんでした")})")
        } else if (result.data?.hasExtra("error") == true) {
            callJs("window.RiekiWeb&&window.RiekiWeb.onError(${JSONObject.quote(result.data?.getStringExtra("error") ?: "カメラを起動できませんでした")})")
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scannerLauncher.launch(Intent(this, BarcodeScannerActivity::class.java))
        else callJs("window.RiekiWeb&&window.RiekiWeb.onError(${JSONObject.quote("カメラの権限がありません。設定から許可してください")})")
    }

    private val ocrLauncher = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@registerForActivityResult
        runOcr(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = LocalStore(this)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            @Suppress("DEPRECATION")
            settings.allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            settings.allowUniversalAccessFromFileURLs = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.mediaPlaybackRequiresUserGesture = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            settings.textZoom = 100
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            setBackgroundColor(Color.parseColor("#F4F6F2"))
            addJavascriptInterface(bridge, "Rieki")
            webChromeClient = android.webkit.WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (url.startsWith("file://") || url.startsWith("about:")) return false
                    openExternal(url)
                    return true
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    if (!syncStarted) {
                        syncStarted = true
                        startSync(manual = false)
                    }
                }
            }
        }

        val container = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#F4F6F2"))
            addView(webView, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(container)
        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        loadWebUi()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        webView.destroy()
        super.onDestroy()
    }

    override fun onBackPressed() {
        webView.evaluateJavascript("(window.riekiBack&&window.riekiBack())?1:0") { r ->
            if (r?.trim('"') != "1") finish()
        }
    }

    // ---- web ui ---------------------------------------------------------

    private fun loadWebUi() {
        val cached = store.cachedHtml()
        val url = if (cached.isFile) {
            "file://" + cached.absolutePath
        } else {
            "file:///android_asset/web/index.html"
        }
        webView.loadUrl(url)
    }

    private fun callJs(script: String) {
        runOnUiThread { webView.evaluateJavascript(script, null) }
    }

    // ---- sync -----------------------------------------------------------

    private fun startSync(manual: Boolean) {
        val token = store.getString(LocalStore.KEY_PAT) ?: ""
        worker.execute {
            val result = runCatching { RemoteSync(this).sync(token) }.getOrElse {
                RemoteSync.Result(false, 0, 6, it.message)
            }
            lastSyncError = result.error
            lastSyncOk = result.fetched
            fetchedAt = System.currentTimeMillis()
            online = result.fetched > 0
            val shouldReload = result.htmlChanged && !reloadedForNewHtml
            runOnUiThread {
                if (shouldReload) {
                    reloadedForNewHtml = true
                    loadWebUi()
                }
                if (manual || result.fetched > 0) {
                    val meta = metaJson()
                    callJs("window.RiekiWeb&&window.RiekiWeb.onRefresh(${JSONObject.quote(meta.toString())})")
                }
                if (manual && result.fetched == 0) {
                    toast(if (result.error != null) "更新できませんでした（保存データを表示中）" else "更新できるデータがありませんでした")
                }
            }
        }
    }

    private fun metaJson(): JSONObject {
        val meta = JSONObject()
        meta.put("versionName", BuildConfig.VERSION_NAME)
        meta.put("versionCode", BuildConfig.VERSION_CODE)
        meta.put("dataSource", store.dataSource())
        meta.put("fetchedAt", fetchedAt)
        meta.put("online", online)
        meta.put("fetchedFiles", lastSyncOk)
        if (lastSyncError != null) meta.put("syncError", lastSyncError)
        meta.put(
            "uiSource",
            if (store.cachedHtml().isFile) "GitHub web/index.html（キャッシュ）" else "assets/web/index.html"
        )
        meta.put("builtAt", BuildConfig.BUILD_TIME)
        return meta
    }

    // ---- bridge actions (called from JS thread) -------------------------

    fun bootstrapJson(): String = store.bootstrapJson(metaJson())

    fun setStore(key: String, value: String) {
        val allowed = setOf(
            "accounts", "sims", "lottery", "customCampaigns", "services",
            "carriers", "campaignMeta", "pat"
        )
        if (key !in allowed) return
        store.putString(key, value)
    }

    fun refreshFromWeb() = startSync(manual = true)

    fun launchScanner() {
        runOnUiThread {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (granted) scannerLauncher.launch(Intent(this, BarcodeScannerActivity::class.java))
            else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun launchOcr() {
        runOnUiThread {
            ocrLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
    }

    private fun runOcr(uri: Uri) {
        worker.execute {
            val image = runCatching { InputImage.fromFilePath(this, uri) }.getOrNull()
            if (image == null) {
                callJs("window.RiekiWeb&&window.RiekiWeb.onError(${JSONObject.quote("画像を読み込めませんでした")})")
                return@execute
            }
            val recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            recognizer.process(image)
                .addOnSuccessListener { text ->
                    val parsed = OcrParser.parse(text.text)
                    callJs("window.RiekiWeb&&window.RiekiWeb.onOcr(${JSONObject.quote(parsed.toString())})")
                    recognizer.close()
                }
                .addOnFailureListener { e ->
                    callJs("window.RiekiWeb&&window.RiekiWeb.onError(${JSONObject.quote("文字を読み取れませんでした: ${e.message ?: ""}")})")
                    recognizer.close()
                }
        }
    }

    fun launchLogin(url: String, fieldsJson: String) {
        runOnUiThread {
            val intent = Intent(this, LoginBrowserActivity::class.java)
                .putExtra(LoginBrowserActivity.EXTRA_URL, url)
                .putExtra(LoginBrowserActivity.EXTRA_FIELDS, fieldsJson)
            startActivity(intent)
        }
    }

    fun launchImageViewer(url: String) {
        runOnUiThread {
            startActivity(Intent(this, ImageViewerActivity::class.java).putExtra(ImageViewerActivity.EXTRA_URL, url))
        }
    }

    fun openExternal(url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        runOnUiThread {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { toast("ブラウザを開けませんでした") }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        runOnUiThread {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            toast(label + "をコピーしました")
        }
    }

    fun toast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    companion object {
        fun nowText(): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.JAPAN).format(Date())
    }
}

/** JS → ネイティブの窓口。公開するメソッドはここだけ。 */
class RiekiBridge(private val activity: MainActivity) {

    @JavascriptInterface
    fun getBootstrap(): String = activity.bootstrapJson()

    @JavascriptInterface
    fun setStore(key: String, value: String) = activity.setStore(key, value)

    @JavascriptInterface
    fun refresh() = activity.refreshFromWeb()

    @JavascriptInterface
    fun scanJan() = activity.launchScanner()

    @JavascriptInterface
    fun ocrScreenshot() = activity.launchOcr()

    @JavascriptInterface
    fun openLogin(url: String, fieldsJson: String) = activity.launchLogin(url, fieldsJson)

    @JavascriptInterface
    fun openUrl(url: String) = activity.openExternal(url)

    @JavascriptInterface
    fun showImage(url: String) = activity.launchImageViewer(url)

    @JavascriptInterface
    fun copyText(label: String, text: String) = activity.copyToClipboard(label, text)

    @JavascriptInterface
    fun toast(message: String) = activity.toast(message)

    @JavascriptInterface
    fun version(): String = BuildConfig.VERSION_NAME

    @JavascriptInterface
    fun platform(): String = "android"
}
