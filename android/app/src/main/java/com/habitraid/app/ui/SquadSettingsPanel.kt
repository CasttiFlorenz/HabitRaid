package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.SquadInfo

/** Raid entry keeps preparation and selection separate from squad administration. */
@Composable
fun RaidLobbyPanel(state: SquadPanelState, model: HomeViewModel, onCheckIns: () -> Unit = model::returnToCheckIns, onSquads: () -> Unit = { model.loadSquads() }) {
    BackHandler {
        when {
            state.busy || state.raid.busy -> Unit
            state.raid.battleTarget != null || state.raid.open || state.selected != null -> model.returnToRaidHome()
            else -> model.closeSquads()
        }
    }
    CancelRaidPreparationDialog(state, model)
    if (state.raid.battleTarget != null) { BattleEntryPanel(state, model, onCheckIns,model::returnToRaidHome); return }
    if (state.raid.open) {
        RaidPreparationPanel(state, model, onCheckIns,model::returnToRaidHome)
        return
    }
    val selected = state.selected
    if (selected != null) {
        TextButton(onClick = model::returnToRaidHome) { Text("返回我的副本") }
        SelectedRaidLobbyPanel(state, model)
        return
    }
    val home by model.raidHome.collectAsStateWithLifecycle()
    RaidHomePanel(home.copy(loading = home.loading || state.busy), model,
        onOpen = { id, createNew -> model.openRaidFromLobby(id, createNew) }, onSquads = onSquads)
}

