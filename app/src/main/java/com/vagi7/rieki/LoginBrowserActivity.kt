package com.vagi7.rieki

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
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
    private var linksNotified = false
    private val bg = Executors.newSingleThreadExecutor()
    private val gmail by lazy { GmailAuth(this) }

    private data class Fields(
        val email: String = "",
        val password: String = "",
        val phone: String = "",
        val name: String = "",
        val birthday: String = "",
        val label: String = ""
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        fields = parseFields(intent.getStringExtra(EXTRA_FIELDS))
        mode = intent.getStringExtra(EXTRA_MODE) ?: ""
        val url = intent.getStringExtra(EXTRA_URL) ?: "https://www.google.com/"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        root = container

        container.addView(buildTopBar())
        container.addView(buildChipRow())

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
                    // アカウントから開いた場合は、ログイン画面が現れるまで自動入力を試す
                    if (!autoFilled && (fields.email.isNotBlank() || fields.password.isNotBlank())) {
                        autofill(silent = true)
                    }
                    // パスコード画面なら、Gmail連携済みのときだけ自動で拾う
                    if (!passcodeTried) {
                        view.evaluateJavascript("($PASS_INPUT_JS)?'yes':'no'") { result ->
                            if (result?.contains("yes") == true) {
                                passcodeTried = true
                                if (gmail.isConnected()) {
                                    view.postDelayed({ fillPasscode(auto = true) }, 900)
                                }
                            }
                        }
                    }
                    // LinksMate: マイページ内の回線数を予備検出してチップに出す
                    if (mode == MODE_LINKSMATE && !linksNotified) {
                        view.evaluateJavascript(LINKSMATE_JS) { result ->
                            val count = runCatching {
                                org.json.JSONArray(decodeJsString(result)).length()
                            }.getOrDefault(0)
                            if (count > 0) {
                                linksNotified = true
                                toast("${count}件の回線を検出。「⚡ 回線を取り込む」で登録できます")
                            }
                        }
                    }
                }
            }
            webChromeClient = WebChromeClient()
            setBackgroundColor(Color.WHITE)
        }
        container.addView(webView)
        setContentView(container)

        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        // セッション分離: 開くたびに Cookie を消してから読み込む
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)
        cm.removeAllCookies {
            runOnUiThread {
                cm.flush()
                webView.loadUrl(url)
            }
        }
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
        bar.addView(chipButton("自動入力", primary = true) { autofill() })
        bar.addView(chipButton("🍪 クリア", primary = false) { clearCookies() })
        bar.addView(chipButton("✕", primary = false) { finish() })
        return bar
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
            toast("Gmail未連携です。設定 → Gmail連携 でつなぐと自動で拾えます（コードをコピーして⚡でもOK）")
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

    private fun clipboardCode(): String? {        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return null
        return Regex("(?<![0-9])([0-9]{6})(?![0-9])").find(text)?.groupValues?.get(1)
    }

    // ---- v2.1: LinksMate の回線取り込み -----------------------------------

    private fun extractLinksmate() {
        webView.evaluateJavascript(LINKSMATE_JS) { result ->
            val json = decodeJsString(result)
            val arr = runCatching { org.json.JSONArray(json) }.getOrNull()
            if (arr == null || arr.length() == 0) {
                toast("回線を検出できませんでした。LinksMateにログインしてマイページを開いてから押してください")
                return@evaluateJavascript
            }
            val out = org.json.JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val num = o.optString("number")
                if (num.isBlank()) continue
                out.put(org.json.JSONObject().apply {
                    put("number", num)
                    put("group", o.optString("group"))
                    put("simType", o.optString("simType"))
                    put("status", o.optString("status", "active"))
                })
            }
            if (out.length() == 0) { toast("回線番号を読み取れませんでした"); return@evaluateJavascript }
            setResult(RESULT_OK, Intent().putExtra(EXTRA_SIMS, out.toString()))
            finish()
        }
    }

    /** evaluateJavascript はJSON文字列を二重引用符で返すので外す。 */
    private fun decodeJsString(raw: String?): String {
        if (raw == null) return "[]"
        val t = raw.trim()
        if (t.startsWith("\"") && t.endsWith("\"")) {
            return runCatching { org.json.JSONTokener(t).nextValue() as? String ?: "[]" }.getOrDefault("[]")
        }
        return t
    }

    private fun clearCookies() {        val cm = CookieManager.getInstance()
        cm.removeAllCookies {
            runOnUiThread {
                cm.flush()
                webView.clearCache(true)
                webView.reload()
                Toast.makeText(this, "Cookieを削除しました", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else finish()
    }

    override fun onDestroy() {
        bg.shutdownNow()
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
                label = o.optString("label")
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
         * LinksMate マイページの本文から回線番号・グループ・SIM種別を拾う。
         * 番号の前後の行を文脈にして、グループ番号や eSIM/物理SIM を推定する。
         */
        private const val LINKSMATE_JS = """(function(){
          try {
            var txt = document.body ? document.body.innerText : '';
            if (!txt) return '[]';
            var lines = txt.split(/\n+/).map(function(s){return s.replace(/\s+/g,' ').trim();}).filter(Boolean);
            var out = [], seen = {};
            for (var i=0;i<lines.length;i++){
              var m = lines[i].match(/0\d{1,4}-\d{2,4}-\d{3,4}/);
              if (!m) continue;
              var num = m[0];
              if (seen[num]) continue;
              seen[num] = 1;
              var ctx = [lines[i-2]||'', lines[i-1]||'', lines[i], lines[i+1]||'', lines[i+2]||''].join(' ');
              var grp = ctx.match(/グループ\s*([0-9]{1,3})/);
              var typ = /eSIM|e-sim/i.test(ctx) ? 'eSIM' : ((/物理|SIMカード/.test(ctx)) ? '物理SIM' : '');
              var canceled = /解約|停止|利用停止/.test(ctx);
              out.push({number:num, group: grp ? grp[1] : '', simType: typ, status: canceled ? 'canceled' : 'active'});
            }
            return JSON.stringify(out);
          } catch(e) { return '[]'; }
        })()"""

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
