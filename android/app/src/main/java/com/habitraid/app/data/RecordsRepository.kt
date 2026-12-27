package com.habitraid.app.data

import org.json.JSONObject

enum class RecordCategory { CheckIns, Raids }

sealed interface AccountRecord {
    val id: String

    data class CheckIn(val habitName: String, val record: CheckInRecord,
        val submittedAtUtc: String? = null, val note: String? = null,
        val imageIds: List<String> = emptyList(), val reviewedByMe: Boolean = false,
        val approvedAt: String? = null, val submitterName: String? = null) : AccountRecord {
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

internal fun parseCheckInHistory(raw: String): RecordsPage {
    val rows = org.json.JSONArray(raw)
    return RecordsPage(List(rows.length()) { i ->
        val row = rows.getJSONObject(i)
        val method = row.getString("method").lowercase()
        val target = row.getInt("targetValue")
        val reviewed = row.getBoolean("reviewedByMe")
        val submitter = if (row.isNull("submitterName")) null else row.getString("submitterName").takeIf { it.isNotBlank() }
        val redacted = reviewed && submitter == null
        val plan = CheckInPlanSnapshot(0, method, null, target.takeIf { method == "count" },
            target.takeIf { method == "timed" }, if (row.isNull("unit")) null else row.getString("unit"))
        val record = CheckInRecord(row.getString("id"), if (row.isNull("habitId")) "" else row.getString("habitId"),
            row.getString("status"), row.getInt("actualValue").takeUnless { method == "review" },
            row.getInt("pointsAwarded"), 0, row.getString("date"), plan)
        AccountRecord.CheckIn(if (redacted) "图文审核" else row.getString("habitName"), record, row.getString("submittedAtUtc"),
            if (redacted || row.isNull("note")) null else row.getString("note"),
            if (redacted) emptyList() else row.getJSONArray("imageIds").let { ids -> List(ids.length()) { ids.getString(it) } },
            reviewed, if (row.isNull("approvedAt")) null else row.getString("approvedAt"), submitter)
    }, 1, false)
}

interface RecordsRepository {
    suspend fun weeklyReport(token: String, week: String): WeeklyReading = throw UnsupportedOperationException()
    suspend fun reviewList(token: String, week: String?): List<ReviewReading> = throw UnsupportedOperationException()
    suspend fun reviewDetail(token: String, id: String): ReviewReading = throw UnsupportedOperationException()
    suspend fun reviewDecision(token: String, id: String, approve: Boolean) { throw UnsupportedOperationException() }
    suspend fun reviewImage(token: String, id: String): ByteArray = throw UnsupportedOperationException()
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

data class WeeklyMetric(val id: String, val name: String, val target: Int, val completed: Int, val unit: String)
data class WeeklyReading(val status: String, val canRetry: Boolean, val metrics: List<WeeklyMetric>, val advice: Map<String, String>,
    val suggestedTargets: Map<String, Int> = emptyMap())
data class ReviewReading(val id: String, val habitName: String, val authorName: String, val status: String,
    val note: String?, val images: List<String>, val canDecide: Boolean, val week: String, val submittedAt: String)
internal fun parseWeeklyReading(raw: String): WeeklyReading {
    val json = JSONObject(raw); val rows = json.getJSONObject("statistics").getJSONArray("habits")
    val unavailable = json.optString("errorCode") == "weekly_report_not_found"
    val advice = if (unavailable) org.json.JSONArray() else json.getJSONArray("advice")
    return WeeklyReading(if (unavailable) "Unavailable" else json.getString("status"),
        !unavailable && json.optBoolean("canRetry", false), List(rows.length()) {
        val row = rows.getJSONObject(it)
        WeeklyMetric(row.getString("habitId"), row.getString("name"), row.getInt("target"), row.getInt("completed"), row.getString("unit"))
    }, (0 until advice.length()).associate { val row = advice.getJSONObject(it); row.getString("habitId") to row.getString("text") },
        (0 until advice.length()).mapNotNull {
            val row = advice.getJSONObject(it)
            row.optInt("suggestedTarget", 0).takeIf { n -> n > 0 }?.let { n -> row.getString("habitId") to n }
        }.toMap())
}
internal fun parseReviewReading(json: JSONObject) = ReviewReading(json.getString("id"), json.optString("habitName", "图文习惯"),
    json.optString("authorName", "队友"), json.getString("status"), if (json.isNull("note")) null else json.getString("note"),
    json.getJSONArray("imageIds").let { ids -> List(ids.length()) { ids.getString(it) } }, json.getBoolean("canDecide"),
    json.getString("weekStart"), json.getString("submittedAt"))
