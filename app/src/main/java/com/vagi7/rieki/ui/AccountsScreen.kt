package com.vagi7.rieki.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.vagi7.rieki.data.Account

@Composable
fun AccountsScreen(
    accounts: List<Account>,
    githubToken: String,
    lastSyncAt: Long,
    syncing: Boolean,
    onSaveToken: (String) -> Unit,
    onClearToken: () -> Unit,
    onSyncNow: () -> Unit,
    onEditRequest: (Account) -> Unit,
    onDeleteRequest: (Account) -> Unit,
    onAddRequest: () -> Unit,
    onOpenLogin: () -> Unit
) {
    val context = LocalContext.current

    fun copyToClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("login", text))
        Toast.makeText(context, "ログインIDをコピーしました", Toast.LENGTH_SHORT).show()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { PrivacyCard() }

        item {
            GitHubCard(
                token = githubToken,
                lastSyncAt = lastSyncAt,
                syncing = syncing,
                onSaveToken = onSaveToken,
                onClearToken = onClearToken,
                onSyncNow = onSyncNow
            )
        }

        if (accounts.isEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "アカウントがまだありません。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(onClick = onAddRequest) { Text("アカウントを追加") }
                }
            }
        }

        items(accounts, key = { it.id }) { account ->
            AccountCard(
                account = account,
                onCopy = { copyToClipboard(account.login) },
                onEdit = { onEditRequest(account) },
                onDelete = { onDeleteRequest(account) },
                onOpenLogin = onOpenLogin
            )
        }

        item {
            Text(
                "アカウント情報は端末内のアプリ専用領域にのみ保存され、" +
                    "GitHubなどの外部には送信されません。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun PrivacyCard() {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Spacer(Modifier.size(10.dp))
            Column {
                Text(
                    "この端末だけに保存",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "アカウント情報はアプリ内に保存され、GitHubや外部サーバーには送信されません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}

@Composable
private fun GitHubCard(
    token: String,
    lastSyncAt: Long,
    syncing: Boolean,
    onSaveToken: (String) -> Unit,
    onClearToken: () -> Unit,
    onSyncNow: () -> Unit
) {
    var draft by remember { mutableStateOf("") }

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
                "データ更新（GitHub）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "利益表と抽選リストは vagi7/vagi7_rieki の data/*.json から取得します。" +
                    "公開リポジトリなら設定は不要です。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (token.isBlank()) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("GitHubトークン（非公開リポジトリ用）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "読み取り専用トークンを推奨。端末内にのみ保存されます。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            if (draft.isNotBlank()) {
                                onSaveToken(draft)
                                draft = ""
                            }
                        },
                        enabled = draft.isNotBlank()
                    ) { Text("保存") }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "トークン設定済み（••••${token.takeLast(4)}）",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onClearToken) { Text("解除") }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (lastSyncAt > 0) {
                        "最終更新 ${updatedAtText(lastSyncAt)}"
                    } else {
                        "まだ更新していません（同梱データ）"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onSyncNow, enabled = !syncing) {
                    Text(if (syncing) "更新中…" else "今すぐ更新")
                }
            }
        }
    }
}

@Composable
private fun AccountCard(
    account: Account,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenLogin: () -> Unit
) {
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
                Text(
                    account.label.ifBlank { "名称未設定" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = "編集")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "削除")
                }
            }

            Spacer(Modifier.height(4.dp))

            if (account.login.isBlank()) {
                Text(
                    "ログインID未設定 — 編集から登録できます",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        account.login,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onCopy) { Text("コピー") }
                }
            }

            if (account.memo.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    account.memo,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(8.dp))

            OutlinedButton(onClick = onOpenLogin) {
                Text("ポケセン ログインを開く")
            }
        }
    }
}
