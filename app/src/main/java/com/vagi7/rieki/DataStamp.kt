package com.vagi7.rieki

import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * data 配下の JSON の更新日時（updated_at / captured_at / date）を epoch millis で返す。
 *
 * GitHub の内容と同梱／キャッシュの内容のどちらが新しいかを比べるために使う。
 * v2.5.1: push が遅れて GitHub が古いとき、新しい同梱データを古い内容で上書きしないため。
 */
object DataStamp {

    val KEYS = listOf("updated_at", "captured_at", "date")

    /** 同期の新旧判定に使うファイル（更新日時を持つ JSON）。 */
    val FILES = listOf("data/campaigns.json", "data/profit-latest.json")

    fun stampOf(bytes: ByteArray?): Long? {
        if (bytes == null || bytes.isEmpty()) return null
        val json = runCatching { JSONObject(String(bytes, StandardCharsets.UTF_8)) }.getOrNull() ?: return null
        var best: Long? = null
        for (key in KEYS) {
            val raw = json.optString(key, "")
            if (raw.isBlank()) continue
            val t = parse(raw) ?: continue
            best = if (best == null) t else maxOf(best!!, t)
        }
        return best
    }

    /** 複数ファイルの最新日時。 */
    fun latestOf(stamps: List<Long?>): Long? = stamps.filterNotNull().maxOrNull()

    fun parse(raw: String): Long? = runCatching {
        val v = raw.trim()
        if (v.length <= 10) {
            LocalDate.parse(v).atStartOfDay(ZoneId.of("Asia/Tokyo")).toInstant().toEpochMilli()
        } else {
            OffsetDateTime.parse(v).toInstant().toEpochMilli()
        }
    }.getOrNull()
}
