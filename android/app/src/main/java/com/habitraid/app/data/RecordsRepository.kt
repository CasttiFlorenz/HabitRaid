package com.habitraid.app.data

import org.json.JSONObject

enum class RecordCategory { CheckIns, Raids }

sealed interface AccountRecord {
    val id: String

    data class CheckIn(val habitName: String, val record: CheckInRecord) : AccountRecord {
        override val id get() = record.id
    }

    data class Raid(override val id: String, val runId: String, val squadName: String,
        val occurredAtUtc: String, val contribution: Int, val event: RaidEvent) : AccountRecord
}

sealed interface RaidEvent {
    data class Action(val kind: String, val cost: Int, val effect: Int) : RaidEvent
    data class Settlement(val outcome: String, val phase: String) : RaidEvent
}

data class RecordsPage(val items: List<AccountRecord>, val page: Int, val hasMore: Boolean)

interface RecordsRepository {
    suspend fun records(token: String, category: RecordCategory, page: Int): RecordsPage
}

internal fun parseRecords(raw: String, category: RecordCategory): RecordsPage {
    val result = JSONObject(raw)
    val array = result.getJSONArray("items")
    val items = List(array.length()) { index ->
        val row = array.getJSONObject(index)
        when (category) {
            RecordCategory.CheckIns -> AccountRecord.CheckIn(row.getString("habitName"), row.checkIn())
            RecordCategory.Raids -> {
                val event = when (row.getString("kind")) {
                    "action" -> RaidEvent.Action(row.getString("actionKind"), row.getInt("pointCost"),
                        row.getInt("effectAmount"))
                    "settlement" -> RaidEvent.Settlement(row.getString("outcome"), row.getString("phase"))
                    else -> error("Unknown raid event")
                }
                AccountRecord.Raid(row.getString("id"), row.getString("raidRunId"), row.getString("squadName"),
                    row.getString("occurredAtUtc"), row.getInt("contribution"), event)
            }
        }
    }
    return RecordsPage(items, result.getInt("page"), result.getBoolean("hasMore"))
}