@Composable
fun SquadSettingsPanel(state: SquadPanelState, model: HomeViewModel, onCheckIns: () -> Unit = model::returnToCheckIns) {
    var quickAction by rememberSaveable(state.selected?.id) { mutableStateOf<String?>(null) }
    BackHandler { when {
        state.busy || state.raid.busy -> Unit
        state.raid.battleTarget != null -> model.closeBattleEntry()
        state.raid.open -> model.closeRaidPreparation()
        state.selected != null -> model.closeSquadDetail()
        quickAction != null -> quickAction=null
        else -> model.closeSquads()
    } }
    CancelRaidPreparationDialog(state, model)
    if (state.raid.battleTarget != null) { BattleEntryPanel(state, model, onCheckIns); return }
    if (state.raid.open) {
        RaidPreparationPanel(state, model, onCheckIns)
        return
    }
    AppPageHeader("我的小队", onBack = {
        when {
            state.selected != null -> model.closeSquadDetail()
            quickAction != null -> quickAction = null
            else -> model.closeSquads()
        }
    }, backLabel = when {
        state.selected != null -> "返回大厅"
        quickAction != null -> "返回小队"
        else -> "返回首页"
    }, enabled = !state.busy) {
        AppRefreshButton("刷新", !state.busy, {
            if (state.selected != null) model.openSquad(state.selected.id) else model.loadSquads(state.page.page)
        }, state.busy)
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
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val actions: @Composable (Modifier) -> Unit = { size ->
            Button(enabled = !state.busy, modifier = size,
                onClick = { quickAction = if (quickAction == "create") null else "create" }) {
                Text("创建小队")
            }
            OutlinedButton(enabled = !state.busy, modifier = size,
                onClick = { quickAction = if (quickAction == "join") null else "join" }) {
                Text("邀请码加入")
            }
        }
        if (maxWidth < 275.dp || LocalDensity.current.fontScale > 1.15f)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { actions(Modifier.fillMaxWidth()) }
        else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            actions(Modifier.weight(1f))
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
                    AppBadge("${if (preview.visibility == "public") "公开" else "私密"}小队，${preview.memberCount}/${preview.memberLimit} 人")
                    if (preview.memberCount >= preview.memberLimit)
                        Text("小队已满", color = MaterialTheme.colorScheme.error)
                    Text("邀请码有效期至 ${beijingTime(preview.expiresAtUtc)}")
                    Button(enabled = !state.busy && preview.memberCount < preview.memberLimit,
                        onClick = model::joinSquad) { Text("确认加入") }
                    TextButton(onClick = { model.updateJoinCode("") }) { Text("取消预览") }
                }
            }
        }
    }
    if (state.page.items.isNotEmpty()) Text("已加入的小队", style = MaterialTheme.typography.titleLarge)
    if (quickAction == null && state.page.items.isEmpty() && !state.busy && state.message == null)
        AppEmptyState(AppSymbol.People,"组建你的冒险小队","创建小队，或通过邀请码与伙伴会合")
    state.page.items.forEach { team ->
        key(team.id) {
            OutlinedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RaidBanner {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppIcon(AppSymbol.People)
                            Text(team.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        }
                        Text("队长 ${state.leaderNames[team.id] ?: "待刷新"}")
                        Text("成员 ${team.memberCount}/${team.memberLimit}", style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlinedButton(enabled = !state.busy, modifier = Modifier.fillMaxWidth(),
                        onClick = { model.openSquad(team.id) }) { Text("管理成员与邀请") }
                    if (team.canEdit) AppDisclosure("小队设置"){SquadForm(team, state.busy, model::saveSquad)}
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
    var name by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableStateOf("2") }
    var public by rememberSaveable { mutableStateOf(false) }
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
    RaidBanner {
        Text(team.name, style = MaterialTheme.typography.headlineSmall)
        Text("${if (team.visibility == "public") "公开" else "私密"}小队，${team.memberCount}/${team.memberLimit} 人")
        if (team.description.isNotBlank()) Text(team.description)
    }
    SelectedRaidLobbyPanel(state, model, showHeader = false)
    AppSectionTitle("小队成员", symbol = AppSymbol.People)
    state.members.items.forEach { member ->
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(14.dp)) {
            Text(member.nickname?.ifBlank { null } ?: "未设置昵称",
                style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            AppBadge("${if (member.role == "Leader") "队长" else "成员"}${if (member.isMe) "（我）" else ""}",
                tone = if (member.role == "Leader") AppTone.Gold else AppTone.Muted)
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
        AppSectionTitle("邀请成员", symbol = AppSymbol.Mail)
        val invite = state.invitation
        if (invite?.status?.equals("active", ignoreCase = true) == true && !invite.code.isNullOrBlank()) {
            Text("邀请码：${invite.code}")
            Text("有效期至 ${beijingTime(invite.expiresAtUtc)}")
            Row {
                TextButton(onClick = { clipboard.setText(AnnotatedString(invite.code)) }) { Text("复制邀请码") }
                TextButton(enabled = !state.busy, onClick = model::revokeSquadInvitation) { Text("撤销邀请码") }
            }
        } else {
            Text("暂无有效邀请码")
        }
        Button(enabled = !state.busy, onClick = model::createSquadInvitation) { Text("生成邀请码") }
    }
    var editingTeam by rememberSaveable(team.id) { mutableStateOf(false) }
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
@OptIn(ExperimentalLayoutApi::class)
private fun RaidPreparationPanel(state: SquadPanelState, model: HomeViewModel, onCheckIns: () -> Unit, onBack: () -> Unit = model::closeRaidPreparation) {
    val team = state.selected ?: return
    val raid = state.raid
    LaunchedEffect(team.id, raid.saved?.preparationId, raid.saved?.version) {
        if (raid.saved != null && raid.readiness == null) model.refreshRaidReadiness()
    }
    AppSectionTitle("副本备战", symbol = AppSymbol.Flag, trailing = {
        Row {
            TextButton(enabled = !raid.busy, onClick = onBack) { Text("返回") }
            AppRefreshButton("刷新配置", !raid.busy, model::reloadRaidConfiguration,
                raid.operation == RaidPreparationOperation.Loading && raid.busy)
        }
    })
    AppBadge(team.name, tone = AppTone.Muted, symbol = AppSymbol.People)
    RaidPreparationFeedbackPanel(raid, team.myRole, model)
    if (raid.conflict && raid.saved != null) OutlinedButton(enabled = !raid.busy,
        modifier = Modifier.fillMaxWidth(),
        onClick = model::acknowledgeRaidConflict) { Text("已核对当前版本，继续编辑") }
    val editable = raid.canEdit(team.myRole)
    if (raid.readiness?.runId != null || "already_started" in raid.readiness?.blockers.orEmpty()) return
    if (raid.options.isEmpty() && !raid.busy) Text("暂无可用副本选项，请刷新")
    raid.options.forEach { option ->
        val selected = option.templateId == raid.templateId
        OutlinedCard(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(option.name, style = MaterialTheme.typography.titleLarge)
                Text("至少 ${option.minimumPlayers} 人，等级 ${option.minimumLevel}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("消耗（${if (option.costs.unit == "action_points") "行动点" else option.costs.unit}）：攻击 ${option.costs.attack}、防御 ${option.costs.defense}、支援 ${option.costs.support}、救援 ${option.costs.rescue}")
                val saved = raid.saved?.templateId == option.templateId
                if (selected || saved) AppBadge(
                    when {
                        saved && selected && raid.hasChanges(option) -> "修改未保存"
                        saved && selected -> "已保存"
                        selected -> "已选择"
                        else -> "上次已保存"
                    },
                    tone = if (selected && !raid.hasChanges(option)) AppTone.Success else AppTone.Muted,
                    symbol = if (selected && !raid.hasChanges(option)) AppSymbol.Check else null
                )
                if (!option.selectable) Text("暂不可选：${option.disabledReasons.joinToString { raidDisabledReasonLabel(it) }}",
                    color = MaterialTheme.colorScheme.error)
                if (team.myRole == "Leader" && !selected) OutlinedButton(
                    enabled = option.selectable && editable,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { model.selectRaidOption(option.templateId) }) {
                    Text("选择此副本")
                }
            }
        }
    }
    val option = raid.options.find { it.templateId == raid.templateId }
    if (option != null) {
        AppSectionTitle("备战配置", symbol = AppSymbol.Settings)
        Text("参战成员", style = MaterialTheme.typography.titleMedium)
        raid.roster.forEach { member ->
            val checked = member.membershipId in raid.participantIds
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(checked, enabled = editable, role = Role.Checkbox,
                    onValueChange = { model.setRaidParticipant(member.membershipId, it) }),
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = checked, onCheckedChange = null, enabled = editable)
                Spacer(Modifier.width(10.dp))
                Text(member.nickname?.ifBlank { null } ?: if (member.isMe) "我" else "未设置昵称")
            }
        }
        Text("目标", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            option.objectives.forEach { objective ->
                FilterChip(selected = raid.objective == objective, onClick = { model.setRaidObjective(objective) },
                    enabled = editable,
                    label = { Text(raidObjectiveLabel(objective)) })
            }
        }
        var durationInput by rememberSaveable(team.id, raid.templateId, raid.saved?.preparationId, raid.saved?.version) {
            mutableStateOf(raid.durationMinutes?.toString().orEmpty())
        }
        LaunchedEffect(raid.durationMinutes) {
            if (durationInput.toIntOrNull() != raid.durationMinutes)
                durationInput = raid.durationMinutes?.toString().orEmpty()
        }
        val duration = option.duration
        val minutes = durationInput.toIntOrNull()
        val invalidDuration = minutes == null || duration.step <= 0 ||
            minutes !in duration.minimum..duration.maximum || (minutes - duration.minimum) % duration.step != 0
        OutlinedTextField(durationInput, { value ->
            durationInput = value
            model.setRaidDuration(value.toIntOrNull())
        }, enabled = editable, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            label = { Text("时长（分钟）") },
            isError = invalidDuration && editable,
            supportingText = {
                val hint = if (duration.step <= 0) "时长规则无效，请刷新配置"
                else "${raidDurationLabel(duration.minimum)}至${raidDurationLabel(duration.maximum)}，每次增加 ${duration.step} 分钟"
                Text(if (minutes == null || invalidDuration) hint else "当前 ${raidDurationLabel(minutes)}。$hint")
            })
        Text("难度", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            option.difficulties.forEach { difficulty ->
                FilterChip(selected = raid.difficulty == difficulty, onClick = { model.setRaidDifficulty(difficulty) },
                    enabled = editable, label = { Text(raidDifficultyLabel(difficulty)) })
            }
        }
        if (team.myRole != "Leader") AppBadge("仅队长可修改配置", tone = AppTone.Muted)
        else if (raid.hasChanges(option) || raid.operation == RaidPreparationOperation.Saving) {
            Button(enabled = raid.canSave(team.myRole), modifier = Modifier.fillMaxWidth(),
                onClick = model::saveRaidPreparation) {
                Text(if (raid.operation == RaidPreparationOperation.Saving) "保存中" else "保存副本配置")
            }
            if (!raid.busy && !invalidDuration) raidSaveDisabledReason(raid, team.myRole)?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    RaidRiskPreviewPanel(raid, model, onCheckIns)
    if (state.lobby?.canCancel == true) TextButton(enabled = !raid.busy && !state.busy,
        onClick = { model.askCancelRaidPreparation(true) }) {
        Text("取消本轮备战", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun BattleEntryPanel(state: SquadPanelState, model: HomeViewModel, onCheckIns: () -> Unit, onBack: () -> Unit = model::closeBattleEntry) {
    val target = state.raid.battleTarget ?: return
    val live by model.battle.collectAsStateWithLifecycle()
    val battle = live.takeIf { it.target?.runId == target.runId && it.target.squadId == target.squadId }
    if (battle != null) { RaidBattleSnapshotPanel(battle, model, onCheckIns, onBack); return }
    RaidHeaderRow({
        Text(when (target.phase) { "settling" -> "正在结算"; "completed" -> "场次结算"; else -> "副本进行中" },
            style = MaterialTheme.typography.headlineMedium)
    }) {
        AppRefreshButton("刷新战况", !state.busy, { model.openRaidFromLobby(target.squadId) }, state.busy)
    }
    if (state.raid.saved != null) RaidPreparationFeedbackPanel(state.raid, state.selected?.myRole, model)
    Text("场次编号：${target.runId}")
    state.runOverview?.let { run ->
        Text(run.bossName, style = MaterialTheme.typography.titleLarge)
        Text("Boss 生命 ${run.bossHp} / ${run.bossMaxHp}")
        Text("截止时间：${beijingTime(run.endsAt)}")
        if (target.phase == "settling") Text("正在处理本场结算，请稍后刷新；不会创建第二场。")
        if (target.phase == "completed") Text("本场已结算${run.endReason?.let { "（$it）" }.orEmpty()}。可回小队查看下一场安排。")
    }
    state.message?.let { Text(it) }
    Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(), onClick = onCheckIns) { Text("返回首页打卡") }
    TextButton(onClick = onBack) { Text("返回") }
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
    var name by rememberSaveable(team.id,team.version) { mutableStateOf(team.name) }
    var description by rememberSaveable(team.id,team.version) { mutableStateOf(team.description) }
    var limit by rememberSaveable(team.id,team.version) { mutableStateOf(team.memberLimit.toString()) }
    var public by rememberSaveable(team.id,team.version) { mutableStateOf(team.visibility == "public") }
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
