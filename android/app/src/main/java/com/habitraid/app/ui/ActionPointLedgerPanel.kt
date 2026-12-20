package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import androidx.compose.ui.Alignment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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

@Composable
fun ActionPointLedgerPanel(state: ActionPointLedgerState, record: LedgerRecordState,
    model: HomeViewModel, onBack: () -> Unit) {
    BackHandler {
        if (record.entryId != null) model.closeLedgerRecord() else onBack()
    }
    if (record.entryId != null) {
        AppPageHeader("原打卡记录", model::closeLedgerRecord, "返回收支明细")
        if (record.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        record.message?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            Button(enabled = !record.loading, onClick = model::retryLedgerRecord) { Text("重试读取原记录") }
        }
        record.record?.let { original ->
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val valid = original.status == "Valid"
                    AppBadge(when (original.status) {
                        "Valid" -> "有效打卡"
                        "Withdrawn" -> "已撤回"
                        else -> "状态待刷新"
                    }, tone = if (valid) AppTone.Success else AppTone.Muted)
                    Text(original.checkInDate ?: "日期未提供", style = MaterialTheme.typography.titleLarge)
                    Text("当次获得 ${original.pointsAwarded} 行动点",
                        color = MaterialTheme.colorScheme.secondary)
                    HorizontalDivider()
                    val plan = original.plan
                    val suffix = if (plan?.targetDurationSeconds != null) " 秒" else ""
                    plan?.let {
                        val method = when {
                            it.method.equals("count", true) -> "计数"
                            it.targetDurationSeconds != null -> "计时"
                            else -> "未提供"
                        }
                        Text("当次方案：$method")
                        val target = it.targetCount ?: it.targetDurationSeconds
                        Text("当次目标：" + (target?.let { amount -> "$amount$suffix" } ?: "未提供"))
                    }
                    original.actualValue?.let { Text("实际完成：$it$suffix") }
                }
            }
        }
        return
    }
    AppPageHeader("行动点收支明细", onBack, "返回") {
        AppRefreshButton("刷新明细", !state.loading, { model.loadActionPointLedger() }, state.loading)
    }
    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (state.isEmpty) AppEmptyState(AppSymbol.Coin, "暂无收支记录", "完成一次打卡后在这里查看")
    state.items.forEach { item ->
        key(item.id) {
            val row = ledgerRowContent(item)
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppIcon(AppSymbol.Coin, tint = MaterialTheme.colorScheme.primary, size = 20.dp)
                        Text(row.title, style = MaterialTheme.typography.titleMedium)
                    }
                    Text(row.time, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AppBadge(row.change, modifier = Modifier.align(Alignment.End), tone = when (item.direction) {
                        "Credit" -> AppTone.Success
                        "Debit" -> AppTone.Primary
                        else -> AppTone.Muted
                    })
                    row.source?.let { AppDisclosure("用途详情") { Text(it) } }
                    if (row.canOpenRecord) TextButton(onClick = { model.openLedgerRecord(item.id) }) {
                        Text("查看原打卡记录")
                    }
                }
            }
        }
    }
    if (state.message != null || state.hasMore) Button(enabled = !state.loading,
        modifier = Modifier.fillMaxWidth(), onClick = {
            model.loadActionPointLedger(if (state.message != null) state.retryLoadMore else true)
        }) { Text(if (state.message != null) "重试" else "加载更多") }
}
