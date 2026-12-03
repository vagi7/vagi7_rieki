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
import android.view.ViewGroup
import android.webkit.CookieManager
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
    private val networkPool = Executors.newCachedThreadPool()
    private val gmail by lazy { GmailAuth(this) }

    /** 新しい web/index.html を読み込み直した後、読み終わってから onRefresh を配るための保留分。 */
    private var pendingRefreshMeta: String? = null
    private var syncStarted = false
    private var lastSyncError: String? = null
    private var lastSyncOk: Int = 0
    private var lastStaleRemote: Boolean = false
    private var lastRemoteStamp: Long? = null
    private var lastLocalStamp: Long? = null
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

    /** ログインブラウザから戻ったとき（LinksMateの回線取り込み） */
    private val loginLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val sims = result.data?.getStringExtra(LoginBrowserActivity.EXTRA_SIMS)
        if (result.resultCode == RESULT_OK && !sims.isNullOrBlank()) {
            callJs("window.RiekiWeb&&window.RiekiWeb.onLinksImport(${JSONObject.quote(sims)})")
        }
        // v2.4: 取り込み中表示は、戻ってきた時点（キャンセル含む）で必ず解除する
        callJs("window.RiekiWeb&&window.RiekiWeb.onLinksFetchDone&&window.RiekiWeb.onLinksFetchDone()")
        // v2.4: Amazon / プレバンの「ログイン済み」表示を更新する
        callJs("window.RiekiWeb&&window.RiekiWeb.onLoginFinished&&window.RiekiWeb.onLoginFinished()")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        store = LocalStore(this)
        // v2.5.1: 新 APK の同梱データがキャッシュより新しければ、表示前にキャッシュを入れ替える
        runCatching { store.ensureBundledContent() }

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
                    val pending = pendingRefreshMeta
                    if (pending != null) {
                        pendingRefreshMeta = null
                        callJs("window.RiekiWeb&&window.RiekiWeb.onRefresh(${JSONObject.quote(pending)})")
                    }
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
        silentLinksTimeout?.let { t -> webView.removeCallbacks(t) }
        silentLinksTimeout = null
        silentLinksWebView?.let { v ->
            silentLinksWebView = null
            runCatching { (v.parent as? ViewGroup)?.removeView(v) }
            runCatching { v.destroy() }
        }
        worker.shutdownNow()
        networkPool.shutdownNow()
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
            lastStaleRemote = result.staleRemote
            lastRemoteStamp = result.remoteStamp
            lastLocalStamp = result.localStamp
            fetchedAt = System.currentTimeMillis()
            online = result.staleRemote || result.fetched > 0
            // v2.1: 新しい HTML を取れたら、手動/自動を問わず必ず読み込み直す（↻ ですぐ画面に反映）
            val shouldReload = result.htmlChanged
            runOnUiThread {
                if (shouldReload) {
                    pendingRefreshMeta = metaJson().toString()
                    loadWebUi()
                } else if (manual || result.fetched > 0) {
                    callJs("window.RiekiWeb&&window.RiekiWeb.onRefresh(${JSONObject.quote(metaJson().toString())})")
                }
                if (manual && result.fetched == 0) {
                    when {
                        result.staleRemote -> toast("GitHubのデータが端末より古いため、同梱版を表示中です")
                        result.error != null -> toast("更新できませんでした（保存データを表示中）")
                        else -> toast("更新できるデータがありませんでした")
                    }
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
        if (lastStaleRemote) {
            meta.put("staleRemote", true)
            lastRemoteStamp?.let { meta.put("remoteDataAt", isoText(it)) }
            lastLocalStamp?.let { meta.put("localDataAt", isoText(it)) }
        }
        meta.put(
            "uiSource",
            when {
                !store.cachedHtml().isFile -> "assets/web/index.html"
                store.cachedHtmlIsBundled() -> "assets/web/index.html（同梱）"
                else -> "GitHub web/index.html（キャッシュ）"
            }
        )
        meta.put("builtAt", BuildConfig.BUILD_TIME)
        return meta
    }

    // ---- bridge actions (called from JS thread) -------------------------

    fun bootstrapJson(): String = store.bootstrapJson(metaJson())

    fun setStore(key: String, value: String) {
        val allowed = setOf(
            "accounts", "sims", "lottery", "customCampaigns", "services",
            "carriers", "campaignMeta", "pat", "customItems", "autoPasscode",
            "visitEvents", "visitStores"
        )
        if (key !in allowed) return
        store.putString(key, value)
    }

    fun refreshFromWeb() = startSync(manual = true)

    /** v2.4: Amazon / プレバンのログイン状態（Cookie + アプリ内の記録）。 */
    fun sessionStates(): String {
        val amazon = SessionTracker.loggedIn(this, SessionTracker.AMAZON)
        val bandai = SessionTracker.loggedIn(this, SessionTracker.BANDAI)
        return JSONObject().put("amazon", amazon).put("bandai", bandai).toString()
    }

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
            loginLauncher.launch(intent)
        }
    }

    /** v2.1: LinksMate マイページを開いて、ログイン後の画面から回線を取り込む。
     *  v2.3: Cookieを保持するので、一度ログインしていればそのままSIM一覧を開いて取り込む。 */
    fun launchLinksImport(fieldsJson: String) {
        runOnUiThread {
            val intent = Intent(this, LoginBrowserActivity::class.java)
                .putExtra(LoginBrowserActivity.EXTRA_URL, "https://linksmate.jp/mypage/")
                .putExtra(LoginBrowserActivity.EXTRA_FIELDS, fieldsJson)
                .putExtra(LoginBrowserActivity.EXTRA_MODE, LoginBrowserActivity.MODE_LINKSMATE)
            loginLauncher.launch(intent)
        }
    }

    // ---- v2.4: LinksMate の裏更新（画面を出さずに回線を取り込む） ----------

    /** 裏更新用の非表示 WebView（CookieはLoginBrowserActivityと共通のCookieManager）。 */
    private var silentLinksWebView: WebView? = null
    private var silentLinksFields: String = ""
    private var silentLinksInjected = false
    private var silentLinksTimeout: Runnable? = null

    private class SilentLinksBridge(private val onJson: (String) -> Unit) {
        @JavascriptInterface
        fun onLinksExtracted(json: String) = onJson(json)
    }

    /**
     * ログイン済みならブラウザを出さずに LinksMate マイページから回線を取り込む。
     * 未ログイン（/login へリダイレクト）ならログインブラウザに切り替える。
     */
    fun refreshLinksSilent(fieldsJson: String) {
        runOnUiThread {
            if (silentLinksWebView != null) return@runOnUiThread
            silentLinksFields = fieldsJson
            silentLinksInjected = false
            val hidden = WebView(this).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.cacheMode = WebSettings.LOAD_DEFAULT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                setBackgroundColor(Color.TRANSPARENT)
                visibility = View.INVISIBLE
                isClickable = false
                isFocusable = false
                addJavascriptInterface(SilentLinksBridge { json -> runOnUiThread { finishSilentLinks(json) } }, "LinksBridge")
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        if (silentLinksWebView !== view) return
                        if (isLinksLoginUrl(url)) finishSilentLinks(null, needsLogin = true)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        if (silentLinksWebView !== view) return
                        if (isLinksLoginUrl(url)) { finishSilentLinks(null, needsLogin = true); return }
                        if (silentLinksInjected) return
                        if (!isLinksMypage(url)) return
                        silentLinksInjected = true
                        view.evaluateJavascript(LoginBrowserActivity.LINKSMATE_JS, null)
                    }

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                        super.onReceivedError(view, request, error)
                        if (silentLinksWebView !== view) return
                        if (request.isForMainFrame) finishSilentLinks(null)
                    }
                }
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(hidden, true)
            silentLinksWebView = hidden
            (webView.parent as? ViewGroup)?.addView(hidden, FrameLayout.LayoutParams(1, 1))
            // 120秒で必ず解除する（v2.5.3: 全グループの回線・MNPを並列取得で回るため。JS側の上限は105秒）
            val timeout = Runnable { runOnUiThread { finishSilentLinks(null, timeout = true) } }
            silentLinksTimeout = timeout
            webView.postDelayed(timeout, 120_000L)
            hidden.loadUrl("https://linksmate.jp/mypage/")
        }
    }

    private fun isLinksLoginUrl(url: String?): Boolean {
        val u = url ?: return false
        return u.contains("/login", ignoreCase = true) || u.contains("/signin", ignoreCase = true)
    }

    private fun isLinksMypage(url: String?): Boolean {
        val u = url ?: return false
        if (!u.contains("linksmate.jp", ignoreCase = true)) return false
        if (!u.contains("/mypage", ignoreCase = true)) return false
        if (isLinksLoginUrl(u)) return false
        return true
    }

    /** 裏更新の後片付け。json があれば結果、needsLogin ならログインブラウザへ。 */
    private fun finishSilentLinks(json: String?, needsLogin: Boolean = false, timeout: Boolean = false) {
        val v = silentLinksWebView ?: return
        silentLinksWebView = null
        silentLinksTimeout?.let { t -> webView.removeCallbacks(t) }
        silentLinksTimeout = null
        runCatching { (v.parent as? ViewGroup)?.removeView(v) }
        runCatching { v.stopLoading() }
        runCatching { v.destroy() }
        when {
            needsLogin -> {
                callJs("window.RiekiWeb&&window.RiekiWeb.onLinksNeedsLogin&&window.RiekiWeb.onLinksNeedsLogin()")
                launchLinksImport(silentLinksFields)
            }
            json != null -> {
                val arr = runCatching { org.json.JSONArray(json) }.getOrNull()
                if (arr != null && arr.length() > 0) {
                    callJs("window.RiekiWeb&&window.RiekiWeb.onLinksImported(${JSONObject.quote(json)})")
                } else {
                    callJs("window.RiekiWeb&&window.RiekiWeb.onLinksSilentFailed(${JSONObject.quote("回線を取得できませんでした")})")
                }
            }
            timeout -> callJs("window.RiekiWeb&&window.RiekiWeb.onLinksSilentFailed(${JSONObject.quote("更新に時間がかかっています。ログインが必要かもしれません")})")
            else -> callJs("window.RiekiWeb&&window.RiekiWeb.onLinksSilentFailed(${JSONObject.quote("回線を取得できませんでした。通信環境を確認してください")})")
        }
    }

    // ---- v2.1: JAN のその場検索 ------------------------------------------

    fun lookupJan(jan: String) {
        val code = jan.filter { it.isDigit() }
        if (code.length < 8) {
            callJs("window.RiekiWeb&&window.RiekiWeb.onJanLookup(${JSONObject.quote(JSONObject().put("ok", false).put("jan", jan).put("error", "JANの桁数が足りません").toString())})")
            return
        }
        networkPool.execute {
            val result = JanLookup().lookup(code)
            callJs("window.RiekiWeb&&window.RiekiWeb.onJanLookup(${JSONObject.quote(result.toString())})")
        }
    }

    // ---- v2.1: Gmail パスコード ------------------------------------------

    fun gmailStatus(): String = gmail.statusJson().toString()

    fun gmailConnect(clientId: String, clientSecret: String) {
        toast("ブラウザでGoogleにログインしてください")
        networkPool.execute {
            val result = gmail.connect(clientId, clientSecret)
            callJs("window.RiekiWeb&&window.RiekiWeb.onGmailAuth(${JSONObject.quote(result.toString())})")
            if (result.optBoolean("ok")) toast("Gmail連携が完了しました") else toast(result.optString("error"))
        }
    }

    fun gmailDisconnect() {
        gmail.disconnect()
        toast("Gmail連携を解除しました")
    }

    fun gmailLatestCode() {
        networkPool.execute {
            val result = gmail.latestCode()
            callJs("window.RiekiWeb&&window.RiekiWeb.onGmailCode(${JSONObject.quote(result.toString())})")
        }
    }

    fun clipboardCode(): String {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount == 0) return ""
        val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return ""
        val m = Regex("(?<!\\d)(\\d{6})(?!\\d)").find(text) ?: return ""
        return m.groupValues[1]
    }

    fun launchImageViewer(url: String) {
        launchImageViewer(url, "", 0)
    }

    /** v2.5.5: 4分割タブ付きビューア。imagesJson が空なら url の1枚表示（従来どおり）。 */
    fun launchImageViewer(url: String, imagesJson: String, index: Int) {
        runOnUiThread {
            startActivity(
                Intent(this, ImageViewerActivity::class.java)
                    .putExtra(ImageViewerActivity.EXTRA_URL, url)
                    .putExtra(ImageViewerActivity.EXTRA_IMAGES, imagesJson)
                    .putExtra(ImageViewerActivity.EXTRA_INDEX, index)
            )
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

        fun isoText(epochMillis: Long): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.JAPAN)
            fmt.timeZone = java.util.TimeZone.getTimeZone("Asia/Tokyo")
            return fmt.format(Date(epochMillis))
        }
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
    fun openLinksImport(fieldsJson: String) = activity.launchLinksImport(fieldsJson)

    @JavascriptInterface
    fun refreshLinksSilent(fieldsJson: String) = activity.refreshLinksSilent(fieldsJson)

    @JavascriptInterface
    fun sessionStates(): String = activity.sessionStates()

    @JavascriptInterface
    fun openUrl(url: String) = activity.openExternal(url)

    @JavascriptInterface
    fun showImage(url: String) = activity.launchImageViewer(url)

    /** v2.5.5: {"label","key","url"} の配列で4分割タブを開く。 */
    @JavascriptInterface
    fun showImages(imagesJson: String, index: Int) = activity.launchImageViewer("", imagesJson, index)

    @JavascriptInterface
    fun copyText(label: String, text: String) = activity.copyToClipboard(label, text)

    @JavascriptInterface
    fun toast(message: String) = activity.toast(message)

    @JavascriptInterface
    fun lookupJan(jan: String) = activity.lookupJan(jan)

    @JavascriptInterface
    fun gmailStatus(): String = activity.gmailStatus()

    @JavascriptInterface
    fun gmailConnect(clientId: String, clientSecret: String) = activity.gmailConnect(clientId, clientSecret)

    @JavascriptInterface
    fun gmailDisconnect() = activity.gmailDisconnect()

    @JavascriptInterface
    fun gmailLatestCode() = activity.gmailLatestCode()

    @JavascriptInterface
    fun clipboardCode(): String = activity.clipboardCode()

    @JavascriptInterface
    fun version(): String = BuildConfig.VERSION_NAME

    @JavascriptInterface
    fun platform(): String = "android"
}
