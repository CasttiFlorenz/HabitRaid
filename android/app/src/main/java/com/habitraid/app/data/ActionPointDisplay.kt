package com.habitraid.app.data

enum class ActionPointKind { CheckInIncome, CheckInReversal, RaidExpense, Unknown }
data class ActionPointSource(val checkInId: String? = null, val raidRunId: String? = null,
    val raidActionId: String? = null)
data class ActionPointListItem(val id: String, val kind: ActionPointKind, val displayName: String,
    val direction: String, val amount: Long, val postedAtUtc: String, val source: ActionPointSource?)

fun ActionPointEntry.toListItem(): ActionPointListItem {
    val kind = when (reason) {
        "CheckInCompleted" -> ActionPointKind.CheckInIncome
        "CheckInWithdrawn" -> ActionPointKind.CheckInReversal
        "RaidAction" -> ActionPointKind.RaidExpense
        else -> ActionPointKind.Unknown
    }
    val name = when (kind) {
        ActionPointKind.CheckInIncome -> "打卡收入"
        ActionPointKind.CheckInReversal -> "打卡撤回冲销"
        ActionPointKind.RaidExpense -> "副本行动消费"
        ActionPointKind.Unknown -> reason
    }
    val source = when (kind) {
        ActionPointKind.RaidExpense -> raidRunId?.let { ActionPointSource(raidRunId = it, raidActionId = raidActionId) }
        ActionPointKind.CheckInIncome, ActionPointKind.CheckInReversal -> checkInId?.let { ActionPointSource(checkInId = it) }
        else -> null
    }
    return ActionPointListItem(id, kind, name, direction, amount, postedAtUtc, source)
}
