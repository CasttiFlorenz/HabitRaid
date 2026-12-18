package com.habitraid.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.SquadInfo

/** Raid entry keeps preparation and selection separate from squad administration. */
@Composable
fun RaidLobbyPanel(state: SquadPanelState, model: HomeViewModel) {
    BackHandler {
        when {
            state.raid.battleTarget != null -> model.closeBattleEntry()
            state.raid.open -> model.closeRaidPreparation()
            state.selected != null -> model.closeSquadDetail()
            else -> model.closeSquads()
        }
    }
    state.raid.battleTarget?.let { BattleEntryPanel(it, model); return }
    if (state.raid.open) {
        RaidPreparationPanel(state, model)
        return
    }
    val selected = state.selected
    if (selected != null) {
        Text("副本备战", style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = model::closeSquadDetail) { Text("返回副本列表") }
        Text(selected.name, style = MaterialTheme.typography.titleLarge)
        Text("队伍 ${selected.memberCount}/${selected.memberLimit} 人")
        Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
            onClick = model::openRaidPreparation) { Text("选择副本与配置") }
        return
    }
    Text("团队副本", style = MaterialTheme.typography.headlineMedium)
    Text("选择一支小队，查看可用副本和备战配置",
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton(enabled = !state.busy, onClick = { model.loadSquads(state.page.page) }) { Text("刷新副本入口") }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let { Text(it) }
    if (state.page.items.isEmpty() && !state.busy)
        Text("还没有可用于副本的小队，请先到「小队」创建或加入。")
    state.page.items.forEach { team ->
        OutlinedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(team.name, style = MaterialTheme.typography.titleLarge)
                Text("${team.memberCount}/${team.memberLimit} 人 · ${if (team.myRole == "Leader") "我是队长" else "我是成员"}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
                    onClick = { model.openSquadRaid(team.id) }) { Text("查看副本与备战") }
            }
        }
    }
    if (state.page.page > 1 || state.page.hasMore) Row {
        TextButton(enabled = !state.busy && state.page.page > 1,
            onClick = { model.loadSquads(state.page.page - 1) }) { Text("上一页") }
        TextButton(enabled = !state.busy && state.page.hasMore,
            onClick = { model.loadSquads(state.page.page + 1) }) { Text("下一页") }
    }
}

