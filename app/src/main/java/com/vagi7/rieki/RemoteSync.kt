package com.vagi7.rieki

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * GitHub から Web UI とデータを取得して filesDir にキャッシュする。
 *
 * 取得元: raw.githubusercontent.com（公開リポジトリ）
 * 非公開の場合は GitHub API + PAT（ユーザーが設定画面で入力・端末内のみ保存）
 *
 * 失敗したファイルは前回のキャッシュをそのまま残す（オフラインでも動く）。
 *
 * v2.5.1: GitHub 側が端末（同梱 assets / 既存キャッシュ）より古いときは同期を丸ごとスキップする。
 * raw は誰でも最新を返すとは限らず、push が遅れていると同梱の新しい画面・データを
 * 古い内容で上書きしてしまうため（更新日時での比較）。
 */
class RemoteSync(private val context: Context) {

    data class Result(
        val htmlChanged: Boolean,
        val fetched: Int,
        val failed: Int,
        val error: String?,
        /** remote がローカルより古く、同期をスキップした */
        val staleRemote: Boolean = false,
        /** 比較に使った日時（epoch millis）。表示用 */
        val remoteStamp: Long? = null,
        val localStamp: Long? = null
    )

    private val base = "https://raw.githubusercontent.com/$OWNER/$REPO/$BRANCH"
    private val apiBase = "https://api.github.com/repos/$OWNER/$REPO/contents"

    fun sync(token: String): Result {
        var htmlChanged = false
        var fetched = 0
        var failed = 0
        var lastError: String? = null

        // 先に「新しいデータか」の判定材料（抽選・利益表）だけを取る。
        // 古ければ何も書かずに戻す（同梱 assets / 既存キャッシュを保持）。
        val preloaded = HashMap<String, ByteArray>()
        var remoteStamp: Long? = null
        for (f in DataStamp.FILES) {
            val b = try {
                download("$base/$f", token) ?: downloadApi(f, token)
            } catch (e: Exception) {
                lastError = e.message
                null
            }
            if (b == null || b.isEmpty()) continue
            preloaded[f] = b
            DataStamp.stampOf(b)?.let { s -> remoteStamp = if (remoteStamp == null) s else maxOf(remoteStamp!!, s) }
        }
        var localStamp: Long? = null
        for (f in DataStamp.FILES) {
            val b = baselineBytes(f) ?: continue
            DataStamp.stampOf(b)?.let { s -> localStamp = if (localStamp == null) s else maxOf(localStamp!!, s) }
        }
        val remoteMs = remoteStamp
        val localMs = localStamp
        if (remoteMs != null && localMs != null && remoteMs < localMs) {
            return Result(
                htmlChanged = false, fetched = 0, failed = 0, error = null,
                staleRemote = true, remoteStamp = remoteMs, localStamp = localMs
            )
        }

        for ((remotePath, local) in FILES) {
            val bytes = preloaded[remotePath] ?: try {
                download("$base/$remotePath", token) ?: downloadApi(remotePath, token)
            } catch (e: Exception) {
                lastError = e.message
                null
            }
            if (bytes == null || bytes.isEmpty()) {
                failed++
                continue
            }
            val target = File(File(context.filesDir, local.substringBeforeLast('/')), local.substringAfterLast('/'))
            target.parentFile?.mkdirs()
            val changed = !target.isFile || !target.readBytes().contentEquals(bytes)
            if (changed) {
                val tmp = File(target.parentFile, target.name + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(bytes)
                    tmp.delete()
                }
                if (local.endsWith("index.html")) htmlChanged = true
            }
            fetched++
        }
        return Result(htmlChanged, fetched, failed, if (fetched == 0) lastError else null, remoteStamp = remoteStamp, localStamp = localStamp)
    }

    /** 端末側の基準（あればキャッシュ、なければ同梱 assets）の内容。 */
    private fun baselineBytes(local: String): ByteArray? {
        val cached = File(File(context.filesDir, local.substringBeforeLast('/')), local.substringAfterLast('/'))
        if (cached.isFile) return runCatching { cached.readBytes() }.getOrNull()
        return runCatching { context.assets.open(local).use { it.readBytes() } }.getOrNull()
    }

    /**
     * 1回の sync で使うキャッシュ破棄トークン。
     * raw.githubusercontent.com は CDN が最大5分ほど同じ内容を返すため、
     * クエリに ?t=<現在時刻> を足して必ず別URLとして取得する（↻ を押した瞬間に反映させる）。
     */
    private val cacheBust = System.currentTimeMillis().toString()

    private fun withCacheBust(url: String): String =
        url + (if (url.contains("?")) "&" else "?") + "t=" + cacheBust

    private fun download(url: String, token: String): ByteArray? {
        val conn = URL(withCacheBust(url)).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 15000
        conn.instanceFollowRedirects = true
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", "RiekiApp/2.1 (Android)")
        conn.setRequestProperty("Cache-Control", "no-cache, no-store, max-age=0")
        conn.setRequestProperty("Pragma", "no-cache")
        if (token.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
        return try {
            if (conn.responseCode !in 200..299) null else conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    /** 非公開リポジトリ用: GitHub Contents API で raw を取得。 */
    private fun downloadApi(path: String, token: String): ByteArray? {
        if (token.isBlank()) return null
        val conn = URL(withCacheBust("$apiBase/$path?ref=$BRANCH")).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 20000
        conn.useCaches = false
        conn.setRequestProperty("Accept", "application/vnd.github.raw")
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        conn.setRequestProperty("Cache-Control", "no-cache")
        conn.setRequestProperty("User-Agent", "RiekiApp/2.1 (Android)")
        return try {
            if (conn.responseCode !in 200..299) null else conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val OWNER = "vagi7"
        private const val REPO = "vagi7_rieki"
        private const val BRANCH = "main"

        /** remote path to local path (filesDir 配下) */
        private val FILES = listOf(
            "web/index.html" to "web/index.html",
            "data/profit-latest.json" to "data/profit-latest.json",
            "data/profit-history.json" to "data/profit-history.json",
            "data/campaigns.json" to "data/campaigns.json",
            "data/watchlist.json" to "data/watchlist.json",
            // v2.7: 店舗来店カレンダー用の実店舗リスト（ヨドバシ/ビック/ヤマダ）
            "data/stores.json" to "data/stores.json",
            "data/profit-latest.png" to "data/profit-latest.png",
            // v2.5.5: 一覧画像の4分割（スマホ・ゲーム①・ゲーム②・家電）
            "data/profit-latest-smartphone.png" to "data/profit-latest-smartphone.png",
            "data/profit-latest-game1.png" to "data/profit-latest-game1.png",
            "data/profit-latest-game2.png" to "data/profit-latest-game2.png",
            "data/profit-latest-appliance.png" to "data/profit-latest-appliance.png"
        )
    }
}
