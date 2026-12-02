package com.vagi7.rieki.data

data class ProfitItem(
    val id: String,
    val model: String,
    val spec: String,
    val bestBuyback: Int?,
    val bestBuybackShop: String?,
    val cheapestRetail: Int?,
    val cheapestRetailShop: String?,
    val profit: Int?,
    val rate: Double?,
    val buyback: Map<String, Int?>,
    val retail: Map<String, Int?>
)

data class ProfitSnapshot(
    val date: String,
    val capturedAt: String,
    val shopsRetail: List<String>,
    val shopsBuyback: List<String>,
    val items: List<ProfitItem>
)

data class Account(
    val id: String,
    val label: String,
    val login: String,
    val memo: String
)

data class Campaign(
    val id: String,
    val title: String,
    val store: String,
    val type: String,
    val url: String,
    val note: String
)

fun appliedKey(campaignId: String, accountId: String): String = "$campaignId::$accountId"