@Composable
fun SquadSettingsPanel(state: SquadPanelState, model: HomeViewModel) {
    BackHandler { when {
        state.raid.battleTarget != null -> model.closeBattleEntry()
        state.raid.open -> model.closeRaidPreparation()
        state.selected != null -> model.closeSquadDetail()
        else -> model.closeSquads()
    } }
    state.raid.battleTarget?.let { BattleEntryPanel(it, model); return }
    if (state.raid.open) {
        RaidPreparationPanel(state, model)
        return
    }
    Text("我的小队", style = MaterialTheme.typography.headlineMedium)
    Row {
        TextButton(enabled = !state.busy, onClick = { if (state.selected != null) model.closeSquadDetail() else model.closeSquads() }) {
            Text(if (state.selected != null) "返回大厅" else "返回首页")
        }
        TextButton(enabled = !state.busy, onClick = { if (state.selected != null) model.openSquad(state.selected.id) else model.loadSquads(state.page.page) }) { Text("刷新") }
    }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let { Text(it) }
    if (state.selected != null) {
        SquadDetail(state, model)
        state.memberAction?.let { action ->
            AlertDialog(onDismissRequest = { model.askSquadMemberAction(null) },
                title = { Text(when (action.type) {
                    "leave" -> "确认退出小队？"
                    "remove" -> "确认移除${action.label}？"
                    else -> "确认转让队长给${action.label}？"
                }) },
                text = { Text(when (action.type) {
                    "leave" -> "退出后将失去该小队的成员权限。"
                    "remove" -> "该成员将失去小队权限。"
                    else -> "转让后你将成为普通成员，队长管理权限会交给对方。"
                }) },
                confirmButton = { TextButton(onClick = model::confirmSquadMemberAction) { Text("确认") } },
                dismissButton = { TextButton(onClick = { model.askSquadMemberAction(null) }) { Text("取消") } })
        }
        SquadDisbandDialog(state, model)
        return
    }
    var quickAction by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(enabled = !state.busy, modifier = Modifier.weight(1f),
            onClick = { quickAction = if (quickAction == "create") null else "create" }) {
            Text("创建小队")
        }
        OutlinedButton(enabled = !state.busy, modifier = Modifier.weight(1f),
            onClick = { quickAction = if (quickAction == "join") null else "join" }) {
            Text("邀请码加入")
        }
    }
    if (quickAction == "create") {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("创建小队", style = MaterialTheme.typography.titleMedium)
                CreateSquadForm(state.busy, model::createSquad)
            }
        }
    }
    if (quickAction == "join") {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("加入小队", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(value = state.joinCode, onValueChange = model::updateJoinCode,
                    enabled = !state.busy, singleLine = true, label = { Text("邀请码") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                Button(enabled = !state.busy && state.joinCode.isNotBlank(),
                    onClick = model::previewSquadInvitation) { Text("预览小队") }
                state.preview?.let { preview ->
                    Text(preview.name, style = MaterialTheme.typography.titleMedium)
                    Text(preview.description.ifEmpty { "暂无简介" })
                    Text("${preview.memberCount}/${preview.memberLimit} 人 · ${if (preview.visibility == "public") "公开" else "私密"}")
                    Text("邀请码有效期至 ${preview.expiresAtUtc}")
                    Button(enabled = !state.busy && preview.memberCount < preview.memberLimit,
                        onClick = model::joinSquad) { Text("确认加入") }
                    TextButton(onClick = { model.updateJoinCode("") }) { Text("取消预览") }
                }
            }
        }
    }
    Text("已加入的小队", style = MaterialTheme.typography.titleLarge)
    if (state.page.items.isEmpty() && !state.busy)
        Text("尚未加入小队。可以创建小队，或使用邀请码加入。")
    state.page.items.forEach { team ->
        key(team.id) {
            OutlinedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(color = MaterialTheme.colorScheme.primary,
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("SQUAD", color = MaterialTheme.colorScheme.onPrimary,
                                style = MaterialTheme.typography.bodyMedium)
                            Text(team.name, color = MaterialTheme.colorScheme.onPrimary,
                                style = MaterialTheme.typography.titleLarge)
                            Text("队长 ${state.leaderNames[team.id] ?: "待刷新"} · 成员 ${team.memberCount}/${team.memberLimit}",
                                color = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                    OutlinedButton(enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
                        onClick = { model.openSquad(team.id) }) { Text("管理成员与邀请") }
                    if (team.canEdit) SquadForm(team, state.busy, model::saveSquad)
                    else Text(team.description.ifEmpty { "暂无简介" })
                    if (team.canDisband) TextButton(enabled = !state.busy,
                        onClick = { model.askDisband(team.id) }) {
                        Text("解散小队", color = MaterialTheme.colorScheme.error)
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
    SquadDisbandDialog(state, model)
}

@Composable
private fun SquadDisbandDialog(state: SquadPanelState, model: HomeViewModel) {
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
private fun CreateSquadForm(busy: Boolean, create: (SquadCreationInput) -> Unit) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf("2") }
    var public by remember { mutableStateOf(false) }
    OutlinedTextField(name, { name = it }, label = { Text("队名（2–30 字）") },
        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(description, { description = it }, label = { Text("简介（最多 300 字）") },
        enabled = !busy, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(limit, { limit = it }, label = { Text("人数上限（2–50）") },
        enabled = !busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = public, onCheckedChange = { public = it }, enabled = !busy)
        Spacer(Modifier.width(8.dp))
        Text("公开小队资料")
    }
    val input = SquadCreationInput(name.trim(), description.trim(), if (public) "public" else "private", limit.toIntOrNull() ?: 0)
    Button(enabled = !busy && input.valid(), onClick = { create(input) }) { Text("确认创建") }
}

@Composable
private fun SquadDetail(state: SquadPanelState, model: HomeViewModel) {
    val team = state.selected ?: return
    val clipboard = LocalClipboardManager.current
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primary) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("我的小队", color = MaterialTheme.colorScheme.onPrimary)
            Text(team.name, style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onPrimary)
            Text("${team.memberCount}/${team.memberLimit} 人 · ${if (team.visibility == "public") "公开" else "私密"}",
                color = MaterialTheme.colorScheme.onPrimary)
            Text(team.description.ifEmpty { "暂无简介" }, color = MaterialTheme.colorScheme.onPrimary)
        }
    }
    Text("小队成员", style = MaterialTheme.typography.titleLarge)
    state.members.items.forEach { member ->
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(14.dp)) {
            Text(member.nickname?.ifBlank { null } ?: "未设置昵称",
                style = MaterialTheme.typography.titleMedium)
            Text("${if (member.role == "Leader") "队长" else "成员"}${if (member.isMe) " · 我" else ""}",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (team.myRole == "Leader" && !member.isMe && member.role == "Member") Row {
                TextButton(enabled = !state.busy, onClick = { model.askSquadMemberAction("transfer", member) }) { Text("转让队长") }
                TextButton(enabled = !state.busy, onClick = { model.askSquadMemberAction("remove", member) }) {
                    Text("移除成员", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        }
    }
    if (state.members.page > 1 || state.members.hasMore) Row {
        TextButton(enabled = !state.busy && state.members.page > 1,
            onClick = { model.loadSquadMembers(state.members.page - 1) }) { Text("上一页成员") }
        TextButton(enabled = !state.busy && state.members.hasMore,
            onClick = { model.loadSquadMembers(state.members.page + 1) }) { Text("下一页成员") }
    }
    if (team.myRole == "Leader") {
        Text("邀请成员", style = MaterialTheme.typography.titleMedium)
        val invite = state.invitation
        if (invite?.status?.equals("active", ignoreCase = true) == true && !invite.code.isNullOrBlank()) {
            Text("邀请码：${invite.code}")
            Text("有效期至 ${invite.expiresAtUtc.orEmpty()}")
            Row {
                TextButton(onClick = { clipboard.setText(AnnotatedString(invite.code)) }) { Text("复制邀请码") }
                TextButton(enabled = !state.busy, onClick = model::revokeSquadInvitation) { Text("撤销邀请码") }
            }
        } else {
            Text("暂无有效邀请码")
        }
        Button(enabled = !state.busy, onClick = model::createSquadInvitation) { Text("生成邀请码") }
    }
    var editingTeam by remember(team.id) { mutableStateOf(false) }
    if (team.canEdit) {
        TextButton(onClick = { editingTeam = !editingTeam }) {
            Text(if (editingTeam) "收起小队设置" else "编辑小队资料")
        }
        if (editingTeam) SquadForm(team, state.busy, model::saveSquad)
    }
    if (team.myRole == "Member") {
        Text("离开小队", style = MaterialTheme.typography.titleMedium)
        state.members.items.firstOrNull { it.isMe }?.let { me ->
            TextButton(enabled = !state.busy, onClick = { model.askSquadMemberAction("leave", me) }) { Text("退出小队") }
        }
    }
    if (team.canDisband) {
        TextButton(enabled = !state.busy, onClick = { model.askDisband(team.id) }) {
            Text("解散小队", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun RaidPreparationPanel(state: SquadPanelState, model: HomeViewModel) {
    val team = state.selected ?: return
    val raid = state.raid
    LaunchedEffect(team.id, raid.saved?.preparationId, raid.saved?.version) {
        if (raid.saved != null && raid.readiness == null) model.refreshRaidReadiness()
    }
    Text("选择副本", style = MaterialTheme.typography.headlineMedium)
    Text(team.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row {
        TextButton(enabled = !raid.busy, onClick = model::closeRaidPreparation) { Text("返回小队") }
        TextButton(enabled = !raid.busy, onClick = model::openRaidPreparation) { Text("刷新服务器配置") }
    }
    if (raid.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (raid.starting) Text("正在启动并核对当前场次，请稍候")
    raid.message?.let { Text(it, color = if (raid.conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) }
    if (raid.conflict && raid.saved != null) OutlinedButton(enabled = !raid.busy,
        onClick = model::acknowledgeRaidConflict) { Text("已核对当前版本，继续编辑") }
    raid.saved?.let { saved ->
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.primaryContainer) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("当前备战配置", style = MaterialTheme.typography.titleMedium)
                Text("已确认 ${saved.readyCount} 人 · 版本 ${saved.version}")
                Text("${raidObjectiveLabel(saved.objective)} · ${saved.durationMinutes} 分钟 · ${raidDifficultyLabel(saved.difficulty)}")
            }
        }
    }
    raid.readiness?.let { readiness ->
        val me = raid.roster.firstOrNull { it.isMe }?.membershipId
        val choice = readiness.preparation.members.firstOrNull { it.membershipId == me }?.participating
        Text(when (choice) { true -> "本人已确认参战"; false -> "本人已取消参战"; null -> "本人尚未确认参战" })
        Row {
            Button(enabled = !raid.busy && readiness.canChoose && choice != true,
                onClick = { model.chooseRaidParticipation(true) }) { Text("确认参战") }
            TextButton(enabled = !raid.busy && readiness.canChoose && choice != false,
                onClick = { model.chooseRaidParticipation(false) }) { Text("取消参战") }
        }
    }
    if (raid.saved != null && raid.readiness == null) Text("准备状态待刷新确认")
    TextButton(enabled = !raid.busy && raid.saved != null,
        onClick = model::refreshRaidReadiness) { Text(if (raid.startUncertain) "查询当前场次" else "刷新准备状态") }
    if (raid.startUncertain) Text("启动结果未知，请先查询当前场次，再决定后续操作。",
        color = MaterialTheme.colorScheme.error)
    if (raid.readiness?.runId != null) Button(enabled = !raid.busy, onClick = model::enterCurrentRaid,
        modifier = Modifier.fillMaxWidth()) { Text("进入当前场次") }
    else if (team.myRole == "Leader" && raid.saved != null) {
        val selected = raid.options.find { it.templateId == raid.templateId }
        val dirty = selected?.let { raid.hasChanges(it) } == true
        Button(enabled = !raid.busy && !raid.startUncertain && !dirty && raid.readiness?.canStart == true,
            modifier = Modifier.fillMaxWidth(), onClick = model::startRaid) { Text("启动副本") }
        if (dirty) Text("请先保存配置，并让成员确认新版本后再启动。")
        else if (raid.readiness?.canStart == false) Text("尚不能启动：${raid.readiness.blockers.joinToString { blocker ->
            when (blocker) {
                "pending_confirmation" -> "仍有成员未确认"
                "insufficient_players" -> "确认人数不足"
                "insufficient_level" -> "成员等级不足"
                "raid_template_unavailable" -> "副本配置不可用"
                "already_started" -> "场次已启动，本人无参战入口"
                else -> blocker
            }
        }}")
    }
    if (raid.options.isEmpty() && !raid.busy) Text("暂无可用副本选项，请刷新")
    raid.options.forEach { option ->
        val selected = option.templateId == raid.templateId
        OutlinedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(option.name, style = MaterialTheme.typography.titleLarge)
                Text("至少 ${option.minimumPlayers} 人 · 等级 ${option.minimumLevel}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("消耗（${if (option.costs.unit == "action_points") "行动点" else option.costs.unit}）：攻击 ${option.costs.attack}、防御 ${option.costs.defense}、支援 ${option.costs.support}、救援 ${option.costs.rescue}")
                Text("时长 ${option.duration.minimum}–${option.duration.maximum} 分钟 · 模板 v${option.templateVersion}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (selected) Text("已选择", color = MaterialTheme.colorScheme.primary)
                if (raid.saved?.templateId == option.templateId) Text("当前已保存的副本")
                if (!option.selectable) Text("暂不可选：${option.disabledReasons.joinToString { raidDisabledReasonLabel(it) }}",
                    color = MaterialTheme.colorScheme.error)
                if (team.myRole == "Leader") OutlinedButton(
                    enabled = option.selectable && !raid.busy && !selected,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { model.selectRaidOption(option.templateId) }) {
                    Text(if (selected) "已选择" else "选择此副本")
                }
            }
        }
    }
    val option = raid.options.find { it.templateId == raid.templateId }
    if (option != null) {
        Text("备战配置", style = MaterialTheme.typography.titleLarge)
        Text("参战成员", style = MaterialTheme.typography.titleMedium)
        raid.roster.forEach { member ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = member.membershipId in raid.participantIds,
                    onCheckedChange = { model.setRaidParticipant(member.membershipId, it) },
                    enabled = team.myRole == "Leader" && !raid.busy)
                Text(member.nickname?.ifBlank { null } ?: if (member.isMe) "我" else "未设置昵称")
            }
        }
        Text("目标", style = MaterialTheme.typography.titleMedium)
        option.objectives.forEach { objective ->
            FilterChip(selected = raid.objective == objective, onClick = { model.setRaidObjective(objective) },
                enabled = team.myRole == "Leader" && !raid.busy,
                label = { Text(raidObjectiveLabel(objective)) })
        }
        var durationInput by remember(raid.templateId, raid.saved?.version) { mutableStateOf(raid.durationMinutes?.toString().orEmpty()) }
        OutlinedTextField(durationInput, { value ->
            durationInput = value
            model.setRaidDuration(value.toIntOrNull())
        }, enabled = team.myRole == "Leader" && !raid.busy, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            label = { Text("时长（分钟）") },
            supportingText = { Text("${option.duration.minimum}–${option.duration.maximum}，每次增加 ${option.duration.step} 分钟") })
        Text("难度", style = MaterialTheme.typography.titleMedium)
        option.difficulties.forEach { difficulty ->
            FilterChip(selected = raid.difficulty == difficulty, onClick = { model.setRaidDifficulty(difficulty) },
                enabled = team.myRole == "Leader" && !raid.busy, label = { Text(raidDifficultyLabel(difficulty)) })
        }
        Text("本次选择：${option.name} · ${raid.objective?.let(::raidObjectiveLabel) ?: "未选目标"} · ${raid.durationMinutes?.let { "$it 分钟" } ?: "未选时长"} · ${raid.difficulty?.let(::raidDifficultyLabel) ?: "未选难度"}")
        if (raid.participantIds.size < option.minimumPlayers) Text(
            "至少需要 ${option.minimumPlayers} 名参战成员，当前已选 ${raid.participantIds.size} 人",
            color = MaterialTheme.colorScheme.error)
        if (team.myRole == "Leader") Button(enabled = raid.canSave(team.myRole),
            modifier = Modifier.fillMaxWidth(), onClick = model::saveRaidPreparation) {
            Text(if (raid.busy) "保存中" else "保存副本配置")
        }
        else Text("仅队长可以保存。当前配置可供查看。")
    }
}

@Composable
private fun BattleEntryPanel(target: BattleTarget, model: HomeViewModel) {
    Text("副本场次", style = MaterialTheme.typography.headlineMedium)
    Text("Habits守护者", style = MaterialTheme.typography.titleLarge)
    Text("场次编号：${target.runId}")
    TextButton(onClick = model::closeBattleEntry) { Text("返回备战") }
}

internal fun raidObjectiveLabel(value: String): String = when (value) {
    "defeat-boss" -> "击败 Boss"
    else -> value
}

internal fun raidDifficultyLabel(value: String): String = when (value) {
    "normal" -> "普通"
    "hard" -> "困难"
    else -> value
}

internal fun raidDisabledReasonLabel(value: String): String = when (value) {
    "insufficient_players" -> "人数不足"
    "insufficient_level" -> "等级不足"
    "insufficient_action_points" -> "行动点不足"
    else -> value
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
