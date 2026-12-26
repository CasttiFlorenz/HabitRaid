package com.habitraid.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
    val progress = card?.let { current ->
        val seconds = rememberTimerSeconds(current.timer)
        when {
            complete -> 100
            action == HabitHomeAction.Count -> current.todayCount?.let { todayPercent(it, current.plan?.targetCount) }
            action == HabitHomeAction.StartTimer || action == HabitHomeAction.ContinueTimer ->
                todayPercent(seconds, current.plan?.targetDurationSeconds)
            else -> null
        }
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
                }
            }
            if (progress != null) TodayBar(progress)
            else if (card?.plan?.method != "review") {
                AppBadge(if (action == HabitHomeAction.Configure) "待配置打卡方案" else "今日进度待同步",
                    tone = AppTone.Muted)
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
                    HabitHomeAction.Review -> if (card?.plan?.method == "review") "图文打卡" else "查看详情"
                })
            }
        }
    }
}

@Composable
private fun WeekSegments(progress: WeeklyProgress) {
    val target = progress.target?.takeIf { it > 0 }
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("本周已完成 ${progress.achieved}/${target ?: "—"} ${progress.displayUnit}",
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        if (target != null && progress.targetCount != null) {
            LinearProgressIndicator(progress = { (progress.achieved.toFloat() / target).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
        } else if (target != null && target <= 7) {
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

internal fun todayPercent(value: Int, target: Int?): Int {
    if (target == null || target <= 0) return 0
    return (value.coerceIn(0, target).toLong() * 100 / target).toInt()
}

@Composable
private fun TodayBar(percent: Int) {
    val reached by animateFloatAsState(percent / 100f, tween(260), label = "今日进度")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("今日进度 $percent%", style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary)
        LinearProgressIndicator(progress = { reached }, modifier = Modifier.fillMaxWidth().height(9.dp).clip(CircleShape))
    }
}

@Composable
internal fun CountCheckInPage(detail: HabitDetailState, model: HomeViewModel, onSettings: () -> Unit) {
    val target = detail.plan?.targetCount ?: return
    val done = detail.progress?.todayAchieved == true || detail.successfulCheckIn != null
    val count = if (done) target else detail.todayCount
    AppPageHeader(detail.habit?.name.orEmpty(), model::closeHabit, enabled = !detail.busy) {
        IconButton(enabled = !detail.busy, onClick = onSettings) {
            AppIcon(AppSymbol.Settings, "配置方案")
        }
    }
    Spacer(Modifier.height(28.dp))
    HabitGroup {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(count?.toString() ?: "—", style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.primary)
            Text(" / $target 次", style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (count != null) TodayBar(todayPercent(count, target))
        else AppBadge("今日进度待同步", tone = AppTone.Muted)
        Spacer(Modifier.height(6.dp))
        AppButton(onClick = model::submitCheckIn, enabled = !done && !detail.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)) {
            if (done) {
                AppIcon(AppSymbol.Check)
                Spacer(Modifier.width(6.dp))
            }
            Text(when {
                done -> "今日已完成"
                detail.pendingCheckInRequestId != null && !detail.busy -> "重试同步"
                else -> "打卡 +1"
            })
        }
        if (!done && !detail.busy) detail.message?.let { Text(it) }
    }
}

@Composable
internal fun DeleteHabitDialog(name: String, dismiss: () -> Unit, confirm: () -> Unit) {
    RaidDialog(AppSymbol.Leaf, "彻底删除习惯？", "删除后无法恢复「$name」，已有打卡记录保留。",
        "确认删除", onConfirm = confirm, onDismiss = dismiss, destructive = true)
}

@Composable
internal fun ArchivedHabitCard(habit: HabitSummary, enabled: Boolean, model: HomeViewModel) = key(habit.id) {
    var deleting by rememberSaveable { mutableStateOf(false) }
    HabitGroup {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(AppSymbol.Leaf, modifier = Modifier.background(MaterialTheme.colorScheme.secondaryContainer,
                MaterialTheme.shapes.medium).padding(11.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(habit.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = { model.manageArchived(habit, false) },
                enabled = enabled, modifier = Modifier.weight(1f)) { Text("恢复习惯") }
            OutlinedButton(onClick = { deleting = true }, enabled = enabled, modifier = Modifier.weight(1f)) {
                Text("彻底删除", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (deleting) DeleteHabitDialog(habit.name, { deleting = false }) {
        deleting = false
        model.manageArchived(habit, true)
    }
}
