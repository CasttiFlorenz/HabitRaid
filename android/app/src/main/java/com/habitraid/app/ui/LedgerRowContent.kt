package com.habitraid.app.ui

import com.habitraid.app.data.*

data class LedgerRowContent(val title: String, val change: String, val time: String,
    val source: String?, val canOpenRecord: Boolean)

fun ledgerRowContent(item: ActionPointListItem): LedgerRowContent {
    val change = when (item.direction) {
        "Credit" -> "收入 +${item.amount} 点"
        "Debit" -> "支出 −${item.amount} 点"
        else -> "${item.direction} ${item.amount} 点"
    }
    val time = beijingTime(item.postedAtUtc)
    val canOpen = item.kind in setOf(ActionPointKind.CheckInIncome, ActionPointKind.CheckInReversal) &&
        item.source?.checkInId != null
    val source = if (item.kind == ActionPointKind.RaidExpense)
        item.source?.raidRunId?.let { "用途：副本行动\n场次 $it" } ?: "用途：副本行动"
        else null
    return LedgerRowContent(item.displayName, change, time, source, canOpen)
}

data class LedgerRecordState(val entryId: String? = null, val loading: Boolean = false,
    val record: CheckInRecord? = null, val message: String? = null)
