package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun RaidCheckInReturnPanel(
    ticket: RaidCheckInReturnState,
    habits: HabitListState,
    model: HomeViewModel,
    compact: Boolean = false,
    busy: Boolean = false,
    onReturn: () -> Unit
) {
    val enabled = !ticket.loading && !busy
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!compact) {
                val options = raidCheckInOptions(habits)
                RaidHeaderRow({ AppSectionTitle(ticket.team?.name ?: "补充行动点", symbol = AppSymbol.Shield) }) {
                    AppRefreshButton("刷新可打卡习惯", enabled && !habits.loading, model::refreshHabits, habits.loading)
                }
                if (options.habits.isEmpty()) Text(options.message)
                else AppDisclosure("可打卡习惯（${options.habits.size}）") {
                    options.habits.forEach { habit ->
                        TextButton(enabled = enabled, onClick = { model.openHabit(habit) }) {
                            Text("去打卡：${habit.name}")
                        }
                    }
                }
            }
            ticket.message?.let { Text(it) }
            if (ticket.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            AppButton(onClick = onReturn, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                AppIcon(AppSymbol.Shield)
                Spacer(Modifier.width(8.dp))
                Text("返回原场次")
            }
            if (!compact) {
                TextButton(enabled = enabled, onClick = model::dismissRaidCheckInReturn) { Text("取消返回") }
            }
        }
    }
}
