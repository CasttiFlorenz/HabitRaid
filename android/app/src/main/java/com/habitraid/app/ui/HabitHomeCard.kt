package com.habitraid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.HabitSummary

@Composable
fun HabitHomeCardView(habit: HabitSummary, card: HabitHomeCard?, recentAward: Int?,
    enabled: Boolean, onOpen: () -> Unit) {
    val action = habitHomeAction(habit, card)
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.background(MaterialTheme.colorScheme.surface).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (action == HabitHomeAction.Completed) "✓" else "•",
                    modifier = Modifier.background(MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.shapes.medium).padding(horizontal = 13.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(habit.name, style = MaterialTheme.typography.titleMedium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(when (action) {
                HabitHomeAction.Configure -> "待配置打卡方案"
                HabitHomeAction.Count -> "今日未达标 · 次数打卡"
                HabitHomeAction.StartTimer -> "今日未达标 · 计时打卡"
                HabitHomeAction.ContinueTimer -> when (card?.timer?.status) {
                    "Paused" -> "计时已暂停 · 已累计 ${card.timer?.elapsedSeconds ?: 0} 秒"
                    else -> "计时中 · 已累计 ${card?.timer?.elapsedSeconds ?: 0} 秒"
                }
                HabitHomeAction.Completed -> "今日已完成"
                HabitHomeAction.Review -> "状态待刷新"
                    }, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            card?.progress?.let { Text("本周已完成 ${it.achievedDays}/${it.targetDays ?: "—"} 天",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (recentAward != null)
                Text("本次获得 +$recentAward 行动点", color = MaterialTheme.colorScheme.secondary)
            Button(onClick = onOpen, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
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
