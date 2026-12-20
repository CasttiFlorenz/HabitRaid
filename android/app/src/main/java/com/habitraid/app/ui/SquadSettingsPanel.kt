package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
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
            state.raid.configuring -> model.closeRaidConfiguration()
            state.raid.battleTarget != null || state.raid.open || state.selected != null -> model.returnToRaidHome()
            else -> model.closeSquads()
        }
    }
    CancelRaidPreparationDialog(state, model)
    if (state.raid.battleTarget != null) { BattleEntryPanel(state, model, model::returnToRaidHome); return }
    if (state.raid.open) {
        RaidPreparationPanel(state, model, onCheckIns,model::returnToRaidHome)
        return
    }
    val selected = state.selected
    if (selected != null) {
        AppPageHeader("副本备战", model::returnToRaidHome, "返回我的副本")
        state.message?.let { Text(it) }
        SelectedRaidLobbyPanel(state, model, showHeader = false)
        return
    }
    val home by model.raidHome.collectAsStateWithLifecycle()
    RaidHomePanel(home.copy(loading = home.loading || state.busy), model,
        onOpen = { id, createNew -> model.openRaidFromLobby(id, createNew) }, onSquads = onSquads)
}

@Composable
fun SquadSettingsPanel(state: SquadPanelState, model: HomeViewModel) {
    var quickAction by rememberSaveable(state.selected?.id) { mutableStateOf<String?>(null) }
    BackHandler { when {
        state.busy -> Unit
        state.selected != null -> model.closeSquadDetail()
        quickAction != null -> quickAction=null
        else -> model.closeSquads()
    } }
    val title = state.selected?.name
    AppPageHeader(title ?: "我的小队", onBack = {
        when {
            state.selected != null -> model.closeSquadDetail()
            quickAction != null -> quickAction = null
            else -> model.closeSquads()
        }
    }, backLabel = when {
        state.selected != null || quickAction != null -> "返回小队"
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
            RaidDialog(AppSymbol.People,
                title = when (action.type) {
                    "leave" -> "确认退出小队？"
                    "remove" -> "确认移除${action.label}？"
                    else -> "确认转让队长给${action.label}？"
                },
                message = when (action.type) {
                    "leave" -> "退出后将失去该小队的成员权限。"
                    "remove" -> "该成员将失去小队权限。"
                    else -> "转让后你将成为普通成员，队长管理权限会交给对方。"
                },
                confirmLabel = "确认", onConfirm = model::confirmSquadMemberAction,
                onDismiss = { model.askSquadMemberAction(null) }, destructive = action.type != "transfer")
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
                    AppBadge("成员 ${preview.memberCount}/${preview.memberLimit}", symbol = AppSymbol.People)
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
    if (quickAction == null && state.page.items.isEmpty() && !state.busy && state.message == null)
        AppEmptyState(AppSymbol.People,"组建你的冒险小队","创建小队，或通过邀请码与伙伴会合")
    state.page.items.forEach { team ->
        key(team.id) {
            RaidBanner(Modifier.clip(MaterialTheme.shapes.large).clickable(
                enabled = !state.busy, role = Role.Button, onClickLabel = "查看小队",
                onClick = { model.openSquad(team.id) }
            )) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppIcon(AppSymbol.People, size = 28.dp)
                    Text(team.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                Text("队长 ${state.leaderNames[team.id] ?: "待刷新"}")
                Text("成员 ${team.memberCount}/${team.memberLimit}", style = MaterialTheme.typography.bodyMedium)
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
    state.disbandTarget(state.confirmId)?.let { team ->
        RaidDialog(AppSymbol.People, "解散「${team.name}」？",
            "所有成员将离队，邀请码立即失效。历史记录保留，解散后无法恢复。",
            "确认解散", model::confirmDisband, { model.askDisband(null) }, destructive = true)
    }
}

@Composable
private fun CreateSquadForm(busy: Boolean, create: (SquadCreationInput) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var limit by rememberSaveable { mutableStateOf("2") }
    OutlinedTextField(name, { name = it }, label = { Text("队名（2–30 字）") },
        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(description, { description = it }, label = { Text("简介（最多 300 字）") },
        enabled = !busy, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(limit, { limit = it }, label = { Text("人数上限（2–50）") },
        enabled = !busy, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth())
    val input = SquadCreationInput(name.trim(), description.trim(), limit.toIntOrNull() ?: 0)
    Button(enabled = !busy && input.valid(), onClick = { create(input) }) { Text("确认创建") }
}

@Composable
private fun SquadDetail(state: SquadPanelState, model: HomeViewModel) {
    val team = state.selected ?: return
    val clipboard = LocalClipboardManager.current
    val leader = team.myRole == "Leader"
    if (leader && team.canEdit) {
        AppSectionTitle("小队资料", symbol = AppSymbol.Settings)
        HabitGroup {
            SquadForm(team, state.busy, model::saveSquad)
        }
    } else if (team.description.isNotBlank()) {
        HabitGroup { Text(team.description) }
    }
    AppSectionTitle("小队成员", symbol = AppSymbol.People, trailing = {
        AppBadge("${team.memberCount}/${team.memberLimit}")
    })
    state.members.items.forEach { member ->
        HabitGroup {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ProfileAvatar(member.avatar, member.nickname, Modifier.size(64.dp), member.frame)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(member.nickname?.ifBlank { null } ?: "未设置昵称",
                        style = MaterialTheme.typography.titleMedium)
                    AppBadge("${if (member.role == "Leader") "队长" else "成员"}${if (member.isMe) "（我）" else ""}",
                        tone = if (member.role == "Leader") AppTone.Gold else AppTone.Muted)
                }
            }
            if (leader && !member.isMe && member.role == "Member") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(modifier = Modifier.weight(1f), enabled = !state.busy,
                        onClick = { model.askSquadMemberAction("transfer", member) }) { Text("转让队长") }
                    OutlinedButton(modifier = Modifier.weight(1f), enabled = !state.busy,
                        onClick = { model.askSquadMemberAction("remove", member) }) {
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
    if (leader) {
        HabitGroup {
            AppSectionTitle("邀请成员", symbol = AppSymbol.Mail)
            val invite = state.invitation
            val code = invite?.code?.takeIf { it.isNotBlank() && invite.status.equals("active", true) }
            if (code != null) {
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("邀请码", style = MaterialTheme.typography.labelLarge)
                        Text(code, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                        Text("有效期至 ${beijingTime(invite.expiresAtUtc)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(modifier = Modifier.weight(1f), onClick = { clipboard.setText(AnnotatedString(code)) }) {
                        Text("复制邀请码")
                    }
                    OutlinedButton(modifier = Modifier.weight(1f), enabled = !state.busy,
                        onClick = model::revokeSquadInvitation) { Text("撤销邀请码") }
                }
            } else Button(modifier = Modifier.fillMaxWidth(), enabled = !state.busy,
                onClick = model::createSquadInvitation) {
                AppIcon(AppSymbol.Plus, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("生成邀请码")
            }
        }
    }
    if (leader && team.canDisband) {
        Button(modifier = Modifier.fillMaxWidth(), enabled = !state.busy,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer),
            onClick = { model.askDisband(team.id) }) { Text("解散小队") }
    } else if (team.myRole == "Member") {
        state.members.items.firstOrNull { it.isMe }?.let { me ->
            OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !state.busy,
                onClick = { model.askSquadMemberAction("leave", me) }) {
                Text("退出小队", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun RaidPreparationPanel(state: SquadPanelState, model: HomeViewModel, onCheckIns: () -> Unit, onBack: () -> Unit = model::closeRaidPreparation) {
    val team = state.selected ?: return
    val raid = state.raid
    val configuring = raid.configuring
    val ready = raid.saved != null && !configuring
    AppPageHeader(when {
        ready -> "成员准备"
        configuring -> "副本配置"
        else -> "选择副本"
    }, onBack = { if (configuring) model.closeRaidConfiguration() else onBack() },
        backLabel = if (configuring) "返回" else "返回我的副本", enabled = !raid.busy) {
        if (!configuring) AppRefreshButton(if (ready) "刷新准备状态" else "刷新副本",
            !raid.busy, { if (ready) model.refreshRaidReadiness() else model.reloadRaidConfiguration() }, raid.busy)
    }
    if (ready) {
        LaunchedEffect(team.id, raid.saved?.preparationId, raid.saved?.version) {
            if (!raid.busy && raid.readiness == null) model.refreshRaidReadiness()
        }
        RaidPreparationFeedbackPanel(raid, team.myRole, model)
        if (raid.readiness?.runId != null || "already_started" in raid.readiness?.blockers.orEmpty()) return
        if (raid.conflict) OutlinedButton(enabled = !raid.busy, modifier = Modifier.fillMaxWidth(),
            onClick = model::acknowledgeRaidConflict) { Text("已核对，继续编辑") }
        else if (raid.canEdit(team.myRole)) {
            val id = raid.templateId ?: raid.options.firstOrNull()?.templateId
            if (id != null) OutlinedButton(modifier = Modifier.fillMaxWidth(),
                onClick = { model.openRaidConfiguration(id) }) { Text("修改副本配置") }
        }
        if (raid.readiness?.preview != null) RaidRiskPreviewPanel(raid, model, onCheckIns)
        if (state.lobby?.canCancel == true) TextButton(enabled = !raid.busy && !state.busy,
            onClick = { model.askCancelRaidPreparation(true) }) {
            Text("取消本轮备战", color = MaterialTheme.colorScheme.error)
        }
        return
    }
    if (raid.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    raid.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (!configuring) {
        raid.options.forEachIndexed { index, option ->
            RaidSelectionCard(index + 1, option.name, raid.canEdit(team.myRole)) {
                model.openRaidConfiguration(option.templateId)
            }
        }
        if (!raid.busy) {
            if (raid.options.isEmpty()) Text("暂无可用副本，请刷新")
            else Text("敬请期待后续副本", Modifier.fillMaxWidth().padding(vertical = 12.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val option = raid.options.firstOrNull { it.templateId == raid.templateId } ?: return
    val editable = raid.canEdit(team.myRole) && option.selectable
    RaidBanner {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            RaidPixelPortrait("boss", "副本首领")
            Text(option.name, style = MaterialTheme.typography.titleLarge)
        }
    }
    AppSectionTitle("副本等级", symbol = AppSymbol.Trophy)
    HabitGroup {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            option.difficulties.forEach { difficulty ->
                FilterChip(selected = raid.difficulty == difficulty,
                    onClick = { model.setRaidDifficulty(difficulty) }, enabled = !raid.busy,
                    label = { Text(raidDifficultyLabel(difficulty)) })
            }
        }
        option.stats[raid.difficulty.orEmpty()]?.let { stats ->
            val hp = stats.bossMaxHp + stats.hpPerExtraPlayer *
                (raid.participantIds.size - option.minimumPlayers).coerceAtLeast(0)
            RaidStatGrid("首领生命" to hp, "防御" to stats.bossDefense, "胜利经验" to stats.victoryExperience)
            Text("获胜且贡献大于 0 的成员获得经验", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    AppSectionTitle("副本规则", symbol = AppSymbol.Shield)
    HabitGroup {
        Text("至少 ${option.minimumPlayers} 人，角色等级 ${option.minimumLevel} 级以上")
        if (option.objectives.size == 1) Text("目标  ${raidObjectiveLabel(option.objectives.first())}")
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            option.objectives.forEach { objective ->
                FilterChip(selected = raid.objective == objective, onClick = { model.setRaidObjective(objective) },
                    enabled = editable, label = { Text(raidObjectiveLabel(objective)) })
            }
        }
        Text("行动点消耗", style = MaterialTheme.typography.titleSmall)
        with(option.costs) {
            RaidStatGrid("攻击" to attack, "防御" to defense, "支援" to support, "救援" to rescue)
        }
        RaidNightRules()
    }
    if (!option.selectable) {
        AppBadge(option.disabledReasons.joinToString("，") { raidDisabledReasonLabel(it) }.ifBlank { "暂不可选" },
            tone = AppTone.Muted)
        return
    }
    AppSectionTitle("副本时长", symbol = AppSymbol.Clock)
    val duration = option.duration
    if (duration.step > 0) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (value in duration.minimum..duration.maximum step duration.step) {
            FilterChip(selected = raid.durationMinutes == value, enabled = editable,
                onClick = { model.setRaidDuration(value) }, label = { Text(raidDurationLabel(value)) })
        }
    }
    AppSectionTitle("参战成员", symbol = AppSymbol.People)
    HabitGroup {
        raid.roster.forEach { member ->
            val checked = member.membershipId in raid.participantIds
            val selectable = editable && (!member.isMe || !checked)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(checked, enabled = selectable, role = Role.Checkbox,
                    onValueChange = { model.setRaidParticipant(member.membershipId, it) }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ProfileAvatar(member.avatar, member.nickname, Modifier.size(44.dp), member.frame)
                Text(member.nickname?.ifBlank { null } ?: "未设置昵称", Modifier.weight(1f))
                if (member.isMe) AppBadge("我")
                Checkbox(checked = checked, onCheckedChange = null, enabled = selectable)
            }
        }
    }
    val includesSelf = raid.roster.any { it.isMe && it.membershipId in raid.participantIds }
    Button(enabled = includesSelf && raid.canSave(team.myRole), modifier = Modifier.fillMaxWidth(),
        onClick = { model.saveRaidPreparation() }) {
        Text(if (raid.busy) "保存中" else "保存副本配置并确认")
    }
    if (!raid.busy && !includesSelf) Text("请将自己加入参战成员")
    else if (!raid.busy && raid.hasChanges(option)) raidSaveDisabledReason(raid, team.myRole)?.let {
        Text(it, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun BattleEntryPanel(state: SquadPanelState, model: HomeViewModel, onBack: () -> Unit) {
    val target = state.raid.battleTarget ?: return
    val live by model.battle.collectAsStateWithLifecycle()
    val battle = live.takeIf { it.target?.runId == target.runId && it.target.squadId == target.squadId }
    RaidBattleSnapshotPanel(battle ?: RaidBattleState(target = target,
        connection = RaidConnectionStatus.Connecting, message = state.message), model, onBack)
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
    val changes = team.copy(name = name.trim(), description = description.trim(), memberLimit = limit.toIntOrNull() ?: 0)
    OutlinedTextField(value = name, onValueChange = { name = it }, enabled = !busy, singleLine = true,
        label = { Text("名称（2–30 字）") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = description, onValueChange = { description = it }, enabled = !busy,
        label = { Text("简介（最多 300 字）") }, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = limit, onValueChange = { limit = it }, enabled = !busy, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        label = { Text("人数上限（${maxOf(2, team.memberCount)}–50）") }, modifier = Modifier.fillMaxWidth())
    Button(enabled = !busy && changes != team && changes.validSettings(), modifier = Modifier.fillMaxWidth(),
        onClick = { save(changes) }) { Text("保存资料") }
}
