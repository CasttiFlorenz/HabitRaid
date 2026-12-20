package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun RaidHomePanel(state: RaidHomeState, model: HomeViewModel, onOpen: (String, Boolean) -> Unit,
    onSquads: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RaidHeaderRow({ AppSectionTitle("我的副本", symbol = AppSymbol.Shield) }) {
            AppRefreshButton("刷新副本入口", !state.loading, model::refreshRaidHome, state.loading)
        }
        state.message?.let { Text(it) }
        var expanded by remember(state.selectedSquadId) { mutableStateOf(false) }
        val selected = state.squads.find { it.id == state.selectedSquadId }
        if (state.squads.isNotEmpty()) Box {
            OutlinedButton(enabled = !state.loading, modifier = Modifier.fillMaxWidth(), onClick = { expanded = true }) {
                Text("当前队伍", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(10.dp))
                Text(selected?.name ?: "请选择队伍", modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("▾")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                state.squads.forEach { team -> DropdownMenuItem(enabled = !state.loading, text = { Text(team.name) }, onClick = {
                    expanded = false; model.selectRaidSquad(team.id)
                }) }
            }
        }
        if (state.loaded && state.squads.isEmpty() && state.message == null && !state.loading) {
            AppEmptyState(AppSymbol.People, "还没有小队", "和伙伴组队后即可备战")
            Button(onClick = onSquads, modifier = Modifier.fillMaxWidth()) { Text("前往小队大厅") }
        } else if (selected != null) {
            val content = raidLobbyContent(state.lobby)
            RaidBanner(modifier = preparationLink(content, !state.loading) { onOpen(selected.id, false) },
                victory = state.lobby?.phase == "completed") {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RaidPixelPortrait("boss", "副本首领")
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(content.title, style = MaterialTheme.typography.titleLarge)
                        Text("小队成员 ${selected.memberCount}/${selected.memberLimit}",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    if (content.openPreparation) AppIcon(AppSymbol.Arrow)
                }
                if (content.explanation.isNotEmpty() && (state.lobby?.phase != "active" || content.action == null))
                    Text(content.explanation)
            }
            content.action?.let { label -> Button(enabled = !state.loading,
                modifier = Modifier.fillMaxWidth(), onClick = { onOpen(selected.id, false) }) { Text(label) } }
            if (state.lobby?.phase == "completed" && content.canCreate) OutlinedButton(
                enabled = !state.loading, modifier = Modifier.fillMaxWidth(),
                onClick = { onOpen(selected.id, true) }) { Text("再开一场") }
        }
    }
}

@Composable
fun SelectedRaidLobbyPanel(state: SquadPanelState, model: HomeViewModel, showHeader: Boolean = true) {
    val team = state.selected ?: return
    val content = raidLobbyContent(state.lobby)
    if (showHeader) {
        Text(team.name, style = MaterialTheme.typography.titleLarge)
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.message?.let { Text(it) }
    }
    RaidHeaderRow({
        Row(preparationLink(content, !state.busy) { model.openRaidFromLobby(team.id) }
            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            AppBadge(content.title, symbol = AppSymbol.Shield)
            if (content.openPreparation) AppIcon(AppSymbol.Arrow, tint = MaterialTheme.colorScheme.primary)
        }
    }) {
        AppRefreshButton("刷新队伍阶段", !state.busy, model::refreshSelectedRaidLobby, state.busy)
    }
    if (content.explanation.isNotEmpty() && (state.lobby?.phase != "active" || content.action == null))
        Text(content.explanation)
    content.action?.let { label -> Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
        onClick = { model.openRaidFromLobby(team.id) }) { Text(label) } }
    if (state.lobby?.phase == "completed" && content.canCreate) OutlinedButton(enabled = !state.busy,
        modifier = Modifier.fillMaxWidth(), onClick = { model.openRaidFromLobby(team.id, createNew = true) }) { Text("再开一场") }
    if (state.lobby?.canCancel == true) TextButton(enabled = !state.busy,
        onClick = { model.askCancelRaidPreparation(true) }) {
        Text("取消本轮备战", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun preparationLink(content: RaidLobbyContent, enabled: Boolean, open: () -> Unit): Modifier =
    if (content.openPreparation) Modifier.clip(MaterialTheme.shapes.large)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "进入备战", onClick = open)
    else Modifier

@Composable
fun CancelRaidPreparationDialog(state: SquadPanelState, model: HomeViewModel) {
    if (state.cancelPreparation == null) return
    AlertDialog(onDismissRequest = { model.askCancelRaidPreparation(false) },
        title = { Text("取消本轮备战？") },
        text = { Text("将取消当前版本的副本配置，双方已确认的准备状态都会失效。重新创建后需要双方重新确认；不会启动副本。") },
        confirmButton = { TextButton(onClick = model::confirmCancelRaidPreparation) { Text("确认取消备战") } },
        dismissButton = { TextButton(onClick = { model.askCancelRaidPreparation(false) }) { Text("保留备战") } })
}
