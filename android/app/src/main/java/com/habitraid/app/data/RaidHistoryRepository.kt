package com.habitraid.app.data

import org.json.JSONObject

data class RaidHistoryEntry(val raidRunId: String, val squadId: String, val squadName: String,
    val endedAtUtc: String, val outcome: String, val phase: String)
data class RaidHistoryPage(val items: List<RaidHistoryEntry>, val nextCursor: String?)
interface RaidHistoryRepository {
    suspend fun raidHistory(token: String, cursor: String?, pageSize: Int = 20): RaidHistoryPage
}
internal fun parseRaidHistory(raw: String): RaidHistoryPage {
    val json = JSONObject(raw)
    val entries = json.getJSONArray("items")
    val cursor = if (json.isNull("nextCursor")) null else json.getString("nextCursor")
    require(cursor == null || cursor.isNotBlank())
    return RaidHistoryPage(List(entries.length()) { index ->
        entries.getJSONObject(index).let {
            RaidHistoryEntry(it.getString("raidRunId"), it.getString("squadId"), it.getString("squadName"),
                it.getString("endedAtUtc"), it.getString("outcome"), it.getString("phase"))
        }.also { require(it.raidRunId.isNotBlank() && it.squadId.isNotBlank()) }
    }, cursor)
}
