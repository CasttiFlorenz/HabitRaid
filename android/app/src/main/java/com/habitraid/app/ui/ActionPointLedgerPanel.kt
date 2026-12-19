package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class LedgerRowContent(val title: String, val change: String, val time: String,
    val source: String?, val canOpenRecord: Boolean)

fun ledgerRowContent(item: ActionPointListItem): LedgerRowContent {
    val change = when (item.direction) {
        "Credit" -> "收入 +${item.amount} 点"
        "Debit" -> "支出 −${item.amount} 点"
        else -> "${item.direction} ${item.amount} 点"
    }
    val time = runCatching { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .format(Instant.parse(item.postedAtUtc).atZone(ZoneId.systemDefault())) }.getOrDefault(item.postedAtUtc)
    val canOpen = item.kind in setOf(ActionPointKind.CheckInIncome, ActionPointKind.CheckInReversal) &&
        item.source?.checkInId != null
    val source = if (item.kind == ActionPointKind.RaidExpense)
        item.source?.raidRunId?.let { "用途：副本行动 · 场次 $it" } ?: "用途：副本行动"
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
        Text("原打卡记录", style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = model::closeLedgerRecord) { Text("返回收支明细") }
        if (record.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        record.message?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            Button(enabled = !record.loading, onClick = model::retryLedgerRecord) { Text("重试读取原记录") }
        }
        record.record?.let { original ->
            Text("打卡日期：${original.checkInDate ?: "未提供"}")
            Text("状态：${when (original.status) { "Valid" -> "有效打卡"; "Withdrawn" -> "已撤回"; else -> original.status }}")
            Text("当次获得 ${original.pointsAwarded} 行动点")
            original.plan?.let { plan ->
                Text("当次方案：${if (plan.method.equals("count", true)) "计数" else "计时"}")
                val target = plan.targetCount?.let { "$it ${plan.unit.orEmpty()}" }
                    ?: plan.targetDurationSeconds?.let { "$it 秒" } ?: "未提供"
                Text("当次目标：$target")
            }
            original.actualValue?.let { Text("实际完成：$it") }
        }
        return
    }
    Text("行动点收支明细", style = MaterialTheme.typography.headlineMedium)
    TextButton(onClick = onBack) { Text("返回") }
    Text("收入、撤回冲销与副本消费", color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (state.isEmpty) AppEmptyState(AppSymbol.Coin,"暂无收支记录","完成一次打卡，行动点会记录在这里")
    state.items.forEach { item ->
        val row = ledgerRowContent(item)
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.title, style = MaterialTheme.typography.titleMedium)
                Text(row.change, style = MaterialTheme.typography.titleLarge)
                Text(row.time, color = MaterialTheme.colorScheme.onSurfaceVariant)
                row.source?.let { AppDisclosure("用途详情"){Text(it)} }
                if (row.canOpenRecord) TextButton(onClick = { model.openLedgerRecord(item.id) }) {
                    Text("查看原打卡记录")
                }
            }
        }
    }
    OutlinedButton(enabled = !state.loading, onClick = { model.loadActionPointLedger() },
        modifier = Modifier.fillMaxWidth()) { Text("刷新明细") }
    if (state.message != null || state.hasMore) Button(enabled = !state.loading,
        modifier = Modifier.fillMaxWidth(), onClick = {
            model.loadActionPointLedger(if (state.message != null) state.retryLoadMore else true)
        }) { Text(if (state.message != null) "重试" else "加载更多") }
}
