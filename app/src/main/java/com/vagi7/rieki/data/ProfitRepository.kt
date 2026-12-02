package com.vagi7.rieki.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

const val REPO_OWNER = "vagi7"
const val REPO_NAME = "vagi7_rieki"
const val REPO_BRANCH = "main"

fun loadBundledProfit(context: Context): ProfitSnapshot? = try {
    context.assets.open("profit-latest.json").bufferedReader().use { reader ->
        parseProfit(reader.readText())
    }
} catch (e: Exception) {
    null
}

fun parseProfit(raw: String): ProfitSnapshot? = try {
    val root = JSONObject(raw)
    val itemsArray = root.optJSONArray("items") ?: JSONArray()
    val items = ArrayList<ProfitItem>(itemsArray.length())
    for (index in 0 until itemsArray.length()) {
        val obj = itemsArray.optJSONObject(index) ?: continue
        items.add(
            ProfitItem(
                id = obj.optString("id", "item-$index"),
                model = obj.optString("model", "名称未設定"),
                spec = obj.optString("spec", ""),
                bestBuyback = optInt(obj, "best_buyback"),
                bestBuybackShop = optString(obj, "best_buyback_shop"),
                cheapestRetail = optInt(obj, "cheapest_retail"),
                cheapestRetailShop = optString(obj, "cheapest_retail_shop"),
                profit = optInt(obj, "profit"),
                rate = optDouble(obj, "rate"),
                buyback = parseShopMap(obj.optJSONObject("buyback")),
                retail = parseShopMap(obj.optJSONObject("retail"))
            )
        )
    }
    ProfitSnapshot(
        date = root.optString("date", ""),
        capturedAt = root.optString("captured_at", ""),
        shopsRetail = parseStringList(root.optJSONArray("shops_retail")),
        shopsBuyback = parseStringList(root.optJSONArray("shops_buyback")),
        items = items
    )
} catch (e: Exception) {
    null
}

private fun optInt(obj: JSONObject, key: String): Int? =
    if (!obj.has(key) || obj.isNull(key)) null else obj.optInt(key)

private fun optDouble(obj: JSONObject, key: String): Double? =
    if (!obj.has(key) || obj.isNull(key)) null else obj.optDouble(key)

private fun optString(obj: JSONObject, key: String): String? =
    if (!obj.has(key) || obj.isNull(key)) null else obj.optString(key).ifBlank { null }

private fun parseStringList(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    val list = ArrayList<String>(array.length())
    for (index in 0 until array.length()) {
        list.add(array.optString(index))
    }
    return list
}

private fun parseShopMap(obj: JSONObject?): Map<String, Int?> {
    if (obj == null) return emptyMap()
    val map = LinkedHashMap<String, Int?>()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        map[key] = if (obj.isNull(key)) null else obj.optInt(key)
    }
    return map
}

/**
 * Fetches a file from the data repository.
 * - Without a token: raw.githubusercontent.com (works while the repo is public).
 * - With a token: the GitHub contents API with `Accept: application/vnd.github.raw`, which also
 *   works after the repository is switched to private. The token never leaves the device except
 *   as this Authorization header.
 */
suspend fun fetchRepoFile(path: String, token: String?): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        val hasToken = !token.isNullOrBlank()
        val url = if (hasToken) {
            "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/contents/$path?ref=$REPO_BRANCH"
        } else {
            "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/$REPO_BRANCH/$path"
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            requestMethod = "GET"
            setRequestProperty(
                "Accept",
                if (hasToken) "application/vnd.github.raw" else "application/json"
            )
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (hasToken) setRequestProperty("Authorization", "Bearer $token")
            instanceFollowRedirects = true
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP $code")
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
