package com.vagi7.rieki

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * 未登録JANの「その場検索」。
 *
 * ネイティブの HttpURLConnection はブラウザのCORS制限を受けないので、
 * 買取5店＋販売店を並列で叩き、商品名・画像・販売価格・買取価格を1つのJSONにまとめる。
 *
 * 設計方針:
 *  - 商品名と画像は「買取店が扱っていなくても」必ず出す（販売店・JANデータベースを最後の砦にする）
 *  - 買取価格は5店ぶんの枠を必ず返し、取れなかった店は null（UI側で「—」表示）
 *  - 1店が失敗・タイムアウトしても他の店の結果は返す
 */
class JanLookup {

    private data class Hit(
        val shop: String,
        val kind: String,          // "buyback" / "retail"
        val name: String,
        val price: Int?,
        val url: String,
        val image: String? = null
    )

    fun lookup(jan: String): JSONObject = runCatching { lookupInternal(jan) }.getOrElse { e ->
        JSONObject().apply {
            put("ok", false)
            put("jan", jan)
            put("title", "")
            put("buybacks", JSONArray())
            put("error", "検索に失敗しました: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun lookupInternal(jan: String): JSONObject {
        val pool = Executors.newFixedThreadPool(10)
        val errors = JSONArray()
        val hits = mutableListOf<Hit>()

        val tasks = linkedMapOf<String, Callable<Hit?>>(
            "森森買取" to Callable { morimori(jan) },
            "買取一丁目" to Callable { ichome(jan) },
            "買取商店" to Callable { kaitorishouten(jan) },
            "携帯空間" to Callable { keitaispace(jan) },
            "買取wiki" to Callable { kaitoriwiki(jan) },
            "価格.com" to Callable { kakaku(jan) },
            "楽天市場" to Callable { rakuten(jan) },
            "Amazon" to Callable { amazon(jan) },
            "Yahoo!ショッピング" to Callable { yahoo(jan) }
        )
        val futures = tasks.mapValues { (_, task) -> pool.submit(task) }
        tasks.keys.forEach { shop ->
            val future = futures.getValue(shop)
            val hit = try {
                future.get(9, TimeUnit.SECONDS)
            } catch (e: Exception) {
                future.cancel(true)
                errors.put(shop + ": " + shortError(e))
                null
            }
            if (hit != null && (hit.name.isNotBlank() || hit.price != null)) hits.add(hit)
        }

        // 商品名も画像も取れなかった時だけ、オープンなJANデータベースを最後に1回だけ叩く
        val needFallback = hits.none { it.name.isNotBlank() } || hits.none { !it.image.isNullOrBlank() }
        if (needFallback) {
            val upc = runCatching { pool.submit(Callable { upcitemdb(jan) }).get(7, TimeUnit.SECONDS) }.getOrNull()
            if (upc != null) hits.add(upc)
        }
        pool.shutdownNow()

        // ---- 商品名（買取店の正式名を優先。販売店名はノイズが多いので最後） ----
        val junk = listOf("中古", "訳あり", "送料無料", "ポイント", "ラッピング", "箱傷", "アウトレット", "【PR】", "[PR]")
        fun isClean(n: String) = n.isNotBlank() && junk.none { n.contains(it) } && !n.equals(jan)
        val cleanSources = listOf("森森買取", "買取一丁目", "買取商店", "携帯空間")
        val otherSources = listOf("楽天市場", "価格.com", "Amazon", "Yahoo!ショッピング", "UPCitemdb")
        val titleHit = cleanSources.mapNotNull { s -> hits.firstOrNull { it.shop == s && isClean(it.name) } }
            .maxByOrNull { it.name.length }
            ?: otherSources.mapNotNull { s -> hits.firstOrNull { it.shop == s && isClean(it.name) } }
                .maxByOrNull { it.name.length }

        // ---- 画像（高画質なものが多い順） ----
        val imageOrder = listOf("買取商店", "楽天市場", "買取一丁目", "携帯空間", "Amazon", "Yahoo!ショッピング", "UPCitemdb")
        val imageHit = imageOrder.mapNotNull { s -> hits.firstOrNull { it.shop == s && !it.image.isNullOrBlank() } }.firstOrNull()

        // ---- 販売価格（最安） ----
        val retailHits = hits.filter { it.kind == "retail" && it.price != null }
        val cheapestRetail = retailHits.minByOrNull { it.price!! }

        // ---- 買取価格（5店固定。取れない店は null） ----
        val buybackShops = listOf("森森買取", "買取一丁目", "買取商店", "携帯空間", "買取wiki")
        val buybacks = JSONArray()
        buybackShops.forEach { shop ->
            val h = hits.firstOrNull { it.kind == "buyback" && it.shop == shop && it.price != null }
            buybacks.put(JSONObject().apply {
                put("shop", shop)
                put("price", h?.price ?: JSONObject.NULL)
                put("url", h?.url ?: searchUrlFor(shop, jan))
                put("name", h?.name ?: "")
            })
        }
        val best = buybacks.let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it) }
                .filter { !it.isNull("price") }
                .maxByOrNull { it.getInt("price") }
        }

