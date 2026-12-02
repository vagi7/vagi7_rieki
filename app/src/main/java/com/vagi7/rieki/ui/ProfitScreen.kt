package com.vagi7.rieki.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vagi7.rieki.data.ProfitItem
import com.vagi7.rieki.data.ProfitSnapshot

@Composable
fun ProfitScreen(
    snapshot: ProfitSnapshot?,
    lastUpdatedAt: Long
) {
    if (snapshot == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "利益表を読み込めませんでした",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    var sortByRate by rememberSaveable { mutableStateOf(true) }
    val sorted = remember(snapshot, sortByRate) {
        if (sortByRate) {
            snapshot.items.sortedByDescending { it.rate ?: Double.NEGATIVE_INFINITY }
        } else {
            snapshot.items.sortedByDescending { it.profit ?: Int.MIN_VALUE }
        }
    }
    val positiveCount = snapshot.items.count { (it.profit ?: 0) > 0 }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SummaryCard(
                snapshot = snapshot,
                positiveCount = positiveCount,
                sortByRate = sortByRate,
                onSortChange = { sortByRate = it },
                lastUpdatedAt = lastUpdatedAt
            )
        }
        items(sorted, key = { it.id }) { item ->
            ProfitCard(
                item = item,
                buybackShops = snapshot.shopsBuyback,
                retailShops = snapshot.shopsRetail
            )
        }
    }
}

@Composable
private fun SummaryCard(
    snapshot: ProfitSnapshot,
    positiveCount: Int,
    sortByRate: Boolean,
    onSortChange: (Boolean) -> Unit,
    lastUpdatedAt: Long
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${japaneseDate(snapshot.date)}の利益表",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    val captured = clockTime(snapshot.capturedAt)
                    val base = "仕入${snapshot.shopsRetail.size}店 / 買取${snapshot.shopsBuyback.size}店"
                    Text(
                        if (captured.isNotBlank()) "取得 $captured ・ $base" else base,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (positiveCount > 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        "プラス ${positiveCount}件",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (positiveCount > 0) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = sortByRate,
                    onClick = { onSortChange(true) },
                    label = { Text("利益率順") }
                )
                FilterChip(
                    selected = !sortByRate,
                    onClick = { onSortChange(false) },
                    label = { Text("利益額順") }
                )
            }

            val updated = if (lastUpdatedAt > 0) {
                "最終更新 ${updatedAtText(lastUpdatedAt)}"
            } else {
                "同梱データ（未更新）"
            }
            Text(
                "$updated ・ 起動時と更新ボタンで自動取得",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ProfitCard(
    item: ProfitItem,
    buybackShops: List<String>,
    retailShops: List<String>
) {
    var expanded by rememberSaveable(item.id) { mutableStateOf(false) }
    val positive = (item.profit ?: 0) >= 0
    val profitColor = if (positive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        item.model,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (item.spec.isNotBlank() && item.spec != "—") {
                        Text(
                            item.spec,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                RateBadge(item.rate)
            }

            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PriceBox(
                    label = "最安仕入",
                    value = item.cheapestRetail,
                    shop = item.cheapestRetailShop,
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.weight(1f)
                )
                PriceBox(
                    label = "最高買取",
                    value = item.bestBuyback,
                    shop = item.bestBuybackShop,
                    container = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "利益",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    signedYen(item.profit),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = profitColor
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    "利益率 ${percent(item.rate)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = profitColor
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text(if (expanded) "閉じる" else "店舗別")
                }
            }

            if (expanded) {
                HorizontalDivider(
                    Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                ShopTable(
                    title = "買取店別",
                    shops = buybackShops,
                    values = item.buyback,
                    bestShop = item.bestBuybackShop,
                    bestColor = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(10.dp))
                ShopTable(
                    title = "量販店別",
                    shops = retailShops,
                    values = item.retail,
                    bestShop = item.cheapestRetailShop,
                    bestColor = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
}

@Composable
private fun RateBadge(rate: Double?) {
    val positive = rate != null && rate >= 0
    val container = when {
        rate == null -> MaterialTheme.colorScheme.surfaceVariant
        positive -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.errorContainer
    }
    val content = when {
        rate == null -> MaterialTheme.colorScheme.onSurfaceVariant
        positive -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(50)) {
        Text(
            percent(rate),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun PriceBox(
    label: String,
    value: Int?,
    shop: String?,
    container: Color,
    modifier: Modifier = Modifier
) {
    val content = contentColorFor(container)
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = content.copy(alpha = 0.75f)
        )
        Text(
            yen(value),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = content
        )
        Text(
            shop ?: "—",
            style = MaterialTheme.typography.labelSmall,
            color = content.copy(alpha = 0.75f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ShopTable(
    title: String,
    shops: List<String>,
    values: Map<String, Int?>,
    bestShop: String?,
    bestColor: Color
) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        shops.forEach { shop ->
            val value = values[shop]
            val isBest = shop == bestShop && value != null
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    shop,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isBest) bestColor else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    yen(value),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isBest) FontWeight.Bold else FontWeight.Normal,
                    color = if (isBest) bestColor else MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
