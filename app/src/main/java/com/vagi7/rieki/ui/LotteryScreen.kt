package com.vagi7.rieki.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vagi7.rieki.data.Account
import com.vagi7.rieki.data.Campaign
import com.vagi7.rieki.data.appliedKey

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LotteryScreen(
    campaigns: List<Campaign>,
    accounts: List<Account>,
    appliedKeys: Set<String>,
    lastUpdatedAt: Long,
    onToggleApplied: (campaignId: String, accountId: String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDeleteRequest: (Campaign) -> Unit,
    onAddAccount: () -> Unit
) {
    val total = campaigns.size * accounts.size
    val done = campaigns.sumOf { campaign ->
        accounts.count { account -> appliedKeys.contains(appliedKey(campaign.id, account.id)) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            StatusCard(
                done = done,
                total = total,
                campaignCount = campaigns.size,
                accountCount = accounts.size,
                lastUpdatedAt = lastUpdatedAt
            )
        }

        if (accounts.isEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "アカウントを追加しましょう",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "登録したアカウントごとに「応募済み」を記録できます。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Button(onClick = onAddAccount) { Text("アカウントを追加") }
                    }
                }
            }
        }

        if (campaigns.isEmpty()) {
            item {
                Text(
                    "抽選・招待がありません。右上の＋から追加できます。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(campaigns, key = { it.id }) { campaign ->
            CampaignCard(
                campaign = campaign,
                accounts = accounts,
                appliedKeys = appliedKeys,
                onToggleApplied = onToggleApplied,
                onOpenUrl = onOpenUrl,
                onDeleteRequest = onDeleteRequest
            )
        }

        item {
            Text(
                "応募状況はこの端末にのみ保存されます。データ更新で応募済みが消えることはありません。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatusCard(
    done: Int,
    total: Int,
    campaignCount: Int,
    accountCount: Int,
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "応募状況",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "$done",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    " / $total 件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else done.toFloat() / total.toFloat() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
            Text(
                "${campaignCount}件の抽選・招待 × ${accountCount}アカウント",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val updated = if (lastUpdatedAt > 0) {
                "最終更新 ${updatedAtText(lastUpdatedAt)}"
            } else {
                "同梱データ（未更新）"
            }
            Text(
                "$updated ・ 起動時と更新ボタンで最新データを取得",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CampaignCard(
    campaign: Campaign,
    accounts: List<Account>,
    appliedKeys: Set<String>,
    onToggleApplied: (String, String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDeleteRequest: (Campaign) -> Unit
) {
    val appliedCount = accounts.count {
        appliedKeys.contains(appliedKey(campaign.id, it.id))
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StoreBadge(campaign.store)
                Spacer(Modifier.size(6.dp))
                TypeBadge(campaign.type)
                Spacer(Modifier.weight(1f))
                if (accounts.isNotEmpty()) {
                    Text(
                        "$appliedCount / ${accounts.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            Text(
                campaign.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (campaign.note.isNotBlank()) {
                Text(
                    campaign.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(10.dp))

            if (accounts.isEmpty()) {
                Text(
                    "アカウントを追加すると「応募済み」を記録できます。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    accounts.forEach { account ->
                        val applied = appliedKeys.contains(appliedKey(campaign.id, account.id))
                        FilterChip(
                            selected = applied,
                            onClick = { onToggleApplied(campaign.id, account.id) },
                            label = { Text(account.label.ifBlank { "名称未設定" }) },
                            leadingIcon = {
                                if (applied) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onOpenUrl(campaign.url) }) {
                    Text("ページを開く")
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onDeleteRequest(campaign) }) {
                    Text("削除")
                }
            }
        }
    }
}

@Composable
private fun StoreBadge(store: String) {
    val color = when (store) {
        "Amazon" -> Color(0xFFFF9900)
        "ポケセン" -> Color(0xFFE4002B)
        else -> MaterialTheme.colorScheme.outline
    }
    Surface(color = color.copy(alpha = 0.12f), contentColor = color, shape = RoundedCornerShape(6.dp)) {
        Text(
            store,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun TypeBadge(type: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            type,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall
        )
    }
}
