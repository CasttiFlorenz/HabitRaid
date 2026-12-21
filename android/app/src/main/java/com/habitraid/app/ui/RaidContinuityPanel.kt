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
        if (state.loaded && state.squads.isEmpty() && state.message == null && !state.loading) {
            AppEmptyState(AppSymbol.People, "还没有小队", "和伙伴组队后即可备战")
            Button(onClick = onSquads, modifier = Modifier.fillMaxWidth()) { Text("前往小队大厅") }
        }
        state.squads.forEach { team ->
            key(team.id) {
                val title = team.name
                RaidBanner(modifier = Modifier.clip(MaterialTheme.shapes.large).clickable(
                    enabled = !state.loading, role = Role.Button, onClickLabel = title
                ) { onOpen(team.id, false) }) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RaidPixelPortrait("boss", "副本首领")
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 3,
                                overflow = TextOverflow.Ellipsis)
                        }
                        AppIcon(AppSymbol.Arrow, tint = LocalContentColor.current)
                    }
                }
            }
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
    if (state.lobby?.phase in setOf("none", "completed") && !content.canCreate) {
        RaidWaitingCard("等待队长选择副本", refreshing = state.busy, refresh = model::refreshSelectedRaidLobby)
        return
    }
    RaidHeaderRow({
        val canOpen = content.openPreparation || (state.lobby?.runId != null && state.lobby.phase != "completed")
        Row(preparationLink(canOpen, !state.busy) { model.openRaidFromLobby(team.id) }
            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            AppBadge(content.title, symbol = AppSymbol.Shield)
            if (canOpen) AppIcon(AppSymbol.Arrow, tint = MaterialTheme.colorScheme.primary)
        }
    }) {
        AppRefreshButton("刷新队伍阶段", !state.busy, model::refreshSelectedRaidLobby, state.busy)
    }
    if (content.explanation.isNotEmpty() && (state.lobby?.phase != "active" || content.action == null))
        Text(content.explanation)
    content.action?.let { label -> Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
        onClick = { model.openRaidFromLobby(team.id) }) { Text(label) } }
    if (state.lobby?.canCancel == true) OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !state.busy,
        onClick = { model.askCancelRaidPreparation(true) }) {
        Text("取消本轮备战", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun preparationLink(canOpen: Boolean, enabled: Boolean, open: () -> Unit): Modifier =
    if (canOpen) Modifier.clip(MaterialTheme.shapes.large)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "进入副本", onClick = open)
    else Modifier

@Composable
fun CancelRaidPreparationDialog(state: SquadPanelState, model: HomeViewModel) {
    if (state.cancelPreparation == null) return
    RaidDialog(AppSymbol.Shield, "取消本轮备战？", "取消后，双方都需要重新确认备战。",
        "确认取消备战", model::confirmCancelRaidPreparation, { model.askCancelRaidPreparation(false) },
        dismissLabel = "保留备战", destructive = true)
}

@Composable
internal fun RaidWaitingCard(label: String, refreshing: Boolean = false, refresh: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = colors.surface) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(shape = androidx.compose.foundation.shape.CircleShape, color = colors.primaryContainer) {
                AppIcon(AppSymbol.Clock, modifier = Modifier.padding(13.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    repeat(3) { step ->
                        val reached = step == 0 || (step == 1 && refresh == null)
                        Surface(Modifier.weight(1f).height(5.dp), shape = MaterialTheme.shapes.small,
                            color = if (reached) colors.primary else colors.primaryContainer) {}
                    }
                }
            }
            if (refresh != null) AppRefreshButton("刷新队伍阶段", !refreshing, refresh, refreshing)
        }
    }
}
