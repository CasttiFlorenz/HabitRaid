package com.habitraid.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.HabitSummary

@Composable
fun HabitHomeCardView(habit: HabitSummary, card: HabitHomeCard?, recentAward: Int?,
    enabled: Boolean, onOpen: () -> Unit) {
    val action = habitHomeAction(habit, card)
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(habit.name, style = MaterialTheme.typography.titleMedium)
            Text(when (action) {
                HabitHomeAction.Configure -> "待配置打卡方案"
                HabitHomeAction.Count -> "可按次数打卡 · 今日未达标"
                HabitHomeAction.StartTimer -> "可开始计时 · 今日未达标"
                HabitHomeAction.ContinueTimer -> when (card?.timer?.status) {
                    "Paused" -> "计时已暂停 · 已累计 ${card.timer?.elapsedSeconds ?: 0} 秒"
                    else -> "计时中 · 已累计 ${card?.timer?.elapsedSeconds ?: 0} 秒"
                }
                HabitHomeAction.Completed -> "今日已达标"
                HabitHomeAction.Review -> "状态待刷新，进入详情核对"
            })
            card?.progress?.let { Text("本周 ${it.achievedDays}/${it.targetDays ?: "-"} 天") }
            if (recentAward != null)
                Text("本次所得：+$recentAward 行动点", color = MaterialTheme.colorScheme.primary)
            Button(onClick = onOpen, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(when (action) {
                    HabitHomeAction.Configure -> "设置打卡方案"
                    HabitHomeAction.Count -> "计数打卡"
                    HabitHomeAction.StartTimer -> "开始计时"
                    HabitHomeAction.ContinueTimer -> "查看计时进度"
                    HabitHomeAction.Completed -> "查看今日结果"
                    HabitHomeAction.Review -> "查看习惯"
                })
            }
        }
    }
}
