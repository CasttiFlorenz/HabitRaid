package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.CheckInRecord
import com.habitraid.app.data.HabitSummary

internal fun durationLabel(seconds: Int?): String = when {
    seconds == null -> "未设置"
    seconds < 60 -> "$seconds 秒"
    seconds % 60 == 0 -> "${seconds / 60} 分钟"
    else -> "${seconds / 60} 分 ${seconds % 60} 秒"
}

@Composable
internal fun HabitGroup(
    tinted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = if (tinted) colors.primaryContainer else colors.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun HabitRecordLink(habit: HabitSummary, card: HabitHomeCard?, open: () -> Unit) {
    val archived = habit.status == "Archived"
    Surface(onClick = open, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(if (card?.plan?.method == "timed") AppSymbol.Clock else AppSymbol.Calendar,
                tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(habit.name, style = MaterialTheme.typography.titleMedium)
                if (archived) AppBadge("已归档", tone = AppTone.Muted)
                else card?.progress?.let {
                    Text("本周已完成 ${it.achievedDays} 天", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            AppIcon(AppSymbol.Arrow)
        }
    }
}

@Composable
internal fun CheckInHistoryCard(record: CheckInRecord, busy: Boolean, notice: String?, withdraw: () -> Unit) {
    val valid = record.status == "Valid"
    HabitGroup {
        Text(record.checkInDate ?: "日期未知", style = MaterialTheme.typography.titleMedium)
        when (record.status) {
            "Valid" -> AppBadge("已完成  +${record.pointsAwarded} 行动点", tone = AppTone.Success, symbol = AppSymbol.Check)
            "Withdrawn" -> AppBadge("已撤回", tone = AppTone.Muted)
            else -> AppBadge(record.status, tone = AppTone.Muted)
        }
        val plan = record.plan
        val count = plan?.method.equals("count", ignoreCase = true)
        val actual = when {
            record.actualValue == null -> "未记录"
            plan == null -> record.actualValue.toString()
            count -> record.actualValue.toString()
            else -> durationLabel(record.actualValue)
        }
        Text("实际完成 $actual", fontWeight = FontWeight.SemiBold)
        if (plan != null) {
            val goal = if (count) "次数 ${plan.targetCount ?: "—"}"
                else durationLabel(plan.targetDurationSeconds)
            Text("提交时方案 v${plan.version}：每周 ${plan.weeklyTargetDays ?: "—"} 天，每日 $goal",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (notice != null) AppBadge(notice, tone = if (valid) AppTone.Danger else AppTone.Muted)
        if (valid) TextButton(onClick = withdraw, enabled = !busy) { Text("撤回") }
    }
}