        val sources = JSONArray()
        hits.forEach { h ->
            sources.put(JSONObject().apply {
                put("shop", h.shop)
                put("kind", h.kind)
                put("name", h.name)
                if (h.price != null) put("price", h.price)
                put("url", h.url)
                if (!h.image.isNullOrBlank()) put("image", h.image)
            })
        }

        return JSONObject().apply {
            put("ok", titleHit != null || best != null || cheapestRetail != null)
            put("jan", jan)
            put("title", titleHit?.name ?: "")
            put("titleShop", titleHit?.shop ?: "")
            put("imageUrl", imageHit?.image ?: "")
            put("imageShop", imageHit?.shop ?: "")
            if (cheapestRetail != null) put("retail", JSONObject().apply {
                put("price", cheapestRetail.price)
                put("shop", cheapestRetail.shop)
                put("url", cheapestRetail.url)
            })
            put("retailPrices", JSONArray().also { arr ->
                retailHits.forEach { h ->
                    arr.put(JSONObject().apply {
                        put("shop", h.shop)
                        put("price", h.price)
                        put("url", h.url)
                    })
                }
            })
            put("buybacks", buybacks)
            if (best != null) put("bestBuyback", JSONObject().apply {
                put("shop", best.getString("shop"))
                put("price", best.getInt("price"))
            })
            if (best != null && cheapestRetail?.price != null) {
                put("diff", best.getInt("price") - cheapestRetail.price)
            }
            put("sources", sources)
            put("errors", errors)
            put("fetchedAt", System.currentTimeMillis())
        }
    }

    // ---- 買取店 ----------------------------------------------------------

    /** 森森買取: 商品検索API。jan_code が一致した商品だけ採用（誤爆を防ぐ）。 */
    private fun morimori(jan: String): Hit? {
        val text = httpGet("https://www.morimori-kaitori.jp/api/getProductsAjax?product_name=" + enc(jan)) ?: return null
        val arr = runCatching { JSONArray(text) }.getOrNull() ?: return null
        var o: JSONObject? = null
        for (i in 0 until arr.length()) {
            val it = arr.optJSONObject(i) ?: continue
            if (it.optString("jan_code").trim() == jan) { o = it; break }
        }
        val p = o ?: return null
        val name = clean(stripTags(p.optString("prodct_name").ifBlank { p.optString("product_name") }))
        val price = p.optInt("coporate_price", 0).takeIf { it > 0 }
        val id = p.optString("product_id")
        return Hit(
            shop = "森森買取",
            kind = "buyback",
            name = name,
            price = price,
            url = if (id.isNotBlank()) "https://www.morimori-kaitori.jp/product/$id" else "https://www.morimori-kaitori.jp/search?keyword=$jan"
        )
    }

    /** 買取一丁目: 公開の商品検索API。来店ボーナスを除いた本体価格を採用。 */
    private fun ichome(jan: String): Hit? {
        val url = "https://www.1-chome.com/api/index/findByKeyword?page=1&size=10&keyword=" + enc(jan)
        val text = httpGet(url, acceptJson = true) ?: return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val content = root.optJSONObject("data")?.optJSONArray("content") ?: return null
        for (i in 0 until content.length()) {
            val it = content.optJSONObject(i) ?: continue
            if (it.optString("jan").trim() != jan) continue
            val details = it.optJSONArray("goodsKbDetails")
            val prices = mutableListOf<Int>()
            if (details != null) {
                for (d in 0 until details.length()) {
                    val dd = details.optJSONObject(d) ?: continue
                    val label = dd.optString("kbDetailName")
                    if (label.contains("中古") || label.contains("来店")) continue
                    val v = dd.optInt("maxPrice", 0).takeIf { it > 0 } ?: dd.optInt("kbDetailPrice", 0)
                    if (v > 0) prices.add(v)
                }
            }
            if (prices.isEmpty()) {
                it.optInt("price", 0).takeIf { it > 0 }?.let { prices.add(it) }
            }
            val img = it.optString("listImageUrl").takeIf { s -> s.isNotBlank() }
                ?.let { s -> "https://www.1-chome.com/api/file/image/" + URLEncoder.encode(s, "UTF-8") }
            return Hit(
                shop = "買取一丁目",
                kind = "buyback",
                name = clean(it.optString("title")),
                price = prices.minOrNull(),
                url = "https://www.1-chome.com/search?keyword=$jan",
                image = img
            )
        }
        return null
    }

    /** 買取商店: 公開の商品API。price_new（新品・郵送）を採用。 */
    private fun kaitorishouten(jan: String): Hit? {
        val url = "https://www.kaitorishouten-co.jp/api/v1/products?q=" + enc(jan) + "&perPage=10"
        val text = httpGet(url, acceptJson = true) ?: return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val items = root.optJSONArray("items") ?: return null
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i) ?: continue
            if (it.optString("jan").trim() != jan) continue
            var price = it.optJSONObject("price_new")?.optInt("amount", 0)?.takeIf { v -> v > 0 }
            if (price == null) {
                val arr = it.optJSONArray("prices")
                val list = mutableListOf<Int>()
                if (arr != null) for (k in 0 until arr.length()) {
                    val o = arr.optJSONObject(k) ?: continue
                    val label = o.optString("label")
                    if (label.contains("中古")) continue
                    val v = o.optInt("amount", 0)
                    if (v > 0) list.add(v)
                }
                price = list.minOrNull()
            }
            val img = it.optString("image_url_large").ifBlank { it.optString("image_url") }.ifBlank { null }
            return Hit(
                shop = "買取商店",
                kind = "buyback",
                name = clean(it.optString("name")),
                price = price,
                url = "https://www.kaitorishouten-co.jp/products/detail/" + it.optString("id"),
                image = img
            )
        }
        return null
    }

    /** 携帯空間: 検索結果HTML（商品カード）を解析。 */
    private fun keitaispace(jan: String): Hit? {
        val html = httpGet("https://www.keitaispace.co.jp/product/?kw=" + enc(jan), acceptEncoding = true) ?: return null
        val card = Regex("class=\"product-card\">([\\s\\S]{0,4000}?)</div>\\s*</div>\\s*</div>")
            .findAll(html).map { it.groupValues[1] }.firstOrNull { it.contains("JAN:$jan") || it.contains("JAN: $jan") }
            ?: return null
        val name = Regex("class=\"product-name\">([\\s\\S]{0,300}?)</div>").find(card)
            ?.groupValues?.get(1)?.let { clean(stripTags(it)) }
            ?.replace(Regex("\\s*JAN:\\s*$jan\\s*$"), "")
        val price = Regex("([0-9,]{3,})\\s*円").find(card)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        val img = Regex("<img[^>]*src=\"(/upload/[^\"]+)\"").find(card)?.groupValues?.get(1)
            ?.let { "https://www.keitaispace.co.jp$it" }
        if (name.isNullOrBlank() && price == null) return null
        return Hit("携帯空間", "buyback", name ?: "", price, "https://www.keitaispace.co.jp/product/?kw=$jan", img)
    }

    /** 買取wiki: サイト側WAFで弾かれる環境があるため best-effort。 */
    private fun kaitoriwiki(jan: String): Hit? {
        val url = "https://kaitori.wiki/search?keyword=" + enc(jan)
        val html = httpGet(url, acceptEncoding = true) ?: return null
        if (!html.contains(jan)) return null
        val name = Regex("<h[23][^>]*>([\\s\\S]{0,200}?)</h[23]>").findAll(html)
            .map { clean(stripTags(it.groupValues[1])) }
            .firstOrNull { it.length >= 3 && !it.contains("検索") && !it.contains("買取wiki") }
        val price = Regex("(?:¥|￥|買取価格[^0-9]{0,6})([0-9,]{3,})").find(html)
            ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        if (name.isNullOrBlank() && price == null) return null
        return Hit("買取wiki", "buyback", name ?: "", price, url)
    }

    // ---- 販売店（商品名・画像・定価/販売価格） --------------------------

    /** 価格.com: 商品名と最安値（PC面とSP面でマークアップが違うので両対応）。 */
    private fun kakaku(jan: String): Hit? {
        val url = "https://search.kakaku.com/$jan/"
        val html = httpGet(url, acceptEncoding = true) ?: return null
        val name = Regex("<p class=\"p-item_name\">[\\s\\S]{0,800}?<a[^>]*>([\\s\\S]*?)</a>")
            .find(html)?.groupValues?.get(1)?.let { clean(stripTags(it)) }
            ?: Regex("<h2 class=\"p-itemBox_name\">([\\s\\S]{0,400}?)</h2>")
                .find(html)?.groupValues?.get(1)?.let { clean(stripTags(it)) }
        val prices = mutableListOf<Int>()
        Regex("<em class=\"p-item_priceNum\">([0-9,]+)</em>").findAll(html).forEach {
            it.groupValues[1].replace(",", "").toIntOrNull()?.let { v -> prices.add(v) }
        }
        if (prices.isEmpty()) {
            Regex("<span class=\"p-itemBox_priceNum\">([0-9,]+)").findAll(html).forEach {
                it.groupValues[1].replace(",", "").toIntOrNull()?.let { v -> prices.add(v) }
            }
        }
        // 検索結果はJANの完全一致以外も混ざるので、並び順先頭（一番それらしい商品）の価格を使う
        val firstPrice = Regex("<h2 class=\"p-itemBox_name\">[\\s\\S]{0,300}?</h2>[\\s\\S]{0,900}?p-itemBox_priceNum\">([0-9,]+)")
            .find(html)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            ?: Regex("<p class=\"p-item_name\">[\\s\\S]{0,1200}?<em class=\"p-item_priceNum\">([0-9,]+)</em>")
                .find(html)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        if (name.isNullOrBlank() && prices.isEmpty()) return null
        return Hit("価格.com", "retail", name ?: "", firstPrice ?: prices.minOrNull(), url)
    }

    /** 楽天市場: 検索結果の構造化データ(ItemList)から商品名・価格・画像。 */
    private fun rakuten(jan: String): Hit? {
        val url = "https://search.rakuten.co.jp/search/mall/$jan/"
        val html = httpGet(url, acceptEncoding = true) ?: return null
        val blocks = Regex("<script type=\"application/ld\\+json\">([\\s\\S]*?)</script>").findAll(html)
            .map { it.groupValues[1] }
            .filter { it.contains("itemListElement") }
            .toList()
        for (block in blocks) {
            val root = runCatching { JSONObject(block) }.getOrNull() ?: continue
            val items = root.optJSONArray("itemListElement") ?: continue
            data class Cand(val name: String, val price: Int, val used: Boolean, val image: String?)
            val cands = mutableListOf<Cand>()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i)?.optJSONObject("item") ?: continue
                val nm = item.optString("name")
                val price = item.optJSONObject("offers")?.optInt("price", 0) ?: 0
                if (nm.isBlank() || price <= 0) continue
                val image = item.optJSONArray("image")?.optString(0)
                cands.add(Cand(nm, price, nm.contains("中古"), image))
            }
            if (cands.isEmpty()) continue
            val pick = cands.filter { !it.used }.minByOrNull { it.price } ?: cands.minByOrNull { it.price }!!
            val img = pick.image ?: cands.firstOrNull { !it.image.isNullOrBlank() }?.image
            return Hit("楽天市場", "retail", clean(pick.name), pick.price, url, img)
        }
        return null
    }

    /** Amazon: 商品名・サムネイル（価格は取れないことが多い）。 */
    private fun amazon(jan: String): Hit? {
        val url = "https://www.amazon.co.jp/s?k=$jan"
        val html = httpGet(url, acceptEncoding = true) ?: return null
        var name: String? = null
        for (m in Regex("<h2[^>]*>([\\s\\S]{0,500}?)</h2>").findAll(html)) {
            val t = clean(stripTags(m.groupValues[1]))
            if (t.length < 4) continue
            if (t == "結果" || t.contains("その他の結果") || t.contains("検索結果") || t == jan) continue
            name = t
            break
        }
        val rawImg = Regex("<img[^>]*class=\"s-image\"[^>]*src=\"(https://m\\.media-amazon\\.com/images/I/[^\"]+)\"")
            .find(html)?.groupValues?.get(1)
            ?: Regex("<img[^>]*src=\"(https://m\\.media-amazon\\.com/images/I/[^\"]+)\"[^>]*class=\"s-image\"")
                .find(html)?.groupValues?.get(1)
        val img = rawImg
            ?.replace(Regex("_AC_[^.]*_QL\\d+_"), "_AC_SL500_")
            ?.replace(Regex("_AC_SX\\d+_SY\\d+_QL\\d+_"), "_AC_SL500_")
        val price = Regex("￥\\s?([0-9,]{2,})").find(html)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
            ?: Regex("([0-9,]{3,})\\s*円").find(html)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        if (name.isNullOrBlank() && price == null && img == null) return null
        return Hit("Amazon", "retail", name ?: "", price, url, img)
    }

    /** Yahoo!ショッピング: 商品名・価格・画像（アクセスできない環境では null）。 */
    private fun yahoo(jan: String): Hit? {
        val url = "https://shopping.yahoo.co.jp/search?p=$jan"
        val html = httpGet(url, acceptEncoding = true) ?: return null
        val name = Regex("<a[^>]*class=\"[^\"]*(?:Product__titleLink|Product__title)[^\"]*\"[^>]*>([\\s\\S]{0,400}?)</a>")
            .find(html)?.groupValues?.get(1)?.let { clean(stripTags(it)) }
            ?: Regex("<h2[^>]*class=\"[^\"]*Product__title[^\"]*\"[^>]*>([\\s\\S]{0,400}?)</h2>")
                .find(html)?.groupValues?.get(1)?.let { clean(stripTags(it)) }
        val price = Regex("<span[^>]*class=\"[^\"]*Product__priceValue[^\"]*\"[^>]*>([0-9,]+)")
            .find(html)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        val img = Regex("<img[^>]*class=\"[^\"]*Product__image[^\"]*\"[^>]*(?:src|data-src)=\"(https?://[^\"]+)\"")
            .find(html)?.groupValues?.get(1)
        if (name.isNullOrBlank() && price == null && img == null) return null
        return Hit("Yahoo!ショッピング", "retail", name ?: "", price, url, img)
    }

    /** UPCitemdb（無料トライアル）: 日本のJANは収録が少ないが、最後の砦として使う。 */
    private fun upcitemdb(jan: String): Hit? {
        val text = httpGet("https://api.upcitemdb.com/prod/trial/lookup?upc=$jan", acceptJson = true) ?: return null
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val item = root.optJSONArray("items")?.optJSONObject(0) ?: return null
        val name = clean(item.optString("title"))
        val img = item.optJSONArray("images")?.optString(0)?.ifBlank { null }
        if (name.isBlank() && img == null) return null
        return Hit("UPCitemdb", "retail", name, null, "https://www.upcitemdb.com/upc/$jan", img)
    }

    // ---- HTTP ------------------------------------------------------------

    private fun httpGet(url: String, acceptEncoding: Boolean = false, acceptJson: Boolean = false): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 5500
            conn.readTimeout = 6500
            conn.instanceFollowRedirects = true
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept-Language", "ja,en;q=0.8")
            conn.setRequestProperty(
                "Accept",
                if (acceptJson) "application/json,text/html;q=0.8,*/*;q=0.6"
                else "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8"
            )
            conn.setRequestProperty("Cache-Control", "no-cache")
            if (acceptEncoding) conn.setRequestProperty("Accept-Encoding", "gzip")
            if (conn.responseCode !in 200..299) return null
            val raw = conn.inputStream.use { input ->
                val stream = if (acceptEncoding && conn.contentEncoding?.contains("gzip", true) == true) GZIPInputStream(input) else input
                stream.readBytes()
            }
            decode(raw, conn.contentType)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun decode(bytes: ByteArray, contentType: String?): String {
        val ct = (contentType ?: "").lowercase()
        val declared = when {
            ct.contains("shift_jis") || ct.contains("sjis") || ct.contains("cp932") -> "Shift_JIS"
            ct.contains("euc-jp") -> "EUC-JP"
            else -> null
        }
        if (declared != null) return String(bytes, charset(declared))
        val utf8 = String(bytes, Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8
        return runCatching { String(bytes, charset("Shift_JIS")) }.getOrDefault(utf8)
    }

    private fun charset(name: String) =
        runCatching { java.nio.charset.Charset.forName(name) }.getOrDefault(Charsets.UTF_8)

    // ---- text utils ------------------------------------------------------

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun stripTags(s: String): String =
        s.replace(Regex("<script[\\s\\S]*?</script>"), " ").replace(Regex("<[^>]+>"), " ")

    private fun clean(s: String): String =
        unescape(s).replace('\u00a0', ' ').replace(Regex("[ \\t\\r\\n]+"), " ").trim()

    private fun unescape(s: String): String {
        var out = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&nbsp;", " ")
            .replace("&#165;", "¥").replace("&yen;", "¥")
        out = Regex("&#(\\d{2,6});").replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.let { cp -> runCatching { String(Character.toChars(cp)) }.getOrDefault(m.value) } ?: m.value
        }
        out = Regex("&#x([0-9a-fA-F]{2,6});").replace(out) { m ->
            m.groupValues[1].toIntOrNull(16)?.let { cp -> runCatching { String(Character.toChars(cp)) }.getOrDefault(m.value) } ?: m.value
        }
        return out
    }

    private fun searchUrlFor(shop: String, jan: String): String = when (shop) {
        "森森買取" -> "https://www.morimori-kaitori.jp/search?keyword=$jan"
        "買取一丁目" -> "https://www.1-chome.com/search?keyword=$jan"
        "買取商店" -> "https://www.kaitorishouten-co.jp/products/list?name=$jan"
        "携帯空間" -> "https://www.keitaispace.co.jp/product/?kw=$jan"
        "買取wiki" -> "https://kaitori.wiki/search?keyword=$jan"
        else -> "https://www.google.com/search?q=$jan"
    }

    private fun shortError(e: Exception): String = when (e) {
        is java.util.concurrent.TimeoutException -> "タイムアウト"
        else -> e.message?.take(60) ?: e.javaClass.simpleName
    }

    companion object {
        private const val UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
