package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import com.habitraid.app.data.CheckInRecord
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.AccountRecord
import com.habitraid.app.data.RaidEvent
import com.habitraid.app.data.RecordCategory

@Composable
internal fun RecordsPanel(state: RecordsState, scroll: LazyListState, model: HomeViewModel,
    modifier: Modifier = Modifier) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { model.reading.open(ReadingPage.Report) }) { Text("个人周报") }
        TextButton(onClick = { model.reading.open(ReadingPage.Archive) }) { Text("图文归档") }
    }
    val raids = state.category == RecordCategory.Raids
    val label = if (raids) "副本记录" else "打卡记录"
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(Modifier.weight(1f), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.padding(4.dp)) {
                    RecordCategory.entries.forEach { category ->
                        val selected = state.category == category
                        val colors = MaterialTheme.colorScheme
                        Surface(selected = selected,
                            onClick = { if (!selected) model.selectRecords(category) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = CircleShape,
                            color = if (selected) colors.primary else colors.surfaceVariant,
                            contentColor = if (selected) colors.onPrimary else colors.onSurfaceVariant) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(if (category == RecordCategory.Raids) "副本记录" else "打卡记录",
                                    style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
            AppRefreshButton("刷新$label", !state.busy, model::refreshRecords, state.loading)
        }
        if (state.failedPage != null) {
            AppSecondaryButton(onClick = model::retryRecords, enabled = !state.busy) {
                Text("重试加载$label")
            }
        }
        if (state.page > 0 && state.items.isEmpty() && !state.loading && state.failedPage == null)
            AppEmptyState(if (raids) AppSymbol.Trophy else AppSymbol.Records, "还没有$label")
        LazyColumn(state = scroll, modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            itemsIndexed(state.items, key = { _, item -> item.id }) { index, item ->
                val day = recordDay(item)
                if (index == 0 || day != recordDay(state.items[index - 1])) {
                    Row(Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppIcon(AppSymbol.Calendar, tint = MaterialTheme.colorScheme.primary, size = 16.dp)
                        Text(day, style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                when (item) {
                    is AccountRecord.CheckIn -> CheckInHistoryCard(item.habitName, item.record)
                    is AccountRecord.Raid -> RaidRecordCard(item) { model.openHistoricalRaidReport(item.runId) }
                }
            }
            if (state.hasMore && state.failedPage == null) item {
                AppSecondaryButton(onClick = model::moreRecords, enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth()) { Text("加载更多$label") }
            }
        }
    }
}

internal fun actionLabel(kind: String) = when (kind.lowercase()) {
    "attack" -> "攻击"
    "defense" -> "防御"
    "rescue" -> "救援"
    "support" -> "支援"
    else -> "副本行动"
}

internal fun recordDay(item: AccountRecord): String = when (item) {
    is AccountRecord.CheckIn -> item.record.checkInDate
    is AccountRecord.Raid -> beijingDateTime(item.occurredAtUtc)?.toLocalDate()?.toString()
} ?: "日期未知"

internal fun actualCompletion(record: CheckInRecord): String? {
    val value = record.actualValue ?: return null
    val plan = record.plan
    val amount = when {
        plan?.method.equals("timed", true) -> durationLabel(value)
        plan?.method.equals("count", true) -> "$value ${plan?.unit?.takeIf { it.isNotBlank() } ?: "次"}"
        else -> value.toString()
    }
    return "实际完成 $amount"
}

@Composable
private fun RecordHeading(symbol: AppSymbol, title: String, detail: String?, trailing: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(shape = MaterialTheme.shapes.small, color = colors.primaryContainer) {
            AppIcon(symbol, modifier = Modifier.padding(9.dp), tint = colors.primary, size = 20.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = if (detail == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
        }
        trailing()
    }
}

@Composable
private fun CheckInHistoryCard(name: String, record: CheckInRecord) {
    val timed = record.plan?.method.equals("timed", true)
    Surface(shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RecordHeading(if (timed) AppSymbol.Clock else AppSymbol.Leaf, name, null) {
                when (record.status) {
                "Valid" -> AppBadge("+${record.pointsAwarded}行动点", tone = AppTone.Success, symbol = AppSymbol.Bolt)
                "Withdrawn" -> AppBadge("已撤回", tone = AppTone.Muted)
                else -> AppBadge("状态待确认", tone = AppTone.Muted)
                }
            }
        }
    }
}

internal fun actionEffect(action: RaidEvent.Action): String = when (action.kind.lowercase()) {
    "attack" -> "伤害 ${action.effect}"
    "defense" -> "护盾 +${action.effect}"
    "rescue", "support" -> "生命 +${action.effect}"
    else -> "效果 ${action.effect}"
}

@Composable
private fun RaidRecordCard(item: AccountRecord.Raid, open: () -> Unit) {
    val settlement = item.event is RaidEvent.Settlement
    val time = beijingDateTime(item.occurredAtUtc)?.toLocalTime()?.withSecond(0)?.withNano(0)?.toString()
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RecordHeading(if (settlement) AppSymbol.Trophy else AppSymbol.Shield, item.squadName, time) {
                if (settlement) AppIcon(AppSymbol.Arrow, "查看结算报告", tint = MaterialTheme.colorScheme.primary)
                else if (item.event is RaidEvent.Action)
                    AppBadge("−${item.event.cost} 行动点", symbol = AppSymbol.Bolt, tone = AppTone.Gold)
            }
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (val event = item.event) {
                    is RaidEvent.Action -> {
                        AppBadge(actionLabel(event.kind))
                        RecordStat(actionEffect(event))
                        RecordStat("贡献 +${item.contribution}")
                    }
                    is RaidEvent.Settlement -> {
                        AppBadge(raidHistoryOutcome(event.outcome),
                            tone = if (event.outcome == "Victory") AppTone.Success else AppTone.Muted)
                        RecordStat(raidHistoryPhase(event.phase))
                        RecordStat("我的贡献 ${item.contribution}")
                    }
                }
            }
        }
    }
    if (settlement) Surface(onClick = open, shape = MaterialTheme.shapes.medium, content = content)
    else Surface(shape = MaterialTheme.shapes.medium, content = content)
}

@Composable
private fun RecordStat(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
