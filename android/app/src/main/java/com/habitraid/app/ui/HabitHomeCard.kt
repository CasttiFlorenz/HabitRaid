package com.habitraid.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.HabitSummary
import com.habitraid.app.data.WeeklyProgress

@Composable
fun HabitHomeCardView(habit: HabitSummary, card: HabitHomeCard?, recentAward: Int?,
    enabled: Boolean, onOpen: () -> Unit) = key(habit.id) {
    val action = habitHomeAction(habit, card)
    val colors = MaterialTheme.colorScheme
    val complete = action == HabitHomeAction.Completed
    val icon = when {
        complete -> AppSymbol.Check
        card?.plan?.method == "timed" -> AppSymbol.Clock
        else -> AppSymbol.Leaf
    }
    val subtitle = when (action) {
        HabitHomeAction.Configure -> "待配置打卡方案"
        HabitHomeAction.Count -> card?.plan?.let { plan ->
            plan.targetCount?.let { "今日次数 $it" }
        } ?: "次数打卡"
        HabitHomeAction.StartTimer -> card?.plan?.targetDurationSeconds?.let {
            if (it % 60 == 0) "今日目标 ${it / 60} 分钟" else "今日目标 $it 秒"
        } ?: "计时打卡"
        HabitHomeAction.ContinueTimer -> card?.timer?.let {
            if (it.status == "Paused") "已暂停，累计 ${it.elapsedSeconds} 秒" else "计时中"
        } ?: "计时中"
        HabitHomeAction.Completed -> "今日已完成"
        HabitHomeAction.Review -> if (habit.status == "Archived") "已归档" else "状态待刷新"
    }
    val accent by animateColorAsState(if (complete) colors.secondary else colors.primary,
        tween(200), label = "习惯状态")
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppIcon(icon, modifier = Modifier.background(accent.copy(alpha = .11f),
                    MaterialTheme.shapes.medium).padding(11.dp), tint = accent)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(habit.name, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                        color = if (complete) accent else colors.onSurfaceVariant)
                }
            }
            card?.progress?.let { WeekSegments(it) }
            if (complete && recentAward != null && recentAward > 0) {
                AppBadge("本次获得 +$recentAward 行动点", tone = AppTone.Success, symbol = AppSymbol.Coin)
            }
            AppButton(onClick = onOpen, enabled = enabled, modifier = Modifier.fillMaxWidth(),
                colors = if (complete) ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.secondaryContainer, contentColor = colors.onSecondaryContainer)
                else ButtonDefaults.buttonColors()) {
                Text(when (action) {
                    HabitHomeAction.Configure -> "设置方案"
                    HabitHomeAction.Count -> "去打卡"
                    HabitHomeAction.StartTimer -> "开始计时"
                    HabitHomeAction.ContinueTimer -> "继续计时"
                    HabitHomeAction.Completed -> "查看结果"
                    HabitHomeAction.Review -> "查看详情"
                })
            }
        }
    }
}

@Composable
private fun WeekSegments(progress: WeeklyProgress) {
    val target = progress.targetDays?.takeIf { it in 1..7 }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("本周已完成 ${progress.achievedDays}/${target ?: "—"} 天",
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        if (target != null) {
            // Segments count days towards the goal, not dates on the calendar.
            val reached by animateFloatAsState(progress.achievedDays.coerceIn(0, target).toFloat(),
                tween(220), label = "本周进度")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                repeat(target) { index ->
                    Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(colors.surfaceVariant)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth((reached - index).coerceIn(0f, 1f))
                            .background(if (progress.targetMet) colors.secondary else colors.primary))
                    }
                }
            }
        }
    }
}
