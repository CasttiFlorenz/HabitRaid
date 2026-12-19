package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun RaidCheckInReturnPanel(ticket: RaidCheckInReturnState, habits: HabitListState, model: HomeViewModel, busy: Boolean = false, onReturn: () -> Unit) {
    val options=raidCheckInOptions(habits)
    Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Text("补点后返回原场次",style=MaterialTheme.typography.titleMedium)
            Text(ticket.team?.name ?: "原副本")
            Text(options.message)
            if(busy)Text("请等待打卡提交完成，再返回原场次")
            ticket.message?.let { Text(it) }
            if(ticket.loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            options.habits.take(3).forEach { habit ->
                OutlinedButton(enabled=!ticket.loading && !busy,onClick={model.openHabit(habit)},modifier=Modifier.fillMaxWidth()) { Text("去打卡：${habit.name}") }
            }
            Button(enabled=!ticket.loading && !busy,onClick=onReturn,modifier=Modifier.fillMaxWidth()) { Text("返回原场次并刷新") }
            Row {
                TextButton(enabled=!ticket.loading,onClick=model::refreshHabits){Text("刷新可打卡习惯")}
                TextButton(enabled=!ticket.loading,onClick=model::dismissRaidCheckInReturn){Text("取消返回")}
            }
        }
    }
}
