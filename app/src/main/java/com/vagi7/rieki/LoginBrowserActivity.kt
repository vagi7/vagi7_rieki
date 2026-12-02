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
    private var linksPending = false
    private var linksAttemptSilent = false
    private var linksAutoRetries = 0
    private var linksFinishing = false
    private var linksNavigatedSim = false
    private val autoTriedUrls = mutableSetOf<String>()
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
                    // LinksMate: ログイン後のマイページに来たら自動で回線を取り込む
                    if (mode == MODE_LINKSMATE && !linksFinishing) {
                        val u = url ?: ""
                        if (isLinksMypage(u) && autoTriedUrls.add(u)) {
                            view.postDelayed({ extractLinksmate(silent = true) }, 700)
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

    private fun extractLinksmate(silent: Boolean = false) {
        if (linksFinishing) return
        if (linksPending) return
        linksPending = true
        linksAttemptSilent = silent
        if (!silent) toast("回線情報を取得しています…")
        // 結果は LinksBridge.onLinksExtracted 経由で戻る（fetch を待つため）
        webView.evaluateJavascript(LINKSMATE_JS) { _ -> }
        webView.postDelayed({
            if (linksPending) {
                linksPending = false
                onLinksFailed(silent)
            }
        }, 15000)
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
            webView.loadUrl("https://linksmate.jp/mypage/sim/")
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
         * LinksMate マイページから回線番号・グループ・SIM種別・状態を取るJS。
         * 1) 現在のページ（document）を解析し、
         * 2) 0件なら /mypage/sim/ などを fetch（Cookie同送）して解析する。
         * 結果は window.LinksBridge.onLinksExtracted(JSON) で返す。
         * 番号はハイフンあり（080-1234-5678）となし（08012345678）の両方に対応。
         */
        private const val LINKSMATE_JS = """(async function(){
          function linksDigits(s){
            return String(s == null ? '' : s).replace(/[０-９]/g, function(c){ return String.fromCharCode(c.charCodeAt(0) - 0xFEE0); });
          }
          function linksFmt(d){
            if (/^0[6-9]0[0-9]{8}$/.test(d)) return d.slice(0,3) + '-' + d.slice(3,7) + '-' + d.slice(7);
            return d;
          }
          function linksRe(){ return /0[6-9]0[\-\s]?[0-9]{4}[\-\s]?[0-9]{4}(?![0-9])/g; }
          function linksGroupOf(s){
            var t = String(s == null ? '' : s);
            var g = t.match(/グループ\s*([0-9]{1,3})/) || t.match(/group\s*([0-9]{1,3})/i);
            return g ? g[1] : '';
          }
          function linksTypeOf(s){
            var t = String(s == null ? '' : s);
            if (/e[\s-]?sim|ｅｓｉｍ/i.test(t)) return 'eSIM';
            if (/物理|SIMカード|プラスチック/.test(t)) return '物理SIM';
            return '';
          }
          function linksAdd(out, seen, num, ctxNear, ctxFar, confident){
            var d = linksDigits(num).replace(/[^0-9]/g, '');
            if (d.length !== 11 || !/^0[6-9]0/.test(d)) return;
            var near = String(ctxNear == null ? '' : ctxNear);
            var far = String(ctxFar == null ? ctxNear : ctxFar);
            var grp = linksGroupOf(near) || linksGroupOf(far);
            var typ = linksTypeOf(near) || linksTypeOf(far);
            var canceled = /解約|利用停止|停止中|休止中|MNP転出/.test(near);
            var active = /利用中|契約中|ご利用中|アクティブ/.test(near);
            if (seen[d] !== undefined){
              var e = out[seen[d]];
              if (!e.group && grp) e.group = grp;
              if (!e.simType && typ) e.simType = typ;
              if (!confident && !e.confident && canceled && !active) e.status = 'canceled';
              if (confident) e.confident = true;
              return;
            }
            seen[d] = out.length;
            out.push({ number: linksFmt(d), group: grp, simType: typ, status: (canceled && !active) ? 'canceled' : 'active', confident: !!confident });
          }
          function linksTextOf(doc){
            var skip = { SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1, SVG: 1, HEAD: 1 };
            var parts = [];
            function walk(node){
              if (!node) return;
              if (node.nodeType === 3){ parts.push(node.nodeValue); return; }
              if (node.nodeType !== 1) return;
              var tag = node.tagName ? node.tagName.toUpperCase() : '';
              if (skip[tag]) return;
              if (tag === 'BR'){ parts.push('\n'); return; }
              var block = /^(P|DIV|LI|UL|OL|TR|TD|TH|TABLE|TBODY|THEAD|H[1-6]|SECTION|ARTICLE|HEADER|FOOTER|DL|DT|DD|LABEL|SPAN|A|BUTTON|OPTION|SELECT)$/.test(tag);
              if (block) parts.push('\n');
              for (var c = node.firstChild; c; c = c.nextSibling) walk(c);
              if (block) parts.push('\n');
            }
            walk(doc.body || doc.documentElement);
            return parts.join('').replace(/\u00a0/g, ' ');
          }
          function linksParseText(text, out, seen){
            var lines = linksDigits(text).split(/\r?\n+/).map(function(s){ return s.replace(/[\s\u3000]+/g, ' ').trim(); }).filter(Boolean);
            for (var i = 0; i < lines.length; i++){
              var re = linksRe(), m;
              while ((m = re.exec(lines[i])) !== null){
                var near = [lines[i-2], lines[i-1], lines[i], lines[i+1], lines[i+2]].filter(Boolean).join(' ');
                var far = [lines[i-4], lines[i-3], lines[i-2], lines[i-1], lines[i], lines[i+1], lines[i+2], lines[i+3], lines[i+4]].filter(Boolean).join(' ');
                linksAdd(out, seen, m[0], near, far, false);
              }
            }
            return out;
          }
          function linksParseDoc(doc){
            var out = [], seen = {};
            if (!doc || !doc.body) return out;
            var nodes = doc.querySelectorAll('tr, li, dl, p, section, article, div');
            for (var i = 0; i < nodes.length; i++){
              var el = nodes[i];
              var t = (el.textContent || '').replace(/[\s\u3000]+/g, ' ').trim();
              if (!t || t.length > 500) continue;
              var re = linksRe(), m, nums = [];
              while ((m = re.exec(t)) !== null) nums.push(m[0]);
              if (!nums.length || nums.length > 2) continue;
              for (var j = 0; j < nums.length; j++) linksAdd(out, seen, nums[j], t, t, true);
            }
            linksParseText(linksTextOf(doc), out, seen);
            return out;
          }
          var out = [];
          try {
            out = linksParseDoc(document);
            if (!out.length){
              var paths = ['/mypage/sim/', '/mypage/sim', '/mypage/'];
              for (var i = 0; i < paths.length; i++){
                try {
                  var res = await fetch(paths[i], { credentials: 'include', cache: 'no-store', headers: { 'Accept': 'text/html,application/xhtml+xml' } });
                  if (!res || !res.ok) continue;
                  if (/login|signin/i.test(res.url || '')) continue;
                  var html = await res.text();
                  if (!html || html.length < 200) continue;
                  var got = linksParseDoc(new DOMParser().parseFromString(html, 'text/html'));
                  if (got.length){ out = got; break; }
                } catch (e) {}
              }
            }
          } catch (e) { out = out || []; }
          var json = JSON.stringify(out || []);
          window.__linksResult = json;
          try { if (window.LinksBridge && window.LinksBridge.onLinksExtracted) window.LinksBridge.onLinksExtracted(json); } catch (e) {}
        })();"""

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
