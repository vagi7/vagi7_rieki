package com.vagi7.rieki.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vagi7.rieki.data.Account
import com.vagi7.rieki.data.AppStore
import com.vagi7.rieki.data.Campaign
import com.vagi7.rieki.data.fetchRepoFile
import com.vagi7.rieki.data.loadBundledProfit
import com.vagi7.rieki.data.parseProfit
import kotlinx.coroutines.launch

private val TABS: List<Pair<String, ImageVector>> = listOf(
    "利益表" to Icons.Filled.ShoppingCart,
    "抽選・招待" to Icons.Filled.Star,
    "アカウント" to Icons.Filled.Person
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RiekiApp() {
    val context = LocalContext.current
    val store = remember { AppStore(context) }
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var syncing by remember { mutableStateOf(false) }

    val bundledProfit = remember { loadBundledProfit(context) }
    val snapshot = remember(store.profitJson) {
        store.profitJson?.let { parseProfit(it) } ?: bundledProfit
    }

    var showCampaignDialog by remember { mutableStateOf(false) }
    var showAccountDialog by remember { mutableStateOf(false) }
    var accountDialogTarget by remember { mutableStateOf<Account?>(null) }
    var accountToDelete by remember { mutableStateOf<Account?>(null) }
    var campaignToDelete by remember { mutableStateOf<Campaign?>(null) }

    val runSync: (Boolean) -> Unit = { manual ->
        if (!syncing) {
            syncing = true
            scope.launch {
                var updated = 0
                fetchRepoFile("data/profit-latest.json", store.githubToken).onSuccess { raw ->
                    if (parseProfit(raw) != null) {
                        store.saveProfit(raw)
                        updated++
                    }
                }
                fetchRepoFile("data/campaigns.json", store.githubToken).onSuccess { raw ->
                    if (store.applyRemoteCampaigns(raw)) updated++
                }
                syncing = false
                if (manual) {
                    val message = when (updated) {
                        2 -> "最新データに更新しました"
                        1 -> "一部のデータを更新しました"
                        else -> "更新できませんでした。保存済みのデータを表示しています"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(Unit) { runSync(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(TABS[tab].first, style = MaterialTheme.typography.titleLarge)
                        val subtitle = when (tab) {
                            0 -> snapshot?.let { "${japaneseDate(it.date)} ・ ${it.items.size}銘柄" }
                            1 -> "応募状況をアカウントごとに管理"
                            else -> "アカウントとデータ更新"
                        }
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                actions = {
                    when (tab) {
                        0 -> RefreshAction(syncing) { runSync(true) }
                        1 -> {
                            IconButton(onClick = { showCampaignDialog = true }) {
                                Icon(Icons.Filled.Add, contentDescription = "抽選・招待を追加")
                            }
                            RefreshAction(syncing) { runSync(true) }
                        }
                        else -> IconButton(onClick = {
                            accountDialogTarget = null
                            showAccountDialog = true
                        }) {
                            Icon(Icons.Filled.Add, contentDescription = "アカウントを追加")
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                TABS.forEachIndexed { index, entry ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Icon(entry.second, contentDescription = entry.first) },
                        label = { Text(entry.first) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(Modifier.padding(innerPadding)) {
            when (tab) {
                0 -> ProfitScreen(
                    snapshot = snapshot,
                    lastUpdatedAt = store.profitFetchedAt
                )

                1 -> LotteryScreen(
                    campaigns = store.campaigns,
                    accounts = store.accounts,
                    appliedKeys = store.applied,
                    lastUpdatedAt = store.campaignsFetchedAt,
                    onToggleApplied = { campaignId, accountId ->
                        store.toggleApplied(campaignId, accountId)
                    },
                    onOpenUrl = { openUrl(context, it) },
                    onDeleteRequest = { campaignToDelete = it },
                    onAddAccount = {
                        tab = 2
                        accountDialogTarget = null
                        showAccountDialog = true
                    }
                )

                else -> AccountsScreen(
                    accounts = store.accounts,
                    githubToken = store.githubToken,
                    lastSyncAt = maxOf(store.profitFetchedAt, store.campaignsFetchedAt),
                    syncing = syncing,
                    onSaveToken = { store.updateGithubToken(it) },
                    onClearToken = { store.updateGithubToken("") },
                    onSyncNow = { runSync(true) },
                    onEditRequest = {
                        accountDialogTarget = it
                        showAccountDialog = true
                    },
                    onDeleteRequest = { accountToDelete = it },
                    onAddRequest = {
                        accountDialogTarget = null
                        showAccountDialog = true
                    },
                    onOpenLogin = { openUrl(context, POKECEN_LOGIN_URL) }
                )
            }
        }
    }

    if (showCampaignDialog) {
        CampaignDialog(
            onDismiss = { showCampaignDialog = false },
            onSave = { title, url, type, note ->
                store.addCampaign(title, url, type, note)
                showCampaignDialog = false
            }
        )
    }

    if (showAccountDialog) {
        AccountDialog(
            initial = accountDialogTarget,
            onDismiss = { showAccountDialog = false },
            onSave = { label, login, memo ->
                val target = accountDialogTarget
                if (target == null) {
                    store.addAccount(label, login, memo)
                } else {
                    store.updateAccount(target.copy(label = label, login = login, memo = memo))
                }
                showAccountDialog = false
            }
        )
    }

    campaignToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { campaignToDelete = null },
            title = { Text("抽選・招待を削除") },
            text = { Text("「${target.title}」を一覧から削除します。応募済みの記録も消えます。") },
            confirmButton = {
                TextButton(onClick = {
                    store.removeCampaign(target.id)
                    campaignToDelete = null
                }) { Text("削除") }
            },
            dismissButton = {
                TextButton(onClick = { campaignToDelete = null }) { Text("キャンセル") }
            }
        )
    }

    accountToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { accountToDelete = null },
            title = { Text("アカウントを削除") },
            text = {
                Text(
                    "「${target.label.ifBlank { "名称未設定" }}」をこの端末から削除します。" +
                        "応募済みの記録も消えます。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.removeAccount(target.id)
                    accountToDelete = null
                }) { Text("削除") }
            },
            dismissButton = {
                TextButton(onClick = { accountToDelete = null }) { Text("キャンセル") }
            }
        )
    }
}

@Composable
private fun RefreshAction(syncing: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = !syncing) {
        if (syncing) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Filled.Refresh, contentDescription = "データを更新")
        }
    }
}
