package com.vagi7.rieki

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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

/**
 * アプリ内ログインブラウザ。
 * 上に「ワンタップコピー」チップと「自動入力」ボタンを置き、下で対象サイトを開く。
 * Cookie は開くたび・クリアボタンで消せる（複数アカウントの使い分け用）。
 */
class LoginBrowserActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private var fields = Fields()
    private var root: LinearLayout? = null
    private var autoFilled = false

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

    private fun clearCookies() {
        val cm = CookieManager.getInstance()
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

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_FIELDS = "fields"
    }
}
