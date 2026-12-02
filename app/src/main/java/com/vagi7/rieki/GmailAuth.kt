package com.vagi7.rieki

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Gmail のパスコード（ワンタイムコード）自動取得。
 *
 * 方式: OAuth 2.0 Authorization Code + PKCE（ループバックリダイレクト）
 *  - ユーザーが Google Cloud で「デスクトップ アプリ」の OAuth クライアントIDを作り、
 *    設定に入力 → アプリ内からブラウザで同意 → http://127.0.0.1:<port> で code を受け取る。
 *  - 取得した refresh_token で以後は自動更新（gmail.readonly スコープ）。
 *
 * クライアントIDなしでトークンを得る方法は Google 側に存在しないため、
 * 未設定のときはクリップボードの6桁コードを読むフォールバックで動く（LoginBrowserActivity）。
 */
class GmailAuth(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(LocalStore.PREFS_NAME, Context.MODE_PRIVATE)

    data class Tokens(val access: String, val refresh: String, val expiresAt: Long)

    fun isConfigured(): Boolean = clientId().isNotBlank()

    fun isConnected(): Boolean = !prefs.getString(KEY_REFRESH, "").isNullOrBlank()

    fun connectedEmail(): String = prefs.getString(KEY_EMAIL, "") ?: ""

    fun clientId(): String = prefs.getString(KEY_CLIENT_ID, "")?.trim() ?: ""

    fun saveClient(clientId: String, clientSecret: String) {
        prefs.edit()
            .putString(KEY_CLIENT_ID, clientId.trim())
            .putString(KEY_CLIENT_SECRET, clientSecret.trim())
            .apply()
    }

    fun disconnect() {
        prefs.edit()
            .remove(KEY_REFRESH).remove(KEY_ACCESS).remove(KEY_EXPIRES).remove(KEY_EMAIL)
            .apply()
    }

    fun statusJson(): JSONObject = JSONObject().apply {
        put("configured", isConfigured())
        put("connected", isConnected())
        put("email", connectedEmail())
        put("clientId", maskClientId(clientId()))
        put("expiresAt", prefs.getLong(KEY_EXPIRES, 0L))
    }

    // ---- 認可フロー ------------------------------------------------------

    /**
     * ブラウザで同意画面を開き、戻ってきた code を待ってトークンに交換する（ブロッキング）。
     * UI スレッド以外から呼ぶこと。結果は JSON で返す。
     */
    fun connect(clientId: String, clientSecret: String): JSONObject {
        // 設定画面で空のまま押された場合は、保存済みのID/シークレットを使う
        val cid = clientId.trim().ifBlank { this.clientId() }
        val secret = clientSecret.trim().ifBlank { prefs.getString(KEY_CLIENT_SECRET, "") ?: "" }
        if (cid.isBlank()) return error("クライアントIDが未入力です（設定 → Gmail連携）")
        saveClient(cid, secret)

        val verifier = randomUrlSafe(64)
        val challenge = base64Url(sha256(verifier))
        val state = randomUrlSafe(16)
        val server = try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        } catch (e: Exception) {
            return error("ローカル受信用のソケットを開けませんでした: ${e.message}")
        }
        val port = server.localPort
        val redirect = "http://127.0.0.1:$port/oauth2"
        try {
            val authUrl = Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
                .appendQueryParameter("client_id", cid)
                .appendQueryParameter("redirect_uri", redirect)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", SCOPE)
                .appendQueryParameter("code_challenge", challenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .appendQueryParameter("access_type", "offline")
                .appendQueryParameter("prompt", "consent")
                .appendQueryParameter("include_granted_scopes", "true")
                .build().toString()

            appContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })

            server.soTimeout = 240_000
            val socket = try {
                server.accept()
            } catch (e: Exception) {
                return error("認可がタイムアウトしました（4分以内にGoogleの画面で許可してください）")
            }
            val params: Map<String, String>
            socket.use { s ->
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val requestLine = reader.readLine() ?: ""
                // 残りのヘッダは読み捨て
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val target = requestLine.split(" ").getOrNull(1) ?: ""
                val query = target.substringAfter('?', "")
                params = query.split('&').mapNotNull {
                    if (!it.contains('=')) null
                    else UrlCodec.decode(it.substringBefore('=')) to UrlCodec.decode(it.substringAfter('='))
                }.toMap()
                val html = if (params["code"] != null) {
                    "<!doctype html><meta charset='utf-8'><title>リエキ手帳</title>" +
                        "<body style='font-family:sans-serif;padding:32px;text-align:center'>" +
                        "<h2>Gmail連携が完了しました</h2><p>アプリに戻ってください。</p></body>"
                } else {
                    "<!doctype html><meta charset='utf-8'><title>リエキ手帳</title>" +
                        "<body style='font-family:sans-serif;padding:32px;text-align:center'>" +
                        "<h2>連携できませんでした</h2><p>${escapeHtml(params["error"] ?: "unknown")}</p></body>"
                }
                val bytes = html.toByteArray(Charsets.UTF_8)
                val head = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                val out: OutputStream = s.getOutputStream()
                out.write(head.toByteArray(Charsets.US_ASCII))
                out.write(bytes)
                out.flush()
            }

            val code = params["code"]
            val errorParam = params["error"]
            if (code.isNullOrBlank()) {
                return error(
                    when (errorParam) {
                        "access_denied" -> "Googleの画面で許可がキャンセルされました"
                        null -> "認可コードを受け取れませんでした"
                        else -> "Googleがエラーを返しました: $errorParam"
                    }
                )
            }
            val returnedState = params["state"]
            if (returnedState != null && returnedState != state) {
                return error("state が一致しません（もう一度お試しください）")
            }

            val token = exchangeCode(cid, secret, code, verifier, redirect)
            if (token == null) return error("トークン交換に失敗しました。クライアントID/シークレットと、OAuthクライアントの種類（デスクトップ アプリ）を確認してください")
            val email = fetchEmail(token.access)
            prefs.edit()
                .putString(KEY_CLIENT_ID, cid)
                .putString(KEY_CLIENT_SECRET, secret)
                .putString(KEY_ACCESS, token.access)
                .putString(KEY_REFRESH, token.refresh)
                .putLong(KEY_EXPIRES, token.expiresAt)
                .putString(KEY_EMAIL, email)
                .apply()
            return JSONObject().apply {
                put("ok", true)
                put("email", email)
            }
        } catch (e: Exception) {
            return error("連携に失敗しました: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            runCatching { server.close() }
        }
    }

    private fun exchangeCode(clientId: String, secret: String, code: String, verifier: String, redirect: String): Tokens? {
        val body = buildString {
            append("grant_type=authorization_code")
            append("&code=").append(URLEncoder.encode(code, "UTF-8"))
            append("&client_id=").append(URLEncoder.encode(clientId, "UTF-8"))
            append("&redirect_uri=").append(URLEncoder.encode(redirect, "UTF-8"))
            append("&code_verifier=").append(URLEncoder.encode(verifier, "UTF-8"))
            if (secret.isNotBlank()) append("&client_secret=").append(URLEncoder.encode(secret, "UTF-8"))
        }
        val json = postForm("https://oauth2.googleapis.com/token", body) ?: return null
        val access = json.optString("access_token")
        if (access.isBlank()) return null
        val expiresIn = json.optLong("expires_in", 3600)
        return Tokens(
            access = access,
            refresh = json.optString("refresh_token"),
            expiresAt = System.currentTimeMillis() + expiresIn * 1000
        )
    }

    private fun refresh(): String? {
        val refresh = prefs.getString(KEY_REFRESH, "") ?: return null
        val cid = clientId()
        if (refresh.isBlank() || cid.isBlank()) return null
        val secret = prefs.getString(KEY_CLIENT_SECRET, "") ?: ""
        val body = buildString {
            append("grant_type=refresh_token")
            append("&refresh_token=").append(URLEncoder.encode(refresh, "UTF-8"))
            append("&client_id=").append(URLEncoder.encode(cid, "UTF-8"))
            if (secret.isNotBlank()) append("&client_secret=").append(URLEncoder.encode(secret, "UTF-8"))
        }
        val json = postForm("https://oauth2.googleapis.com/token", body) ?: return null
        val access = json.optString("access_token")
        if (access.isBlank()) return null
        val expiresIn = json.optLong("expires_in", 3600)
        prefs.edit()
            .putString(KEY_ACCESS, access)
            .putLong(KEY_EXPIRES, System.currentTimeMillis() + expiresIn * 1000)
            .apply()
        return access
    }

    private fun accessToken(): String? {
        val current = prefs.getString(KEY_ACCESS, "") ?: ""
        val expires = prefs.getLong(KEY_EXPIRES, 0L)
        return if (current.isNotBlank() && expires > System.currentTimeMillis() + 60_000) current else refresh()
    }

    private fun fetchEmail(access: String): String {
        val text = getJson("https://www.googleapis.com/oauth2/v2/userinfo", access) ?: return ""
        return runCatching { JSONObject(text).optString("email") }.getOrDefault("")
    }

    // ---- Gmail 読み取り --------------------------------------------------

    /**
     * 直近のメールからパスコードを探す（ブロッキング）。
     * 戻り値: {ok, code, from, subject, time, error}
     */
    fun latestCode(): JSONObject {
        if (!isConnected()) return error("Gmailが未連携です（設定 → Gmail連携）")
        val token = accessToken() ?: return error("Gmailの認証が切れました。設定から再連携してください")
        val query = "newer_than:1d (from:pokemoncenter-online.com OR from:amazon.co.jp OR from:p-bandai.jp OR from:pokemon.co.jp)"
        val listUrl = "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=8&q=" + URLEncoder.encode(query, "UTF-8")
        val listText = getJson(listUrl, token) ?: return error("Gmailを読めませんでした（権限または通信を確認）")
        val ids = runCatching {
            val arr = JSONObject(listText).optJSONArray("messages") ?: return error("パスコードのメールが見つかりませんでした")
            (0 until arr.length()).map { arr.getJSONObject(it).optString("id") }
        }.getOrElse { return error("Gmailの応答を解析できませんでした") }
        if (ids.isEmpty()) return error("直近24時間にパスコードのメールはありません")

        var fallback: JSONObject? = null
        for (id in ids) {
            val url = "https://gmail.googleapis.com/gmail/v1/users/me/messages/$id" +
                "?format=metadata&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Date"
            val text = getJson(url, token) ?: continue
            val msg = runCatching { JSONObject(text) }.getOrNull() ?: continue
            val headers = msg.optJSONObject("payload")?.optJSONArray("headers")
            fun header(name: String): String {
                if (headers == null) return ""
                for (i in 0 until headers.length()) {
                    val h = headers.optJSONObject(i) ?: continue
                    if (h.optString("name").equals(name, true)) return h.optString("value")
                }
                return ""
            }
            val subject = header("Subject")
            val from = header("From")
            val internal = msg.optString("internalDate").toLongOrNull() ?: 0L
            val snippet = msg.optString("snippet")
            val code = extractCode(subject + " " + snippet) ?: continue
            val result = JSONObject().apply {
                put("ok", true)
                put("code", code)
                put("from", from)
                put("subject", subject)
                put("time", internal)
            }
            val ageMin = if (internal > 0) (System.currentTimeMillis() - internal) / 60000 else Long.MAX_VALUE
            if (ageMin <= 10) return result
            if (fallback == null) fallback = result
        }
        return fallback ?: error("パスコード（6桁）をメール本文から見つけられませんでした")
    }

    private fun extractCode(text: String): String? {
        val t = text.replace('\u00a0', ' ')
        val patterns = listOf(
            Regex("(?:パスコード|パスワード|認証コード|確認コード|ワンタイム|verification code|passcode|code)[^0-9]{0,24}(\\d{6})", RegexOption.IGNORE_CASE),
            Regex("(\\d{6})[^0-9]{0,12}(?:が|は)?(?:パスコード|認証コード|確認コード)"),
            Regex("\\b(\\d{6})\\b")
        )
        for (p in patterns) {
            val m = p.find(t) ?: continue
            val code = m.groupValues[1]
            if (code == "000000") continue
            return code
        }
        return null
    }

    // ---- HTTP utils ------------------------------------------------------

    private fun postForm(url: String, body: String): JSONObject? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 8000
            conn.readTimeout = 12000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.setRequestProperty("User-Agent", "RiekiApp/2.1 (Android)")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: return null
            JSONObject(text)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun getJson(url: String, token: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 8000
            conn.readTimeout = 15000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("User-Agent", "RiekiApp/2.1 (Android)")
            if (conn.responseCode !in 200..299) null else conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun error(message: String): JSONObject = JSONObject().apply {
        put("ok", false)
        put("error", message)
    }

    private fun maskClientId(id: String): String =
        if (id.length <= 14) id else id.take(8) + "…" + id.takeLast(6)

    private fun sha256(value: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.US_ASCII))

    private fun randomUrlSafe(bytes: Int): String {
        val buf = ByteArray(bytes)
        SecureRandom().nextBytes(buf)
        return base64Url(buf)
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    companion object {
        private const val SCOPE =
            "https://www.googleapis.com/auth/gmail.readonly https://www.googleapis.com/auth/userinfo.email"

        private const val KEY_CLIENT_ID = "gmail_client_id"
        private const val KEY_CLIENT_SECRET = "gmail_client_secret"
        private const val KEY_ACCESS = "gmail_access"
        private const val KEY_REFRESH = "gmail_refresh"
        private const val KEY_EXPIRES = "gmail_expires"
        private const val KEY_EMAIL = "gmail_email"
    }
}

/** URLデコードの小さなヘルパー（+ をスペースとして扱う）。 */
private object UrlCodec {
    fun decode(s: String): String = java.net.URLDecoder.decode(s, "UTF-8")
}
