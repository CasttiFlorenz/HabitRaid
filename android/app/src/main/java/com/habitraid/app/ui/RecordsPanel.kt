package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import com.habitraid.app.data.CheckInRecord
import androidx.compose.material3.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.AccountRecord
import com.habitraid.app.data.RaidEvent
import com.habitraid.app.data.RecordCategory

@Composable
internal fun RecordsPanel(state: RecordsState, scroll: LazyListState, model: HomeViewModel,
    modifier: Modifier = Modifier) {
    val raids = state.category == RecordCategory.Raids
    val label = if (raids) "副本记录" else "打卡记录"
    var weekly by rememberSaveable(state.owner) { mutableStateOf(false) }
    var from by rememberSaveable(state.owner) { mutableStateOf<String?>(null) }
    var to by rememberSaveable(state.owner) { mutableStateOf<String?>(null) }
    var filtering by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var selected by remember(state.owner, state.category) { mutableStateOf<AccountRecord.CheckIn?>(null) }
    if (filtering && weekly) {
        val report by model.reading.state.collectAsStateWithLifecycle()
        HistoryCalendar(report.reportWeek, true, { filtering = false }) {
            model.reading.selectWeek(it)
            filtering = false
        }
    } else if (filtering) HistoryRangeDialog(from, to, { filtering = false }) { start, end ->
        from = start
        to = end
        filtering = false
        scope.launch { scroll.scrollToItem(0) }
    }
    var activeMonday by remember { mutableStateOf(monday()) }
    LaunchedEffect(state.owner) {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        while (true) {
            val now = monday()
            if (activeMonday != now) {
                activeMonday = now
                selected = null
                model.refreshRecords()
            }
            val boundary = now.plusWeeks(1).atStartOfDay(zone).toInstant().toEpochMilli()
            kotlinx.coroutines.delay((boundary - System.currentTimeMillis()).coerceIn(1000L, 60000L))
        }
    }
    selected?.let { HistoryDetail(it, model) { selected = null } }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Surface(Modifier.weight(1f), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.padding(4.dp)) {
                    val colors = MaterialTheme.colorScheme
                    listOf("打卡记录", "副本记录", "个人周报").forEachIndexed { index, text ->
                        val active = if (weekly) index == 2 else index == state.category.ordinal
                        Surface(selected = active, onClick = {
                            if (active) {
                                if (weekly) model.reading.refresh() else model.refreshRecords()
                            } else {
                                weekly = index == 2
                                if (!weekly) model.selectRecords(RecordCategory.entries[index])
                            }
                        }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = CircleShape,
                            color = if (active) colors.primary else colors.surfaceVariant,
                            contentColor = if (active) colors.onPrimary else colors.onSurfaceVariant) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(text, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
            IconButton(onClick = { filtering = true }) {
                AppIcon(AppSymbol.Calendar, if (weekly) "筛选个人周报" else "筛选$label", tint = MaterialTheme.colorScheme.primary)
            }
        }
        if (weekly) {
            WeeklyHistory(model, state.owner)
            return@Column
        }
        val range = from != null || to != null
        if (range) InputChip(selected = true, onClick = { filtering = true },
            label = { Text("${from ?: "不限"} 至 ${to ?: "不限"}") })
        val items = remember(state.items, from, to) {
            if (range) state.items.filter { inHistoryRange(recordDay(it), from, to) } else state.items
        }
        // Raid history is paged. Continue through nonmatching pages until the range is reached.
        LaunchedEffect(state.page, state.hasMore, state.busy, from, to, raids) {
            if (range && items.isEmpty() && state.hasMore && !state.busy && state.failedPage == null)
                model.moreRecords()
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.failedPage != null) {
            AppSecondaryButton(onClick = model::retryRecords, enabled = !state.busy) {
                Text("重试加载$label")
            }
        }
        if (state.page > 0 && items.isEmpty() && !state.loading && !state.hasMore && state.failedPage == null)
            AppEmptyState(if (raids) AppSymbol.Trophy else AppSymbol.Records, if (range) "所选日期暂无记录" else "还没有$label")
        LazyColumn(state = scroll, modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                val day = recordDay(item)
                if (index == 0 || day != recordDay(items[index - 1])) {
                    Row(Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppIcon(AppSymbol.Calendar, tint = MaterialTheme.colorScheme.primary, size = 16.dp)
                        Text(day, style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                when (item) {
                    is AccountRecord.CheckIn -> {
                        val safe = item.visibleForWeek(activeMonday)
                        CheckInHistoryCard(safe) { selected = safe }
                    }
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

internal fun AccountRecord.CheckIn.visibleForWeek(weekStart: LocalDate): AccountRecord.CheckIn {
    if (!reviewedByMe || (submitterName != null && recordDay(this) >= weekStart.toString())) return this
    return copy(habitName = "图文审核", submitterName = null, note = null, imageIds = emptyList(),
        submittedAtUtc = approvedAt)
}

internal fun inHistoryRange(day: String, from: String?, to: String?) =
    (from == null || day >= from) && (to == null || day <= to)

@Composable
private fun WeeklyHistory(model: HomeViewModel, owner: String?) {
    val reading = model.reading
    val state by reading.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(reading, lifecycle, owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) reading.open(ReadingPage.Report)
            if (event == Lifecycle.Event.ON_PAUSE) reading.visible(false)
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            if (reading.state.value.page == ReadingPage.Report) reading.close()
        }
    }
    if (state.owner == owner && state.page == ReadingPage.Report) key(state.reportWeek) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            WeeklySection(state, reading)
        }
    }
}

@Composable
private fun HistoryRangeDialog(from: String?, to: String?, close: () -> Unit, apply: (String?, String?) -> Unit) {
    var start by rememberSaveable { mutableStateOf(from) }
    var end by rememberSaveable { mutableStateOf(to) }
    var pick by rememberSaveable { mutableStateOf<Int?>(null) }
    pick?.let { side ->
        val date = (if (side == 0) start else end)?.let(LocalDate::parse)
        HistoryCalendar(date, false, { pick = null }) { chosen ->
            if (side == 0) start = chosen.toString() else end = chosen.toString()
            pick = null
        }
        return
    }
    val invalid = start != null && end != null && start!! > end!!
    AlertDialog(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface, title = { Text("筛选日期") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("开始日期" to start, "结束日期" to end).forEachIndexed { index, (name, value) ->
                OutlinedButton(onClick = { pick = index }, modifier = Modifier.fillMaxWidth()) {
                    Text(name, Modifier.weight(1f))
                    Text(value ?: "不限")
                }
            }
            if (invalid) Text("结束日期不能早于开始日期", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(onClick = { apply(start, end) }, enabled = !invalid) { Text("确定") } },
        dismissButton = { TextButton(onClick = { apply(null, null) }) { Text("重置") } })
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
private fun CheckInHistoryCard(item: AccountRecord.CheckIn, open: () -> Unit) {
    val record = item.record
    val symbol = when {
        item.reviewedByMe -> AppSymbol.People
        record.plan?.method == "timed" -> AppSymbol.Clock
        record.plan?.method == "review" -> AppSymbol.Records
        else -> AppSymbol.Leaf
    }
    val timestamp = if (item.reviewedByMe) item.approvedAt else item.submittedAtUtc
    val time = timestamp?.let { beijingDateTime(it) }?.toLocalTime()?.withSecond(0)?.withNano(0)?.toString()
    Surface(onClick = open, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RecordHeading(symbol, item.habitName, listOfNotNull(item.submitterName, time).joinToString("  ")) {
                when {
                    item.reviewedByMe -> AppBadge("审核通过", symbol = AppSymbol.Check)
                    record.status == "Expired" -> AppBadge("已过期", tone = AppTone.Muted, symbol = AppSymbol.Clock)
                    record.status == "Withdrawn" -> AppBadge("已撤回", tone = AppTone.Muted)
                    record.pointsAwarded > 0 -> AppBadge("+${record.pointsAwarded}行动点", tone = AppTone.Success, symbol = AppSymbol.Bolt)
                    record.status == "Valid" -> AppBadge("已打卡", tone = AppTone.Success)
                    else -> AppBadge(reviewStatus(record.status), tone = AppTone.Muted)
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
