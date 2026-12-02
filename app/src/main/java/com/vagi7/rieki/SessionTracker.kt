package com.vagi7.rieki

import android.content.Context
import android.webkit.CookieManager

/**
 * v2.4: 1アカウント・ログイン維持サービス（Amazon / プレバン）のログイン状態。
 *
 * - WebView の Cookie（Amazon は at-acbjp / x-acbjp など）で判定
 * - ログイン後の「ログイン画面ではないページ」を開けたことを SharedPreferences に記録
 * - アプリ内のログアウト（🍪）を押したときだけ記録を消す
 */
object SessionTracker {
    const val AMAZON = "amazon"
    const val BANDAI = "bandai"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(LocalStore.PREFS_NAME, Context.MODE_PRIVATE)

    fun markLoggedIn(context: Context, key: String) {
        if (key.isEmpty()) return
        prefs(context).edit().putBoolean("loggedIn_" + key, true).apply()
    }

    fun clear(context: Context, key: String) {
        if (key.isEmpty()) return
        prefs(context).edit().remove("loggedIn_" + key).apply()
    }

    fun isLoggedIn(context: Context, key: String): Boolean =
        key.isNotEmpty() && prefs(context).getBoolean("loggedIn_" + key, false)

    /** URL とラベルからサービスを判定する。 */
    fun keyFor(url: String?, label: String): String {
        val u = (url ?: "").lowercase()
        val l = label ?: ""
        if (u.contains("amazon.") || Regex("amazon", RegexOption.IGNORE_CASE).containsMatchIn(l)) return AMAZON
        if (u.contains("p-bandai.jp") || u.contains("bandainamco") ||
            Regex("プレミアムバンダイ|プレバン|p-bandai", RegexOption.IGNORE_CASE).containsMatchIn(l)
        ) return BANDAI
        return ""
    }

    /** ログイン（サインイン）画面らしい URL か。 */
    fun isLoginPage(url: String?): Boolean {
        val u = (url ?: "").lowercase()
        if (u.isEmpty()) return true
        return u.contains("/ap/signin") || u.contains("/gp/sign-in") ||
            u.contains("/signin") || u.contains("/sign-in") ||
            u.contains("/login") || u.contains("id.bandainamcoent.co.jp")
    }

    /** Cookie からログイン済みと分かるサービス（Amazon のみ確実な名前が分かっている）。 */
    fun cookieLoggedIn(context: Context, key: String): Boolean {
        if (key != AMAZON) return false
        val cm = CookieManager.getInstance()
        val cookie = runCatching { cm.getCookie("https://www.amazon.co.jp/") }.getOrNull() ?: return false
        return cookie.split(";").any { part ->
            val name = part.substringBefore("=").trim()
            val value = part.substringAfter("=", "").trim()
            (name == "at-acbjp" || name == "x-acbjp" || name == "sess-at-acbjp") &&
                value.isNotEmpty() && value != "-"
        }
    }

    /** Cookie と記録の両方を見た判定。 */
    fun loggedIn(context: Context, key: String): Boolean =
        key.isNotEmpty() && (isLoggedIn(context, key) || cookieLoggedIn(context, key))
}
