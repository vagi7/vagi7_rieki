package com.vagi7.rieki

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * アプリ内ログインブラウザ。
 * 上に「⚡ コード入力」と「ワンタップコピー」チップと「自動入力」ボタンを置き、下で対象サイトを開く。
 * パスコード画面（パスコード / 認証コード / one-time-code）を検出すると、
 * Gmail連携済みなら最新メールの6桁コードを自動入力する（送信はしない）。
 * Cookie は開くたび・クリアボタンで消せる（複数アカウントの使い分け用）。
 */
class LoginBrowserActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private var fields = Fields()
    private var root: LinearLayout? = null
    private var autoFilled = false
    private var passcodeTried = false
    private var mode: String = ""
    private var startUrl: String = ""
    private var linksPending = false
    private var linksAttemptSilent = false
    private var linksAutoRetries = 0
    private var linksFinishing = false
    private var linksNavigatedSim = false
    private val autoTriedUrls = mutableSetOf<String>()
    private val bg = Executors.newSingleThreadExecutor()
    private val gmail by lazy { GmailAuth(this) }

    // v2.3: クリップボードの6桁コードをブラウザ画面へ自動入力する
    private var autoCodeEnabled = true
    private var lastAutoCode: String? = null
    private var passHint: LinearLayout? = null
    private lateinit var clipManager: ClipboardManager

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!autoCodeEnabled) return@OnPrimaryClipChangedListener
        // コピー直後はアプリにフォーカスが無く読めない端末があるので、戻ってから再確認する
        if (this@LoginBrowserActivity::webView.isInitialized) webView.post { tryClipboardPasscode() }
    }

    private data class Fields(
        val email: String = "",
        val password: String = "",
        val phone: String = "",
        val name: String = "",
        val birthday: String = "",
        val label: String = "",
        val keepSession: Boolean = false
    )

    /** ログイン状態を保持するか（Amazon/プレバン/LinksMateは常に保持）。 */
    private val keepSession: Boolean
        get() = fields.keepSession || mode == MODE_LINKSMATE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        fields = parseFields(intent.getStringExtra(EXTRA_FIELDS))
        mode = intent.getStringExtra(EXTRA_MODE) ?: ""
        val url = intent.getStringExtra(EXTRA_URL) ?: "https://www.google.com/"
        // 設定の「コードをコピーしたら自動入力」を尊重（既定はON）
        autoCodeEnabled = getSharedPreferences(LocalStore.PREFS_NAME, Context.MODE_PRIVATE)
            .getString("autoPasscode", null)?.trim() != "false"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        root = container

        container.addView(buildTopBar())
        container.addView(buildChipRow())
        container.addView(buildPassHint())

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

                override fun onPageFinished(view: WebView, url: String?) {
                    super.onPageFinished(view, url)
                    if (keepSession) CookieManager.getInstance().flush()
                    // アカウントから開いた場合は、ログイン画面が現れるまで自動入力を試す
                    if (!autoFilled && (fields.email.isNotBlank() || fields.password.isNotBlank())) {
                        autofill(silent = true)
                    }
                    // パスコード画面かを毎回見て、ヒントバーとクリップボード自動入力を出す
                    view.evaluateJavascript("($PASS_INPUT_JS)?'yes':'no'") { result ->
                        val hasPass = result?.contains("yes") == true
                        passHint?.visibility = if (hasPass) View.VISIBLE else View.GONE
                        if (hasPass && !passcodeTried && gmail.isConnected()) {
                            // Gmail連携済みなら最新メールの6桁コード（従来の動き）
                            passcodeTried = true
                            view.postDelayed({ fillPasscode(auto = true) }, 900)
                        } else if (hasPass) {
                            // 未連携でも、コピー済みの6桁コードがあればすぐ入れる
                            tryClipboardPasscode()
                        }
                    }
                    // LinksMate: ログイン後のマイページに来たら自動で回線を取り込む
                    if (mode == MODE_LINKSMATE && !linksFinishing) {
                        val u = url ?: ""
                        if (isLinksMypage(u) && autoTriedUrls.add(u)) {
                            view.postDelayed({ extractLinksmate(silent = true) }, 700)
                        }
                    }
                    // v2.4: Amazon / プレバンのログイン状態を記録（ログイン画面以外を開けたら）
                    if (keepSession && mode != MODE_LINKSMATE) {
                        val key = SessionTracker.keyFor(url, fields.label)
                        if (key.isNotEmpty()) {
                            view.evaluateJavascript(LOGGED_IN_PROBE_JS) { r ->
                                val logged = r?.contains("yes") == true || SessionTracker.cookieLoggedIn(this@LoginBrowserActivity, key)
                                if (logged) {
                                    SessionTracker.markLoggedIn(this@LoginBrowserActivity, key)
                                } else if (SessionTracker.isLoginPage(url)) {
                                    // ログイン画面に戻された＝ログアウト済み
                                    SessionTracker.clear(this@LoginBrowserActivity, key)
                                }
                            }
                        }
                    }
                }
            }
            webChromeClient = WebChromeClient()
            setBackgroundColor(Color.WHITE)
            // LinksMate取り込み: fetch の非同期結果をJSから受け取るブリッジ
            if (mode == MODE_LINKSMATE) addJavascriptInterface(LinksBridge(), "LinksBridge")
        }
        container.addView(webView)
        setContentView(container)

        clipManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipManager.addPrimaryClipChangedListener(clipListener)

        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // セッション分離: Amazon/プレバンなど「1アカウントだけ」のサイトは
        // Cookieを絶対に消さずログイン状態を維持する（keepSession）。
        // それ以外（ポケセンのアカウント切替など）も、開くサイトのCookieだけ消して
        // 他のサイトのログインが巻き添えで消えないようにする。
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)
        if (keepSession) {
            webView.loadUrl(url)
        } else {
            runCatching { clearSiteCookies(url) }
            cm.flush()
            webView.loadUrl(url)
        }
    }

    /** url のホストに属するCookieだけを期限切れにする（他サイトのセッションは残す）。 */
    private fun clearSiteCookies(url: String) {
        if (!url.startsWith("http")) return
        val host = runCatching { Uri.parse(url).host ?: "" }.getOrDefault("")
        if (host.isBlank()) return
        val cm = CookieManager.getInstance()
        val cookies = cm.getCookie(url) ?: return
        val names = cookies.split(";").map { it.trim().substringBefore("=") }.filter { it.isNotBlank() }.distinct()
        if (names.isEmpty()) return
        val parts = host.split(".")
        val domains = linkedSetOf(host)
        if (parts.size >= 2) domains.add(parts.takeLast(2).joinToString("."))
        if (parts.size >= 3) domains.add(parts.takeLast(3).joinToString("."))
        names.forEach { name ->
            domains.forEach { d ->
                cm.setCookie("https://$d/", "$name=; Max-Age=0; Path=/")
                cm.setCookie("https://$d/", "$name=; Max-Age=0; Path=/; Domain=.$d")
            }
        }
        cm.flush()
    }

    private fun buildTopBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(8), dp(6))
            setBackgroundColor(Color.parseColor("#FFF6EE"))
        }
        bar.addView(TextView(this).apply {
            text = "🔑 " + (fields.label.ifBlank { "ログイン" })
            textSize = 14f
            setTextColor(Color.parseColor("#8A4A10"))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(chipButton(if (mode == MODE_LINKSMATE) "⚡ 回線を取り込む" else "⚡ コード", primary = false) {
            if (mode == MODE_LINKSMATE) extractLinksmate() else fillPasscode()
        })
        if (mode != MODE_LINKSMATE) {
            bar.addView(chipButton("📧 Gmail", primary = false) { openGmail() })
        }
        bar.addView(chipButton("自動入力", primary = true) { autofill() })
        bar.addView(chipButton("🍪", primary = false) { clearCookies() })
        bar.addView(chipButton("✕", primary = false) { finish() })
        return bar
    }

    /** パスコード画面で出すヒント行。Gmailでコードを見てコピー→戻るだけで入力できる。 */
    private fun buildPassHint(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(8), dp(6))
            setBackgroundColor(Color.parseColor("#FFF3D6"))
            visibility = View.GONE
        }
        row.addView(TextView(this).apply {
            text = "📧 6桁コードをコピーすると自動入力されます"
            textSize = 11.5f
            setTextColor(Color.parseColor("#7A5200"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(chipButton("Gmailを開く", primary = false) { openGmail() })
        passHint = row
        return row
    }

    private fun buildChipRow(): HorizontalScrollView {
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.parseColor("#FFFDFB"))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(2), dp(10), dp(8))
        }
        val items = listOf(
            "メール" to fields.email,
            "パスワード" to fields.password,
            "電話" to fields.phone,
            "氏名" to fields.name,
            "生年月日" to fields.birthday
        )
        items.forEach { (label, value) ->
            if (value.isNotBlank()) {
                row.addView(copyChip(label, value))
            }
        }
        scroll.addView(row)
        return scroll
    }

    private fun copyChip(label: String, value: String): TextView = TextView(this).apply {
        text = "$label コピー"
        textSize = 11.5f
        setTextColor(Color.parseColor("#5C6B62"))
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            setStroke(dp(1), Color.parseColor("#E4E9E2"))
            cornerRadius = dp(20).toFloat()
        }
        val lp = LinearLayout.LayoutParams(-2, -2)
        lp.marginEnd = dp(6)
        layoutParams = lp
        setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, value))
            Toast.makeText(this@LoginBrowserActivity, "$label をコピーしました", Toast.LENGTH_SHORT).show()
        }
    }

    private fun chipButton(text: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 12.5f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(if (primary) Color.WHITE else Color.parseColor("#33413A"))
        setPadding(dp(12), dp(7), dp(12), dp(7))
        background = GradientDrawable().apply {
            setColor(if (primary) Color.parseColor("#FF7A1A") else Color.WHITE)
            if (!primary) setStroke(dp(1), Color.parseColor("#E4E9E2"))
            cornerRadius = dp(12).toFloat()
        }
        val lp = LinearLayout.LayoutParams(-2, -2)
        lp.marginStart = dp(6)
        layoutParams = lp
        setOnClickListener { onClick() }
    }

    private fun autofill(silent: Boolean = false) {
        val js = """
            (function(){
              function set(el,v){
                if(!el || !v) return false;
                var proto = Object.getPrototypeOf(el);
                var d = Object.getOwnPropertyDescriptor(proto,'value');
                if (d && d.set) { d.set.call(el, v); } else { el.value = v; }
                el.dispatchEvent(new Event('input',{bubbles:true}));
                el.dispatchEvent(new Event('change',{bubbles:true}));
                el.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true}));
                return true;
              }
              var email = document.querySelector('input[type=email]')
                || document.querySelector('input[autocomplete=username]')
                || document.querySelector('input[name*=mail i],input[id*=mail i]')
                || document.querySelector('input[name*=user i],input[id*=user i]')
                || document.querySelector('input[name*=login i],input[id*=login i]');
              if(!email){
                var texts = document.querySelectorAll('input[type=text],input:not([type])');
                for (var i=0;i<texts.length;i++){ if(texts[i].offsetParent!==null){ email=texts[i]; break; } }
              }
              var pass = document.querySelector('input[type=password]');
              var ok1 = set(email, ${JSONObject.quote(fields.email)});
              var ok2 = set(pass, ${JSONObject.quote(fields.password)});
              return (ok1||ok2) ? 'filled' : 'notfound';
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { result ->
            val ok = result?.contains("filled") == true
            if (ok) autoFilled = true
            if (!silent || ok) {
                Toast.makeText(
                    this,
                    if (ok) "メール・パスワードを入力しました（送信はしていません）" else "入力欄が見つかりませんでした。コピー用チップをお使いください",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // ---- v2.1: パスコード（⚡ コード入力） -------------------------------

    /**
     * パスコード入力欄を埋める。
     * Gmail連携済み → 最新メールから6桁コードを取得。未連携 → クリップボードの6桁コード。
     */
    private fun fillPasscode(auto: Boolean = false) {
        if (gmail.isConnected()) {
            if (!auto) toast("Gmailから最新のパスコードを取得中…")
            bg.execute {
                val r = gmail.latestCode()
                runOnUiThread {
                    if (r.optBoolean("ok")) {
                        injectPasscode(r.optString("code")) { filled ->
                            if (filled) toast("パスコード ${r.optString("code")} を入力しました（送信はしていません）")
                            else toast("パスコードは取得できましたが、入力欄が見つかりません。\n${r.optString("code")} をコピーしました")
                        }
                    } else {
                        toast(r.optString("error"))
                    }
                }
            }
            return
        }
        val code = clipboardCode()
        if (code != null) {
            injectPasscode(code) { filled ->
                if (filled) toast("クリップボードの $code を入力しました（送信はしていません）")
                else toast("入力欄が見つかりませんでした（$code）")
            }
        } else {
            toast("メールで届いた6桁コードをコピーしてから、もう一度お試しください（コピーすると自動入力されます）")
        }
    }

    private fun injectPasscode(code: String, onDone: (Boolean) -> Unit) {
        if (code.isBlank()) { onDone(false); return }
        val js = """
            (function(){
              var el = ($PASS_INPUT_JS);
              if(!el){
                try{ navigator.clipboard.writeText(${JSONObject.quote(code)}); }catch(e){}
                return 'notfound';
              }
              try { el.focus(); } catch(e) {}
              var proto = Object.getPrototypeOf(el);
              var d = Object.getOwnPropertyDescriptor(proto,'value');
              if (d && d.set) { d.set.call(el, ${JSONObject.quote(code)}); } else { el.value = ${JSONObject.quote(code)}; }
              el.dispatchEvent(new Event('input',{bubbles:true}));
              el.dispatchEvent(new Event('change',{bubbles:true}));
              el.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true}));
              return 'filled';
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { result -> onDone(result?.contains("filled") == true) }
    }

    private fun clipboardCode(): String? {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = try { cm.primaryClip } catch (e: Exception) { null } ?: return null
        if (clip.itemCount == 0) return null
        val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return null
        return Regex("(?<![0-9])([0-9]{6})(?![0-9])").find(text)?.groupValues?.get(1)
    }

    /** クリップボードの6桁コードを、パスコード入力欄に自動で入れる（v2.3）。 */
    private fun tryClipboardPasscode() {
        if (!autoCodeEnabled) return
        val code = clipboardCode() ?: return
        if (code == lastAutoCode) return
        webView.evaluateJavascript("($PASS_INPUT_JS)?'yes':'no'") { result ->
            if (result?.contains("yes") != true) return@evaluateJavascript
            lastAutoCode = code
            injectPasscode(code) { filled ->
                if (filled) {
                    passHint?.visibility = View.GONE
                    toast("認証コード $code を自動入力しました（送信はしていません）")
                }
            }
        }
    }

    /** Gmailを外部ブラウザで開く。ログイン済みのChromeならそのまま受信トレイが出る。 */
    private fun openGmail() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://mail.google.com/")))
            toast("Gmailで6桁コードをコピーして戻ってください。自動で入力します")
        } catch (e: Exception) {
            toast("ブラウザを開けませんでした。メールアプリからコードをコピーしてください")
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Gmail等から戻ってきた瞬間にクリップボードを確認する
        if (hasFocus && autoCodeEnabled && this@LoginBrowserActivity::webView.isInitialized) {
            webView.postDelayed({ tryClipboardPasscode() }, 300)
        }
    }

    // ---- v2.1: LinksMate の回線取り込み -----------------------------------

    private fun extractLinksmate(silent: Boolean = false) {
        if (linksFinishing) return
        if (linksPending) return
        linksPending = true
        linksAttemptSilent = silent
        if (!silent) toast("回線情報を取得しています…")
        // 結果は LinksBridge.onLinksExtracted 経由で戻る（fetch を待つため）
        webView.evaluateJavascript(LINKSMATE_JS) { _ -> }
        // v2.5.3: 全グループ分（グループ切り替え＋SIM一覧＋MNP）を回るので待ち時間を延ばす（JS側の上限105秒＋戻し処理）
        webView.postDelayed({
            if (linksPending) {
                linksPending = false
                onLinksFailed(silent)
            }
        }, 115000)
    }

    /** JSブリッジ: 抽出結果のJSON配列を受け取る。 */
    private inner class LinksBridge {
        @JavascriptInterface
        fun onLinksExtracted(json: String) {
            runOnUiThread { handleLinksResult(json, linksAttemptSilent) }
        }
    }

    private fun handleLinksResult(json: String, silent: Boolean) {
        if (linksFinishing) return
        if (!linksPending) return
        linksPending = false
        val arr = runCatching { org.json.JSONArray(json) }.getOrNull()
        if (arr == null || arr.length() == 0) { onLinksFailed(silent); return }
        val out = org.json.JSONArray()
        val seen = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val num = o.optString("number").trim()
            if (num.isBlank() || !seen.add(num)) continue
            out.put(org.json.JSONObject().apply {
                put("number", num)
                put("group", o.optString("group"))
                put("simType", o.optString("simType"))
                put("status", o.optString("status", "active"))
                val mnpCode = o.optString("mnpCode").trim()
                val mnpExpiry = o.optString("mnpExpiry").trim()
                if (mnpCode.isNotBlank()) put("mnpCode", mnpCode)
                if (mnpExpiry.isNotBlank()) put("mnpExpiry", mnpExpiry)
            })
        }
        if (out.length() == 0) { onLinksFailed(silent); return }
        linksFinishing = true
        setResult(RESULT_OK, Intent().putExtra(EXTRA_SIMS, out.toString()))
        finish()
    }

    /** 取れなかったとき: 自動実行なら少し待って再試行し、それでもダメならヒントを出す。 */
    private fun onLinksFailed(silent: Boolean) {
        if (linksFinishing) return
        // 自動実行で取れないときは、SIM一覧ページを実際に開いて描画後のDOMから拾い直す
        if (silent && !linksNavigatedSim) {
            linksNavigatedSim = true
            webView.loadUrl("https://linksmate.jp/mypage/simcardlist/")
            return
        }
        if (silent && linksAutoRetries < 2) {
            linksAutoRetries++
            webView.postDelayed({ extractLinksmate(silent = true) }, 2500)
            return
        }
        if (silent) toast("回線が見つかりませんでした。マイページにログイン後、「⚡ 回線を取り込む」を押してください")
        else toast("回線を検出できませんでした。LinksMateにログインしてマイページを開いてから押してください")
    }

    /** LinksMate のマイページ（ログイン画面を除く）かどうか。 */
    private fun isLinksMypage(url: String): Boolean {
        if (!url.contains("linksmate.jp", ignoreCase = true)) return false
        if (!url.contains("/mypage", ignoreCase = true)) return false
        if (url.contains("login", ignoreCase = true)) return false
        if (url.contains("signin", ignoreCase = true)) return false
        return true
    }

    private fun clearCookies() {
        // ログイン維持サイトは、誤タップでログアウトしないよう確認してから解除する
        if (keepSession) {
            confirmLogout()
            return
        }
        val cm = CookieManager.getInstance()
        val url = webView.url ?: startUrl
        runCatching { clearSiteCookies(url) }
        cm.flush()
        webView.reload()
        Toast.makeText(this, "このサイトのCookieを削除しました", Toast.LENGTH_SHORT).show()
    }

    private fun confirmLogout() {
        android.app.AlertDialog.Builder(this)
            .setTitle("ログアウト")
            .setMessage("このサイトのログイン状態を解除しますか？\n（次回もう一度ログインが必要になります。保存したID・メモは残ります）")
            .setPositiveButton("ログアウト") { _, _ ->
                runCatching { clearSiteCookies(webView.url ?: startUrl) }
                CookieManager.getInstance().flush()
                val key = SessionTracker.keyFor(webView.url ?: startUrl, fields.label)
                    .ifEmpty { SessionTracker.keyFor(startUrl, fields.label) }
                SessionTracker.clear(this, key)
                webView.reload()
                toast("ログアウトしました")
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else finish()
    }

    override fun onPause() {
        super.onPause()
        if (keepSession) runCatching { CookieManager.getInstance().flush() }
    }

    override fun finish() {
        if (keepSession) runCatching { CookieManager.getInstance().flush() }
        super.finish()
    }

    override fun onDestroy() {
        bg.shutdownNow()
        runCatching { clipManager.removePrimaryClipChangedListener(clipListener) }
        webView.destroy()
        super.onDestroy()
    }

    private fun parseFields(json: String?): Fields {
        if (json.isNullOrBlank()) return Fields()
        return runCatching {
            val o = JSONObject(json)
            Fields(
                email = o.optString("email"),
                password = o.optString("password"),
                phone = o.optString("phone"),
                name = o.optString("name"),
                birthday = o.optString("birthday"),
                label = o.optString("label"),
                keepSession = o.optBoolean("keepSession", false)
            )
        }.getOrElse { Fields() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_FIELDS = "fields"
        const val EXTRA_MODE = "mode"
        const val EXTRA_SIMS = "sims"
        const val MODE_LINKSMATE = "linksmate"

        /**
         * LinksMate マイページから回線番号・グループ・SIM種別・MNP予約番号を取るJS（v2.5.4）。
         *
         * v2.5.3で全回線が「グループ22」になった原因（実ページで確認）:
         *   /mypage/（マイページ）の「2026年12月のご利用状況」表は全グループの電話番号が並ぶ表で、
         *   v2.5.3 は「SIM一覧表が無ければページ内の全 table から拾う」フォールバックを持っていたため、
         *   その表の6番号を現在のグループ（22）のSIMとして取り込んでいた。
         *   → v2.5.4 は table.simcardlist__table（見出し「SIMサイズ」）/ table.mypage-mnp__table（見出し「MNP予約番号」）
         *     だけを読み、それ以外の表からは絶対に拾わない。
         *
         * 取得の流れ:
         *  1) いま開いているグループを最初に読む（/mypage/simcardlist/ と /mypage/mnp/ を取得）。
         *  2) 残りのグループを新しい番号から順に POST /mypage/group_change/（csrf_name/csrf_value/group_id）で切り替え、
         *     切り替わったことを応答のヘッダー選択で確認できたときだけそのグループとして読む。
         *  3) 各行のグループは「取得した文書自身が表示しているグループ」を優先して付ける（切替失敗時の取り違え防止）。
         *  4) 最後に元のグループへ戻す（マイページの表示グループを変えない）。
         * 結果は window.LinksBridge.onLinksExtracted(JSON) で返す。
         */
        internal const val LINKSMATE_JS = """
(async function(){
  function lkNorm(s){
    return String(s == null ? '' : s).replace(/[０-９]/g, function(c){ return String.fromCharCode(c.charCodeAt(0) - 0xFEE0); });
  }
  function lkDigits(s){ return lkNorm(s).replace(/[^0-9]/g, ''); }
  function lkFmt(d){
    if (/^0[6-9]0[0-9]{8}$/.test(d)) return d.slice(0,3) + '-' + d.slice(3,7) + '-' + d.slice(7);
    return d;
  }
  function lkFirstPhone(s){
    var m = String(s == null ? '' : s).match(/0[6-9]0[\-\s()]?[0-9]{4}[\-\s()]?[0-9]{4}(?![0-9])/);
    return m ? lkDigits(m[0]) : '';
  }
  function lkGroupNum(s){
    var m = lkNorm(String(s == null ? '' : s)).match(/グループ\s*([0-9]{1,3})/);
    return m ? m[1] : '';
  }
  function lkSimType(s){
    var t = String(s == null ? '' : s);
    if (/e[\s\-]?sim|ｅｓｉｍ/i.test(t)) return 'eSIM';
    if (/nano|micro|標準|物理|プラスチック/i.test(t)) return '物理SIM';
    return '';
  }
  function lkMnpCode(s){
    var t = lkNorm(s);
    var m = t.match(/(?:MNP\s*(?:予約番号|番号)?|予約番号)\s*[:：]?\s*([0-9]{10})(?![0-9])/i);
    if (m) return m[1];
    var re = /(^|[^0-9])([0-9]{10})(?![0-9])/g, x;
    while ((x = re.exec(t)) !== null){
      var d = x[2];
      if (/^0[6-9]0/.test(d)) continue;
      if (/^(19|20)[0-9]{2}(0[1-9]|1[0-2])/.test(d)) continue;
      return d;
    }
    return '';
  }
  function lkMnpExpiry(s){
    var t = lkNorm(s);
    var m = t.match(/(20[0-9]{2})\s*[-\/年.]\s*([0-9]{1,2})\s*[-\/月.]\s*([0-9]{1,2})/);
    if (!m) return '';
    return m[1] + '-' + ('0' + m[2]).slice(-2) + '-' + ('0' + m[3]).slice(-2);
  }
  function lkCells(tr){
    var cells = [], ch = tr.children || [];
    for (var i = 0; i < ch.length; i++){
      var tag = ch[i].tagName ? ch[i].tagName.toUpperCase() : '';
      if (tag !== 'TD' && tag !== 'TH') continue;
      cells.push({ tag: tag, text: lkNorm(ch[i].textContent || '').replace(/[\s\u3000]+/g, ' ').trim() });
    }
    return cells;
  }
  // v2.5.4: 表をクラス名で特定する。クラス名が変わっても見出し語で見分ける。
  // マイページの「ご利用状況」表（全回線の通話料一覧）には電話番号が並ぶが、これはSIM一覧ではないので拾わない。
  function lkFindTable(doc, cls, headRe){
    if (!doc) return null;
    var t = doc.querySelector('table.' + cls);
    if (t) return t;
    var tables = doc.querySelectorAll('table');
    for (var i = 0; i < tables.length; i++){
      var h = tables[i].querySelector('thead');
      var head = h ? h.textContent : (tables[i].querySelector('tr') ? tables[i].querySelector('tr').textContent : '');
      if (headRe.test(lkNorm(head || ''))) return tables[i];
    }
    return null;
  }
  function lkRowsOf(tbl){
    if (!tbl) return [];
    var trs = tbl.querySelectorAll('tbody tr');
    if (!trs || !trs.length) trs = tbl.querySelectorAll('tr');
    var rows = [];
    for (var i = 0; i < trs.length; i++){
      var cells = lkCells(trs[i]);
      var hasTd = false;
      for (var c = 0; c < cells.length; c++) if (cells[c].tag === 'TD') hasTd = true;
      if (hasTd) rows.push(cells);
    }
    return rows;
  }
  // /mypage/simcardlist/「ご利用中のSIMカード一覧」だけを読む
  function lkSimRows(doc){
    var rows = [], tbl = lkFindTable(doc, 'simcardlist__table', /SIMサイズ/);
    var list = lkRowsOf(tbl);
    for (var i = 0; i < list.length; i++){
      var cells = list[i], phone = '', typ = '';
      for (var c = 0; c < cells.length; c++){
        if (cells[c].tag !== 'TD') continue;
        var p = lkFirstPhone(cells[c].text);
        if (p && !phone) phone = p;
        var t2 = lkSimType(cells[c].text);
        if (t2 && !typ) typ = t2;
      }
      if (!phone) continue;
      rows.push({ phone: phone, simType: typ });
    }
    return rows;
  }
  // /mypage/mnp/「ご利用中のSIMカード一覧」だけを読む
  function lkMnpRows(doc){
    var rows = [], tbl = lkFindTable(doc, 'mypage-mnp__table', /MNP予約番号/);
    var list = lkRowsOf(tbl);
    for (var i = 0; i < list.length; i++){
      var cells = list[i], phone = '', code = '', exp = '';
      for (var c = 0; c < cells.length; c++){
        if (cells[c].tag !== 'TD') continue;
        var p = lkFirstPhone(cells[c].text);
        if (p && !phone) phone = p;
        var cd = lkMnpCode(cells[c].text);
        if (cd && !code) code = cd;
        var ex = lkMnpExpiry(cells[c].text);
        if (ex && !exp) exp = ex;
      }
      if (!phone) continue;
      rows.push({ phone: phone, code: code, exp: exp });
    }
    return rows;
  }
  function lkGroupSelect(doc){
    if (!doc) return null;
    return doc.querySelector('#header-group-select') || doc.querySelector('#header-group-select-sp') || doc.querySelector('select[name="group_id"]');
  }
  function lkGroups(doc){
    var sel = lkGroupSelect(doc), list = [];
    if (!sel || !sel.options) return list;
    for (var i = 0; i < sel.options.length; i++){
      var o = sel.options[i];
      list.push({ value: o.value || '', label: (o.textContent || '').replace(/[\s\u3000]+/g, ' ').trim(), selected: !!o.selected });
    }
    return list;
  }
  function lkSelectedValue(doc){
    var sel = lkGroupSelect(doc);
    if (!sel) return '';
    if (sel.value) return String(sel.value);
    var list = lkGroups(doc);
    for (var i = 0; i < list.length; i++) if (list[i].selected) return list[i].value;
    return '';
  }
  // その文書が表示しているグループ番号（ヘッダーの選択状態から）
  function lkDocGroup(doc){
    if (!doc) return '';
    var v = lkSelectedValue(doc);
    var list = lkGroups(doc);
    for (var i = 0; i < list.length; i++) if (list[i].value === v) return lkGroupNum(list[i].label);
    return '';
  }
  function lkCsrf(doc){
    if (!doc) return null;
    var n = doc.querySelector('input[name="csrf_name"]');
    var v = doc.querySelector('input[name="csrf_value"]');
    if (!n || !v || !n.value || !v.value) return null;
    return { name: n.value, value: v.value };
  }
  function lkAbort(ms){
    if (typeof AbortController === 'undefined') return { signal: null, done: function(){} };
    var c = new AbortController();
    var t = setTimeout(function(){ try { c.abort(); } catch (e) {} }, ms);
    return { signal: c.signal, done: function(){ try { clearTimeout(t); } catch (e) {} } };
  }
  async function lkGetDoc(path){
    var a = lkAbort(9000);
    try {
      var res = await fetch(path, { credentials: 'include', cache: 'no-store', signal: a.signal || undefined, headers: { 'Accept': 'text/html,application/xhtml+xml' } });
      if (!res || !res.ok) return null;
      if (/\/login|signin/i.test(res.url || '')) return null;
      var html = await res.text();
      if (!html || html.length < 200) return null;
      return new DOMParser().parseFromString(html, 'text/html');
    } catch (e) { return null; }
    finally { a.done(); }
  }
  // グループ切替（/mypage/group_change/ に POST）。csrf は毎回取り直す。
  async function lkSwitchGroup(value, csrf, ms){
    if (!csrf || !value) return null;
    var a = lkAbort(ms || 9000);
    try {
      var body = 'csrf_name=' + encodeURIComponent(csrf.name) + '&csrf_value=' + encodeURIComponent(csrf.value) + '&group_id=' + encodeURIComponent(value);
      var res = await fetch('/mypage/group_change/', {
        method: 'POST', credentials: 'include', cache: 'no-store', redirect: 'follow', signal: a.signal || undefined,
        headers: { 'Content-Type': 'application/x-www-form-urlencoded', 'Accept': 'text/html,application/xhtml+xml' },
        body: body
      });
      if (!res || !res.ok) return null;
      if (/\/login|signin/i.test(res.url || '')) return null;
      var html = await res.text();
      if (!html || html.length < 200) return null;
      return new DOMParser().parseFromString(html, 'text/html');
    } catch (e) { return null; }
    finally { a.done(); }
  }
  var out = [], seen = {}, csrf = null, primaryDoc = document;
  function lkTakeCsrf(doc){ var c = lkCsrf(doc); if (c) csrf = c; }
  function lkAdd(num, group, simType){
    var d = lkDigits(num);
    if (d.length !== 11 || !/^0[6-9]0/.test(d)) return null;
    if (seen[d] !== undefined){
      var e0 = out[seen[d]];
      if (!e0.group && group) e0.group = group;
      if (!e0.simType && simType) e0.simType = simType;
      return e0;
    }
    var e = { number: lkFmt(d), group: group || '', simType: simType || '', status: 'active', mnpCode: '', mnpExpiry: '' };
    seen[d] = out.length;
    out.push(e);
    return e;
  }
  function lkApplySims(doc, groupNum){
    var rows = lkSimRows(doc), n = 0;
    for (var i = 0; i < rows.length; i++){ if (lkAdd(rows[i].phone, groupNum, rows[i].simType)) n++; }
    return n;
  }
  function lkApplyMnp(doc, groupNum){
    var rows = lkMnpRows(doc), n = 0;
    for (var i = 0; i < rows.length; i++){
      var r = rows[i];
      var e = lkAdd(r.phone, groupNum, '');
      if (!e) continue;
      if (r.code && !e.mnpCode){ e.mnpCode = r.code; n++; }
      if (r.exp && !e.mnpExpiry) e.mnpExpiry = r.exp;
      if (!e.group && groupNum) e.group = groupNum;
    }
    return n;
  }
  try {
    lkTakeCsrf(document);
    var groups = lkGroups(document);
    var activeValue = lkSelectedValue(document);
    var activeNum = lkDocGroup(document);
    var t0 = (new Date()).getTime();
    var LK_LIMIT_MS = 105000;
    function lkElapsed(){ return (new Date()).getTime() - t0; }
    // いま開いているページが SIM一覧 / MNP 画面なら、そのページのグループ（ヘッダーの選択）で読む
    if (lkFindTable(document, 'simcardlist__table', /SIMサイズ/)) lkApplySims(document, activeNum);
    if (lkFindTable(document, 'mypage-mnp__table', /MNP予約番号/)) lkApplyMnp(document, activeNum);
    var switched = false;
    var curValue = activeValue;   // いまサーバーが表示しているグループ
    if (groups.length){
      // 開いているグループを最初に読み、そのあと新しいグループ（番号の大きい方）から回る
      var ordered = [];
      for (var oi = 0; oi < groups.length; oi++) if (groups[oi].value === activeValue) ordered.push(groups[oi]);
      var rest = [];
      for (var ri = 0; ri < groups.length; ri++) if (groups[ri].value !== activeValue) rest.push(groups[ri]);
      rest.sort(function(a, b){
        var na = parseInt(lkGroupNum(a.label), 10), nb = parseInt(lkGroupNum(b.label), 10);
        if (isNaN(na)) na = -1;
        if (isNaN(nb)) nb = -1;
        return nb - na;
      });
      ordered = ordered.concat(rest);
      for (var i = 0; i < ordered.length; i++){
        if (lkElapsed() > LK_LIMIT_MS - 20000) break;
        var g = ordered[i];
        if (!g.value) continue;
        var gnum = lkGroupNum(g.label);
        if (g.value !== curValue){
          var swDoc = await lkSwitchGroup(g.value, csrf);
          if (!swDoc && lkElapsed() < LK_LIMIT_MS - 20000){ lkTakeCsrf(primaryDoc); swDoc = await lkSwitchGroup(g.value, csrf); }
          if (!swDoc) continue;
          lkTakeCsrf(swDoc);
          var got = lkSelectedValue(swDoc);
          // 切り替わったことを確認できたときだけ、そのグループとして読む
          if (!got || got !== g.value) continue;
          curValue = g.value;
          switched = true;
          primaryDoc = swDoc;
        }
        var docs = await Promise.all([lkGetDoc('/mypage/simcardlist/'), lkGetDoc('/mypage/mnp/')]);
        // 取得した文書自身が表示しているグループを優先（切替が効いていない場合の取り違えを防ぐ）
        var g1 = lkDocGroup(docs[0]) || gnum;
        var g2 = lkDocGroup(docs[1]) || gnum;
        if (docs[0]){ lkTakeCsrf(docs[0]); lkApplySims(docs[0], g1); }
        if (docs[1]){ lkTakeCsrf(docs[1]); lkApplyMnp(docs[1], g2); }
      }
      // 元のグループに戻す（表示グループを勝手に変えない）
      if (switched && activeValue && curValue !== activeValue && lkElapsed() < LK_LIMIT_MS - 5000){
        var backDoc = await lkSwitchGroup(activeValue, csrf, 4000);
        if (backDoc) lkTakeCsrf(backDoc);
      }
    } else {
      var docs2 = await Promise.all([lkGetDoc('/mypage/simcardlist/'), lkGetDoc('/mypage/mnp/')]);
      if (docs2[0]) lkApplySims(docs2[0], activeNum);
      if (docs2[1]) lkApplyMnp(docs2[1], activeNum);
    }
  } catch (e) {}
  var json = JSON.stringify(out || []);
  window.__linksResult = json;
  try { if (window.LinksBridge && window.LinksBridge.onLinksExtracted) window.LinksBridge.onLinksExtracted(json); } catch (e) {}
})();
        """

        /** v2.4: ログイン済みページかを判定する JS（サインアウト等のリンクがあるか）。 */
        private const val LOGGED_IN_PROBE_JS = """(function(){try{var t=document.documentElement?document.documentElement.textContent:'';return /サインアウト|ログアウト|ログイン中/.test(t)?'yes':'no';}catch(e){return 'no';}})()"""

        /** パスコード入力欄を返す JS 式（見つからなければ null）。 */
        private const val PASS_INPUT_JS = """(function(){
          function vis(e){ return e && e.offsetParent !== null; }
          var byOtp = document.querySelector('input[autocomplete="one-time-code"],input[autocomplete=one-time-code]');
          if (vis(byOtp)) return byOtp;
          var inputs = document.querySelectorAll('input');
          var re = /(pass|code|otp|verif|auth|pin|認証|パス|ワンタイム)/i;
          for (var i=0;i<inputs.length;i++){
            var el = inputs[i];
            if (!vis(el)) continue;
            var t = el.type || 'text';
            if (t === 'hidden' || t === 'password') continue;
            var hay = [el.name, el.id, el.placeholder, el.getAttribute('aria-label'), el.className].join(' ');
            if (re.test(hay) && (t === 'tel' || t === 'text' || t === 'number')) return el;
          }
          return null;
        })()"""
    }
}
