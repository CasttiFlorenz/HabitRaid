package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun RaidHomePanel(state: RaidHomeState, model: HomeViewModel, onOpen: (String, Boolean) -> Unit,
    onSquads: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("我的副本", style = MaterialTheme.typography.titleLarge)
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.message?.let { Text(it) }
            var expanded by remember { mutableStateOf(false) }
            val selected = state.squads.find { it.id == state.selectedSquadId }
            if (state.squads.isNotEmpty()) Box {
                OutlinedButton(enabled = !state.loading, modifier = Modifier.fillMaxWidth(), onClick = { expanded = true }) {
                    Text("当前队伍：${selected?.name ?: "请选择队伍"} ▾")
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    state.squads.forEach { team -> DropdownMenuItem(enabled = !state.loading, text = { Text(team.name) }, onClick = {
                        expanded = false; model.selectRaidSquad(team.id)
                    }) }
                }
            }
            if (state.loaded && state.squads.isEmpty()) {
                Text("还没有小队，先创建或加入一支小队")
                Button(onClick = onSquads, modifier = Modifier.fillMaxWidth()) { Text("前往小队大厅") }
            } else {
                val content = raidLobbyContent(state.lobby)
                Text(content.title, style = MaterialTheme.typography.titleMedium)
                Text(content.explanation)
                content.action?.let { label -> Button(enabled = !state.loading && selected != null,
                    modifier = Modifier.fillMaxWidth(), onClick = { selected?.let { onOpen(it.id, false) } }) { Text(label) } }
                if (state.lobby?.phase == "completed" && content.canCreate) OutlinedButton(
                    enabled = !state.loading && selected != null, modifier = Modifier.fillMaxWidth(),
                    onClick = { selected?.let { onOpen(it.id, true) } }) { Text("再开一场") }
            }
            TextButton(enabled = !state.loading, onClick = model::refreshRaidHome) { Text("刷新副本入口") }
        }
    }
}

@Composable
fun SelectedRaidLobbyPanel(state: SquadPanelState, model: HomeViewModel) {
    val team = state.selected ?: return
    val content = raidLobbyContent(state.lobby)
    Text(team.name, style = MaterialTheme.typography.titleLarge)
    Text(content.title, style = MaterialTheme.typography.titleMedium)
    Text(content.explanation)
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let { Text(it) }
    content.action?.let { label -> Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
        onClick = { model.openRaidFromLobby(team.id) }) { Text(label) } }
    if (state.lobby?.phase == "completed" && content.canCreate) OutlinedButton(enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(), onClick = { model.openRaidFromLobby(team.id, createNew = true) }) { Text("再开一场") }
    if (state.lobby?.canCancel == true) OutlinedButton(enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(), onClick = { model.askCancelRaidPreparation(true) }) { Text("取消本轮备战") }
    TextButton(enabled = !state.busy, onClick = model::refreshSelectedRaidLobby) { Text("刷新队伍阶段") }
}

@Composable
fun CancelRaidPreparationDialog(state: SquadPanelState, model: HomeViewModel) {
    if (state.cancelPreparation == null) return
    AlertDialog(onDismissRequest = { model.askCancelRaidPreparation(false) },
        title = { Text("取消本轮备战？") },
        text = { Text("将取消当前版本的副本配置，双方已确认的准备状态都会失效。重新创建后需要双方重新确认；不会启动副本。") },
        confirmButton = { TextButton(onClick = model::confirmCancelRaidPreparation) { Text("确认取消备战") } },
        dismissButton = { TextButton(onClick = { model.askCancelRaidPreparation(false) }) { Text("保留备战") } })
}
