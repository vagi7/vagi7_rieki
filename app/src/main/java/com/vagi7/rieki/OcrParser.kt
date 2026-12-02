package com.vagi7.rieki

import org.json.JSONObject

/**
 * ML Kit（日本語・オフライン）が返した文字列から、アカウント登録に使う項目を推定する。
 * 100% 端末内で完結し、推定結果は Web UI のフォームに入るだけ（自動送信はしない）。
 */
object OcrParser {

    private val EMAIL = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}")
    private val POSTAL = Regex("〒?\\s*(\\d{3})\\s*[-ー−]?\\s*(\\d{4})")
    private val BIRTHDAY = Regex("(19|20)(\\d{2})\\s*[年/\\-.]\\s*(\\d{1,2})\\s*[月/\\-.]\\s*(\\d{1,2})")
    private val PHONE = Regex("0\\d{1,4}[-ー−\\s]?\\d{1,4}[-ー−\\s]?\\d{3,4}")
    private val PREF = "(東京都|北海道|(?:京都|大阪)府|[\\u4E00-\\u9FFF]{2,4}県)"
    private val ADDRESS = Regex(PREF + "[^\\n]{3,80}")
    private val NAME_LABEL = Regex("(?:氏名|お名前|名前|姓\\s*名)\\s*[:：]?\\s*([^\\n]{2,24})")
    private val JP_NAME = Regex("^[\\u4E00-\\u9FFF\\u3040-\\u309F\\u30A0-\\u30FF\\s　]{2,24}$")

    private val IGNORE_WORDS = listOf(
        "電話", "メール", "パスワード", "生年月日", "住所", "会員", "ログイン", "カード",
        "お届け", "配送", "注文", "確認", "番号", "住所録", "登録", "変更", "設定", "利用",
        "規約", "プライバシー", "会社", "情報", "画面", "入力", "認証", "コード", "受付"
    )

    fun parse(raw: String): JSONObject {
        val text = raw.replace('\u3000', ' ').replace("\r", "")
        val out = JSONObject()
        out.put("raw", text)

        EMAIL.find(text)?.let { out.put("email", it.value) }

        POSTAL.find(text)?.let { m ->
            out.put("postal", m.groupValues[1] + "-" + m.groupValues[2])
        }

        PHONE.findAll(text)
            .map { it.value }
            .firstOrNull { digits(it).length in 10..11 }
            ?.let { out.put("phone", formatPhone(it)) }

        BIRTHDAY.find(text)?.let { m ->
            val y = m.groupValues[1] + m.groupValues[2]
            val mo = m.groupValues[3].toIntOrNull() ?: 0
            val d = m.groupValues[4].toIntOrNull() ?: 0
            if (mo in 1..12 && d in 1..31) {
                out.put("birthday", "%s-%02d-%02d".format(y, mo, d))
            }
        }

        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }

        // 住所: 都道府県から始まる行。郵便番号の前置きは落とす。
        val addr = lines.firstOrNull { ADDRESS.containsMatchIn(it) }
        if (addr != null) {
            val cleaned = addr.replace(POSTAL, "").trim().trimStart('〒', ':', '：', ' ')
            if (cleaned.length >= 4) out.put("address", cleaned)
        }

        // 氏名: ラベル付き優先、なければ漢字・かなだけの行
        var name = NAME_LABEL.find(text)?.groupValues?.get(1)?.trim()
            ?.replace(Regex("\\s*(様|さん|殿)$"), "")
        if (name.isNullOrBlank()) {
            name = lines.firstOrNull { line ->
                JP_NAME.matches(line) &&
                    line.length in 2..20 &&
                    IGNORE_WORDS.none { line.contains(it) } &&
                    !line.contains("〒")
            }
        }
        if (!name.isNullOrBlank()) out.put("name", name.trim())

        return out
    }

    private fun digits(s: String): String = s.filter { it.isDigit() }

    private fun formatPhone(value: String): String {
        val d = digits(value)
        return when {
            d.length == 11 -> "${d.substring(0, 3)}-${d.substring(3, 7)}-${d.substring(7)}"
            d.length == 10 -> "${d.substring(0, 2)}-${d.substring(2, 6)}-${d.substring(6)}"
            else -> value.trim()
        }
    }
}
