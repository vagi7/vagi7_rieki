package com.vagi7.rieki

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 端末内ストレージ。
 *
 * - 個人情報（アカウント・SIM・抽選状況・メモ）は SharedPreferences のみ。
 *   アプリの allowBackup=false によりクラウドバックアップにも出さない。
 * - GitHub 由来のデータ（利益表・抽選一覧）は filesDir/data にキャッシュし、
 *   未取得なら assets/data の同梱データを使う。
 */
class LocalStore(private val context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getString(key: String): String? = prefs.getString(key, null)

    fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    fun all(): Map<String, String> = prefs.all.entries.associate { (k, v) -> k to (v?.toString() ?: "") }

    /** filesDir/data のキャッシュ → assets/data の順で JSON を読む。 */
    fun readDataJson(name: String): JSONObject {
        val cached = File(File(context.filesDir, "data"), name)
        val text = if (cached.isFile) {
            runCatching { cached.readText() }.getOrNull()
        } else {
            runCatching { context.assets.open("data/$name").bufferedReader().use { it.readText() } }.getOrNull()
        }
        return runCatching { JSONObject(text ?: "{}") }.getOrElse { JSONObject() }
    }

    fun dataSource(): String =
        if (File(File(context.filesDir, "data"), "profit-latest.json").isFile) "cache" else "asset"

    fun cachedHtml(): File = File(File(context.filesDir, "web"), "index.html")

    fun bootstrapJson(meta: JSONObject): String {
        val root = JSONObject()
        root.put("profit", readDataJson("profit-latest.json"))
        root.put("history", readDataJson("profit-history.json"))
        root.put("campaigns", readDataJson("campaigns.json"))
        root.put("watchlist", readDataJson("watchlist.json"))
        root.put("store", storeJson())
        root.put("meta", meta)
        return root.toString()
    }

    private fun storeJson(): JSONObject {
        val store = JSONObject()
        store.put("accounts", array("accounts"))
        store.put("sims", array("sims"))
        store.put("lottery", obj("lottery"))
        store.put("customCampaigns", array("customCampaigns"))
        store.put("services", array("services"))
        prefs.getString("carriers", null)?.let { raw ->
            runCatching { JSONArray(raw) }.getOrNull()?.let { store.put("carriers", it) }
        }
        store.put("campaignMeta", obj("campaignMeta"))
        store.put("pat", prefs.getString(KEY_PAT, "") ?: "")
        return store
    }

    private fun array(key: String): JSONArray = runCatching { JSONArray(prefs.getString(key, "[]") ?: "[]") }.getOrElse { JSONArray() }

    private fun obj(key: String): JSONObject = runCatching { JSONObject(prefs.getString(key, "{}") ?: "{}") }.getOrElse { JSONObject() }

    // 起動時に既存の個人データを壊さない（読み取りだけ）
    companion object {
        const val PREFS_NAME = "rieki_store"
        const val KEY_PAT = "pat"
    }
}
