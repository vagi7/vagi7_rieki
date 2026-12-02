package com.vagi7.rieki.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * On-device storage. Accounts, the GitHub token,応募済み state, and user-added campaigns live
 * only in this app's private SharedPreferences. Nothing here is written back to GitHub.
 *
 * Remote data (the JSON files under data/ in the repository) and local data are kept apart, so a data
 * update can never erase the user's checkmarks or their own campaigns.
 */
class AppStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var accounts by mutableStateOf(readAccounts())
        private set

    var localCampaigns by mutableStateOf(readLocalCampaigns())
        private set

    var remoteCampaigns by mutableStateOf(readRemoteCampaigns())
        private set

    var hiddenRemoteIds by mutableStateOf(
        prefs.getStringSet(KEY_HIDDEN_CAMPAIGNS, emptySet())?.toSet() ?: emptySet()
    )
        private set

    /** What the UI shows: repository campaigns (minus ones the user hid) plus local ones. */
    val campaigns: List<Campaign>
        get() = remoteCampaigns.filterNot { hiddenRemoteIds.contains(it.id) } + localCampaigns

    var applied by mutableStateOf(
        prefs.getStringSet(KEY_APPLIED, emptySet())?.toSet() ?: emptySet()
    )
        private set

    var profitJson by mutableStateOf(prefs.getString(KEY_PROFIT_JSON, null))
        private set

    var profitFetchedAt by mutableStateOf(prefs.getLong(KEY_PROFIT_FETCHED_AT, 0L))
        private set

    var campaignsFetchedAt by mutableStateOf(prefs.getLong(KEY_CAMPAIGNS_FETCHED_AT, 0L))
        private set

    var githubToken by mutableStateOf(prefs.getString(KEY_GITHUB_TOKEN, "") ?: "")
        private set

    init {
        if (!prefs.contains(KEY_ACCOUNTS)) persistAccounts()
    }

    // ---- accounts -------------------------------------------------------

    fun addAccount(label: String, login: String, memo: String) {
        val account = Account(
            id = UUID.randomUUID().toString(),
            label = label.trim(),
            login = login.trim(),
            memo = memo.trim()
        )
        accounts = accounts + account
        persistAccounts()
    }

    fun updateAccount(updated: Account) {
        accounts = accounts.map { if (it.id == updated.id) updated else it }
        persistAccounts()
    }

    fun removeAccount(id: String) {
        accounts = accounts.filterNot { it.id == id }
        applied = applied.filterNot { it.endsWith("::$id") }.toSet()
        persistAccounts()
        persistApplied()
    }

    // ---- campaigns ------------------------------------------------------

    fun addCampaign(title: String, url: String, type: String, note: String) {
        val campaign = Campaign(
            id = UUID.randomUUID().toString(),
            title = title.trim(),
            store = detectStore(url),
            type = type,
            url = url.trim(),
            note = note.trim()
        )
        localCampaigns = localCampaigns + campaign
        persistLocalCampaigns()
    }

    fun removeCampaign(id: String) {
        if (localCampaigns.any { it.id == id }) {
            localCampaigns = localCampaigns.filterNot { it.id == id }
            persistLocalCampaigns()
        } else {
            hiddenRemoteIds = hiddenRemoteIds + id
            prefs.edit().putStringSet(KEY_HIDDEN_CAMPAIGNS, hiddenRemoteIds).apply()
        }
        applied = applied.filterNot { it.startsWith("$id::") }.toSet()
        persistApplied()
    }

    /**
     * Replaces the repository campaign list. Applied checkmarks (keyed by campaign id) and
     * user-added campaigns are intentionally left untouched.
     */
    fun applyRemoteCampaigns(raw: String): Boolean {
        val list = parseCampaignFile(raw) ?: return false
        if (list.isEmpty()) return false
        remoteCampaigns = list
        campaignsFetchedAt = System.currentTimeMillis()
        prefs.edit()
            .putString(KEY_REMOTE_CAMPAIGNS, raw)
            .putLong(KEY_CAMPAIGNS_FETCHED_AT, campaignsFetchedAt)
            .apply()
        return true
    }

    // ---- applied state --------------------------------------------------

    fun isApplied(campaignId: String, accountId: String): Boolean =
        applied.contains(appliedKey(campaignId, accountId))

    fun toggleApplied(campaignId: String, accountId: String) {
        val key = appliedKey(campaignId, accountId)
        applied = if (applied.contains(key)) applied - key else applied + key
        persistApplied()
    }

    // ---- profit data ----------------------------------------------------

    fun saveProfit(raw: String) {
        profitJson = raw
        profitFetchedAt = System.currentTimeMillis()
        prefs.edit()
            .putString(KEY_PROFIT_JSON, raw)
            .putLong(KEY_PROFIT_FETCHED_AT, profitFetchedAt)
            .apply()
    }

    // ---- settings -------------------------------------------------------

    fun updateGithubToken(token: String) {
        githubToken = token.trim()
        prefs.edit().putString(KEY_GITHUB_TOKEN, githubToken).apply()
    }

    // ---- persistence helpers -------------------------------------------

    private fun readAccounts(): List<Account> {
        if (!prefs.contains(KEY_ACCOUNTS)) {
            return listOf(
                Account(UUID.randomUUID().toString(), "本垢", "", ""),
                Account(UUID.randomUUID().toString(), "サブ1", "", ""),
                Account(UUID.randomUUID().toString(), "サブ2", "", "")
            )
        }
        return try {
            val array = JSONArray(prefs.getString(KEY_ACCOUNTS, "[]"))
            val list = ArrayList<Account>(array.length())
            for (index in 0 until array.length()) {
                val obj = array.optJSONObject(index) ?: continue
                list.add(
                    Account(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        label = obj.optString("label", ""),
                        login = obj.optString("login", ""),
                        memo = obj.optString("memo", "")
                    )
                )
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun readRemoteCampaigns(): List<Campaign> {
        val cached = prefs.getString(KEY_REMOTE_CAMPAIGNS, null)
        if (cached != null) {
            val parsed = parseCampaignFile(cached)
            if (!parsed.isNullOrEmpty()) return parsed
        }
        return try {
            val raw = appContext.assets.open("campaigns.json").bufferedReader().use { it.readText() }
            parseCampaignFile(raw) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun readLocalCampaigns(): List<Campaign> {
        val raw = prefs.getString(KEY_LOCAL_CAMPAIGNS, null) ?: return emptyList()
        return parseCampaignArrayRaw(raw) ?: emptyList()
    }

    private fun parseCampaignFile(raw: String): List<Campaign>? = try {
        val root = JSONObject(raw)
        parseCampaignArray(root.optJSONArray("campaigns"))
    } catch (e: Exception) {
        try {
            parseCampaignArray(JSONArray(raw))
        } catch (e2: Exception) {
            null
        }
    }

    private fun parseCampaignArrayRaw(raw: String): List<Campaign>? = try {
        parseCampaignArray(JSONArray(raw))
    } catch (e: Exception) {
        null
    }

    private fun parseCampaignArray(array: JSONArray?): List<Campaign>? {
        if (array == null) return emptyList()
        val list = ArrayList<Campaign>(array.length())
        for (index in 0 until array.length()) {
            val obj = array.optJSONObject(index) ?: continue
            val url = obj.optString("url", "")
            if (url.isBlank()) continue
            list.add(
                Campaign(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    title = obj.optString("title", "名称未設定"),
                    store = obj.optString("store", detectStore(url)),
                    type = obj.optString("type", "抽選"),
                    url = url,
                    note = obj.optString("note", "")
                )
            )
        }
        return list
    }

    private fun persistAccounts() {
        val array = JSONArray()
        accounts.forEach { account ->
            array.put(
                JSONObject().apply {
                    put("id", account.id)
                    put("label", account.label)
                    put("login", account.login)
                    put("memo", account.memo)
                }
            )
        }
        prefs.edit().putString(KEY_ACCOUNTS, array.toString()).apply()
    }

    private fun persistLocalCampaigns() {
        prefs.edit().putString(KEY_LOCAL_CAMPAIGNS, campaignsToJson(localCampaigns).toString()).apply()
    }

    private fun campaignsToJson(list: List<Campaign>): JSONArray {
        val array = JSONArray()
        list.forEach { campaign ->
            array.put(
                JSONObject().apply {
                    put("id", campaign.id)
                    put("title", campaign.title)
                    put("store", campaign.store)
                    put("type", campaign.type)
                    put("url", campaign.url)
                    put("note", campaign.note)
                }
            )
        }
        return array
    }

    private fun persistApplied() {
        prefs.edit().putStringSet(KEY_APPLIED, applied).apply()
    }

    private fun detectStore(url: String): String = when {
        url.contains("amazon.", ignoreCase = true) -> "Amazon"
        url.contains("pokemoncenter-online", ignoreCase = true) -> "ポケセン"
        url.contains("pokemon.co.jp", ignoreCase = true) -> "ポケセン"
        else -> "その他"
    }

    companion object {
        private const val PREFS_NAME = "rieki_local"
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_LOCAL_CAMPAIGNS = "local_campaigns"
        private const val KEY_REMOTE_CAMPAIGNS = "remote_campaigns"
        private const val KEY_HIDDEN_CAMPAIGNS = "hidden_remote_campaigns"
        private const val KEY_APPLIED = "applied"
        private const val KEY_PROFIT_JSON = "profit_json"
        private const val KEY_PROFIT_FETCHED_AT = "profit_fetched_at"
        private const val KEY_CAMPAIGNS_FETCHED_AT = "campaigns_fetched_at"
        private const val KEY_GITHUB_TOKEN = "github_token"
    }
}
