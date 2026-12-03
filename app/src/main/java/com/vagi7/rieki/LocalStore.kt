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

    init {
        migrateFromV1()
    }

    /** v1（Compose版, prefs名 rieki_local）のアカウント・ローカル抽選を引き継ぐ。 */
    private fun migrateFromV1() {
        if (prefs.getBoolean("migrated_v1", false)) return
        val old = context.applicationContext.getSharedPreferences("rieki_local", Context.MODE_PRIVATE)
        if (prefs.getString("accounts", null) == null) {
            val arr = runCatching { JSONArray(old.getString("accounts", "[]")) }.getOrNull()
            if (arr != null && arr.length() > 0) {
                val out = JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    out.put(JSONObject().apply {
                        put("id", o.optString("id", java.util.UUID.randomUUID().toString()))
                        put("service", "ポケモンセンターオンライン")
                        put("label", o.optString("label", "本垢"))
                        put("name", "")
                        put("birthday", "")
                        put("postal", "")
                        put("address", "")
                        put("phone", "")
                        put("email", o.optString("login", ""))
                        put("password", "")
                        put("memo", o.optString("memo", ""))
                    })
                }
                prefs.edit().putString("accounts", out.toString()).apply()
            }
        }
        if (prefs.getString("customCampaigns", null) == null) {
            val arr = runCatching { JSONArray(old.getString("local_campaigns", "[]")) }.getOrNull()
            if (arr != null && arr.length() > 0) {
                val out = JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    out.put(JSONObject().apply {
                        put("id", "v1-" + o.optString("id", java.util.UUID.randomUUID().toString()))
                        put("title", o.optString("title", ""))
                        put("store", o.optString("store", "その他"))
                        put("type", o.optString("type", "抽選"))
                        put("url", o.optString("url", ""))
                        put("note", o.optString("note", ""))
                        put("local", true)
                        put("date", "")
                    })
                }
                prefs.edit().putString("customCampaigns", out.toString()).apply()
            }
        }
        prefs.edit().putBoolean("migrated_v1", true).apply()
    }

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

    fun dataSource(): String {
        val cached = File(File(context.filesDir, "data"), "profit-latest.json")
        if (!cached.isFile) return "asset"
        // キャッシュが同梱版と同じ内容なら「同梱データ」として見せる（v2.5.1）
        val same = runCatching {
            cached.readBytes().contentEquals(context.assets.open("data/profit-latest.json").use { it.readBytes() })
        }.getOrDefault(false)
        return if (same) "asset" else "cache"
    }

    fun cachedHtml(): File = File(File(context.filesDir, "web"), "index.html")

    /** 表示中の HTML が同梱版と同じか（同梱データ表示中の見せ方に使う）。 */
    fun cachedHtmlIsBundled(): Boolean {
        val cached = cachedHtml()
        if (!cached.isFile) return true
        return runCatching {
            cached.readBytes().contentEquals(context.assets.open("web/index.html").use { it.readBytes() })
        }.getOrDefault(false)
    }

    /**
     * v2.5.1: APK を入れ替えても filesDir のキャッシュが優先されるため、
     * 同梱データのほうが新しいときはキャッシュを同梱版で作り直す。
     * （GitHub が古いままでも、新しく入れた APK の画面・データをすぐ見せるための処理）
     */
    fun ensureBundledContent(): Boolean {
        val bundleStamp = DataStamp.latestOf(DataStamp.FILES.map { assetBytes(it)?.let(DataStamp::stampOf) })
        val cacheStamps = DataStamp.FILES.map { cacheBytes(it)?.let(DataStamp::stampOf) }
        val lastVersion = prefs.getInt(KEY_BUNDLE_VERSION, 0)
        val upgraded = lastVersion != BuildConfig.VERSION_CODE
        if (upgraded) prefs.edit().putInt(KEY_BUNDLE_VERSION, BuildConfig.VERSION_CODE).apply()
        if (cacheStamps.all { it == null }) return false // キャッシュが無ければ assets がそのまま使われる
        val cacheStamp = DataStamp.latestOf(cacheStamps)
        if (bundleStamp == null) return false
        // v2.5.2: APK が入れ替わったときは、データの日時が同じでも同梱の画面でキャッシュを作り直す。
        // GitHub が古いままだと同期は走らず、同梱した UI 修正が端末のキャッシュに隠れてしまうため。
        // ただしキャッシュのほうが新しい（GitHub から新しい内容を取れている）場合は残す。
        val bundleNewer = cacheStamp == null || cacheStamp < bundleStamp
        val sameStamp = cacheStamp != null && cacheStamp == bundleStamp
        if (!bundleNewer && !(upgraded && sameStamp)) return false
        var copied = false
        for (local in bundledFiles) {
            val bytes = assetBytes(local) ?: continue
            val target = File(File(context.filesDir, local.substringBeforeLast('/')), local.substringAfterLast('/'))
            target.parentFile?.mkdirs()
            if (target.isFile && runCatching { target.readBytes().contentEquals(bytes) }.getOrDefault(false)) continue
            runCatching { target.writeBytes(bytes) }.onSuccess { copied = true }
        }
        return copied
    }

    private fun assetBytes(path: String): ByteArray? =
        runCatching { context.assets.open(path).use { it.readBytes() } }.getOrNull()

    private fun cacheBytes(path: String): ByteArray? {
        val f = File(File(context.filesDir, path.substringBeforeLast('/')), path.substringAfterLast('/'))
        return if (f.isFile) runCatching { f.readBytes() }.getOrNull() else null
    }

    fun bootstrapJson(meta: JSONObject): String {
        val root = JSONObject()
        root.put("profit", readDataJson("profit-latest.json"))
        root.put("history", readDataJson("profit-history.json"))
        root.put("campaigns", readDataJson("campaigns.json"))
        root.put("watchlist", readDataJson("watchlist.json"))
        root.put("stores", readDataJson("stores.json"))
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
        store.put("customItems", array("customItems"))
        store.put("visitStores", array("visitStores"))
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

        /** 最後に同梱版でキャッシュを作り直した APK の versionCode。 */
        const val KEY_BUNDLE_VERSION = "bundleVersionCode"

        /** APK に同梱しているファイル（RemoteSync.FILES と同じ）。 */
        private val bundledFiles = listOf(
            "web/index.html",
            "data/profit-latest.json",
            "data/profit-history.json",
            "data/campaigns.json",
            "data/watchlist.json",
            "data/stores.json",
            "data/profit-latest.png",
            "data/profit-latest-smartphone.png",
            "data/profit-latest-game1.png",
            "data/profit-latest-game2.png",
            "data/profit-latest-appliance.png"
        )
    }
}
