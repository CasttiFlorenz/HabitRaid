package com.habitraid.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.SquadInfo

@Composable
fun SquadSettingsPanel(state: SquadPanelState, model: HomeViewModel) {
    BackHandler { model.closeSquads() }
    Text("小队资料", style = MaterialTheme.typography.titleLarge)
    Row {
        TextButton(enabled = !state.busy, onClick = model::closeSquads) { Text("返回首页") }
        TextButton(enabled = !state.busy, onClick = { model.loadSquads(state.page.page) }) { Text("刷新") }
    }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let { Text(it) }
    if (state.page.items.isEmpty() && !state.busy && state.message == null) Text("本页没有活跃小队")
    state.page.items.forEach { team ->
        key(team.id) {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(team.name, style = MaterialTheme.typography.titleMedium)
                    Text("${team.memberCount} / ${team.memberLimit} 人 · " +
                        if (team.visibility == "public") "公开" else "私密")
                    if (team.canEdit) {
                        SquadForm(team, state.busy, model::saveSquad)
                    } else {
                        Text(team.description.ifEmpty { "暂无简介" })
                    }
                    if (team.canDisband) {
                        TextButton(enabled = !state.busy, onClick = { model.askDisband(team.id) }) {
                            Text("解散小队", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
    if (state.page.page > 1 || state.page.hasMore) {
        Row {
            TextButton(enabled = !state.busy && state.page.page > 1,
                onClick = { model.loadSquads(state.page.page - 1) }) { Text("上一页") }
            TextButton(enabled = !state.busy && state.page.hasMore,
                onClick = { model.loadSquads(state.page.page + 1) }) { Text("下一页") }
        }
    }
    state.page.items.find { it.id == state.confirmId && it.canDisband }?.let { team ->
        AlertDialog(
            onDismissRequest = { model.askDisband(null) },
            title = { Text("解散「${team.name}」？") },
            text = { Text("所有成员将离队，邀请码立即失效。历史记录保留，解散后无法恢复。") },
            confirmButton = {
                TextButton(onClick = model::confirmDisband) {
                    Text("确认解散", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { model.askDisband(null) }) { Text("取消") } }
        )
    }
}

@Composable
private fun SquadForm(team: SquadInfo, busy: Boolean, save: (SquadInfo) -> Unit) {
    var name by remember(team) { mutableStateOf(team.name) }
    var description by remember(team) { mutableStateOf(team.description) }
    var limit by remember(team) { mutableStateOf(team.memberLimit.toString()) }
    var public by remember(team) { mutableStateOf(team.visibility == "public") }
    val changes = team.copy(name = name, description = description, memberLimit = limit.toIntOrNull() ?: 0,
        visibility = if (public) "public" else "private")
    OutlinedTextField(value = name, onValueChange = { name = it }, enabled = !busy, singleLine = true,
        label = { Text("名称（2–30 字）") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = description, onValueChange = { description = it }, enabled = !busy,
        label = { Text("简介（最多 300 字）") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = limit, onValueChange = { limit = it }, enabled = !busy, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        label = { Text("人数上限（${maxOf(2, team.memberCount)}–50）") }, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = public, onCheckedChange = { public = it }, enabled = !busy)
        Spacer(Modifier.width(8.dp))
        Text("向非成员公开小队资料")
    }
    Button(enabled = !busy && changes != team && changes.validSettings(), onClick = { save(changes) }) {
        Text("保存资料")
    }
}
