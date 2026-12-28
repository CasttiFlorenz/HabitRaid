package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

enum class RaidFeedbackStage { NoConfiguration, Pending, Ready, ConfigurationChanged, Submitting, Unknown, Started }
data class RaidMemberFeedback(val membershipId: String, val name: String, val identity: String, val status: String)
data class RaidFeedbackAction(val label: String, val enabled: Boolean, val disabledReason: String? = null)
data class RaidFeedback(
    val stage: RaidFeedbackStage, val heading: String, val summary: String, val readyText: String,
    val nextStep: String, val members: List<RaidMemberFeedback>, val missing: List<String>,
    val confirm: RaidFeedbackAction?, val cancel: RaidFeedbackAction?, val start: RaidFeedbackAction?,
    val enter: RaidFeedbackAction?, val refresh: RaidFeedbackAction
)

internal fun raidDurationLabel(minutes: Int): String = when {
    minutes > 0 && minutes % 1440 == 0 -> "${minutes / 1440} 天"
    minutes > 0 && minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "$minutes 分钟"
}

fun raidSaveDisabledReason(raid: RaidPreparationState, role: String?): String? {
    val option = raid.options.find { it.templateId == raid.templateId }
    return when {
        role != "Leader" -> "仅队长可以保存配置"
        !raid.open -> "请先进入副本备战"
        raid.busy -> "正在提交或读取，请稍候"
        raid.startUncertain -> "请先查询当前场次，确认启动结果"
        raid.readiness?.canConfigure == false || raid.battleTarget != null -> "当前状态不允许修改配置"
        raid.conflict -> "请先核对最新配置"
        option == null -> "请先选择可用副本"
        !option.selectable -> "副本暂不可选：${option.disabledReasons.joinToString { raidDisabledReasonLabel(it) }}"
        raid.objective != TIMED_RAID_OBJECTIVE || raid.objective !in option.objectives -> "当前副本不支持限时挑战"
        raid.difficulty !in option.difficulties -> "请选择有效的副本难度"
        raid.durationMinutes == null -> "请输入副本时长"
        option.duration.step <= 0 -> "副本时长规则无效，请刷新配置"
        raid.durationMinutes !in option.duration.minimum..option.duration.maximum ||
            (raid.durationMinutes - option.duration.minimum) % option.duration.step != 0 ->
            "时长须为 ${option.duration.minimum}–${option.duration.maximum} 分钟，每次增加 ${option.duration.step} 分钟"
        raid.participantIds.size < option.minimumPlayers ->
            "至少需要 ${option.minimumPlayers} 名参战成员，当前已选 ${raid.participantIds.size} 人"
        raid.participantIds.any { id -> raid.roster.none { it.membershipId == id } } -> "成员名单已变化，请刷新后重选"
        !raid.hasChanges(option) -> "配置未修改，无需再次保存"
        else -> null
    }
}

fun raidPreparationFeedback(raid: RaidPreparationState, role: String?): RaidFeedback {
    val ready = raid.readiness
    val config = ready?.preparation ?: raid.saved
    val option = raid.options.find { it.templateId == (config?.templateId ?: raid.templateId) }
    val draftOption = raid.options.find { it.templateId == raid.templateId }
    val dirty = config != null && raid.hasChanges(draftOption)
    val blockers = ready?.blockers.orEmpty()
    val started = ready?.runId != null || raid.battleTarget != null || "already_started" in blockers
    val legacy = !started && config != null && config.objective != TIMED_RAID_OBJECTIVE
    val trusted = ready != null || raid.battleTarget != null
    val loadFailed = config == null && raid.message != null
    val me = raid.roster.firstOrNull { it.isMe }
    val mine = config?.members?.firstOrNull { it.membershipId == me?.membershipId }
    fun name(id: String) = raid.roster.indexOfFirst { it.membershipId == id }.let { index ->
        raid.roster.getOrNull(index)?.let { it.nickname?.takeIf(String::isNotBlank)
            ?: if (it.isMe) "我" else "成员 ${index + 1}" } ?: "名单中的成员"
    }
    val leader = raid.roster.firstOrNull { it.role == "Leader" }?.let { name(it.membershipId) } ?: "队长"
    val pending = if (trusted) config?.members.orEmpty().filter { it.participating == null }.map { name(it.membershipId) } else emptyList()
    val declined = if (trusted) config?.members.orEmpty().filter { it.participating == false }.map { name(it.membershipId) } else emptyList()
    val rows = raid.roster.map { member ->
        val selected = config?.members?.firstOrNull { it.membershipId == member.membershipId }
        val status = when {
            selected == null -> if (config == null) "配置尚未保存" else "未选入本轮"
            started && raid.battleTarget != null && selected.participating == true -> "已参战"
            member.isMe && raid.busy && raid.operation == RaidPreparationOperation.Confirming -> "正在确认，请稍候"
            member.isMe && raid.busy && raid.operation == RaidPreparationOperation.Cancelling -> "正在取消，请稍候"
            !trusted -> "状态待刷新核实"
            selected.participating == true -> "已准备"
            selected.participating == false -> "已取消参战"
            raid.requiresReconfirmation -> "配置已更新，待重新确认"
            else -> "尚未准备"
        }
        RaidMemberFeedback(member.membershipId, name(member.membershipId),
            "${if (member.role == "Leader") "队长" else "队员"}${if (member.isMe) "（我）" else ""}", status)
    }
    val missing = buildList {
        if (config == null && !raid.busy) add(if (loadFailed) "尚未取得可信备战配置，请重新读取"
            else if (role == "Leader") "请先选择副本并保存配置" else "等待队长 $leader 保存配置")
        if (legacy) add(if (role == "Leader") "原备战配置已停用" else "待队长更新备战配置")
        if (!started && config != null && !legacy) {
            if (dirty) add("请队长保存配置，再由参战成员确认")
            if (raid.conflict) add("配置已变更，请核对最新设置")
            if (!trusted) add("准备状态尚未核实，请先刷新；不能按上次人数启动")
            if (pending.isNotEmpty()) add("等待 ${pending.joinToString("、")} 确认备战配置")
            if (declined.isNotEmpty()) add("${declined.joinToString("、")} 已取消参战，可重新确认或由队长调整名单")
            blockers.forEach { blocker -> when (blocker) {
                "pending_confirmation" -> if (pending.isEmpty()) add("仍有参战成员未确认，请刷新名单")
                "insufficient_players" -> add(option?.let { "已准备 ${config.readyCount} 人，至少需要 ${it.minimumPlayers} 人" }
                    ?: "已准备 ${config.readyCount} 人，未达到副本人数要求")
                "insufficient_level" -> add("已确认成员等级不足，请队长调整参战名单")
                "raid_template_unavailable" -> add("副本配置已失效，请队长重新选择并保存")
                else -> add("开战条件发生变化，请刷新核对")
            } }
            if (role == "Leader" && ready?.canStart == false && blockers.isEmpty() && !dirty)
                add("当前没有启动权限或条件已变化，请刷新核对")
        }
        if (started && ready?.runId == null && raid.battleTarget == null)
            add("场次已启动，但本人不在当前参战名单中，没有战斗入口")
        if (!started && config != null && me != null && mine == null)
            add("本人未被选入本轮，请队长调整参战范围")
    }.distinct()
    val allReady = trusted && config != null && config.members.isNotEmpty() && config.members.all { it.participating == true }
    val stage = when {
        raid.busy -> RaidFeedbackStage.Submitting
        started -> RaidFeedbackStage.Started
        raid.startUncertain || loadFailed || (config != null && !trusted) -> RaidFeedbackStage.Unknown
        config == null -> RaidFeedbackStage.NoConfiguration
        legacy || dirty || raid.conflict || (raid.requiresReconfirmation && pending.isNotEmpty()) -> RaidFeedbackStage.ConfigurationChanged
        allReady && blockers.isEmpty() -> RaidFeedbackStage.Ready
        else -> RaidFeedbackStage.Pending
    }
    val heading = when (stage) {
        RaidFeedbackStage.Submitting -> when (raid.operation) {
            RaidPreparationOperation.Saving -> "正在保存配置"
            RaidPreparationOperation.Confirming -> "正在确认参战"
            RaidPreparationOperation.Cancelling -> "正在取消参战"
            RaidPreparationOperation.CancellingPreparation -> "正在取消本轮备战"
            RaidPreparationOperation.Starting -> "正在启动副本"
            RaidPreparationOperation.RecoveringStart -> "正在查询当前场次"
            else -> "正在核对备战状态"
        }
        RaidFeedbackStage.Started -> "副本已启动"
        RaidFeedbackStage.Unknown -> if (raid.startUncertain) "启动结果未知" else "准备状态待核实"
        RaidFeedbackStage.NoConfiguration -> "尚未保存备战配置"
        RaidFeedbackStage.ConfigurationChanged -> "配置已变更，请核对最新配置"
        RaidFeedbackStage.Ready -> "全员已准备"
        RaidFeedbackStage.Pending -> "等待成员准备"
    }
    val next = when {
        raid.busy -> when (raid.operation) {
            RaidPreparationOperation.Saving -> "请等待保存完成，再确认新配置。"
            RaidPreparationOperation.Starting -> "队长正在提交启动请求，请勿重复点击；等待返回场次。"
            RaidPreparationOperation.RecoveringStart -> "正在核对是否已开场，不会自动再次启动。"
            else -> "请等待服务器最新结果，提交中不会提前标为已准备。"
        }
        started && raid.battleTarget != null -> "已取得当前场次；队友刷新或重新进入后可取得同一场次。"
        started && ready?.runId != null -> "本人可进入战斗；队友刷新后可进入同一场次。"
        started -> "等待当前参战成员完成场次，本人暂无战斗入口。"
        raid.startUncertain -> "先查询当前场次，查清启动结果后再决定下一步。"
        legacy -> if (role == "Leader") "重新保存限时挑战配置" else "待队长更新备战配置"
        dirty || raid.conflict -> if (role == "Leader") "由你核对并保存配置；保存后双方都需确认新配置。"
            else "等待队长 $leader 保存配置，再核对并确认。"
        loadFailed -> "请先重新读取备战配置，核实当前副本和名单。"
        config == null -> if (role == "Leader") "由你选择副本和参战成员并保存。" else "等待队长 $leader 保存配置。"
        !trusted -> "先刷新准备状态，再确认、取消或启动。"
        mine != null && ready?.canChoose == false -> "当前不能更改本人参战选择，请刷新核对权限或联系队长 $leader。"
        mine != null && mine.participating == null -> "请你核对配置后选择是否参战。"
        allReady && role == "Leader" && ready?.canStart == true -> "由你启动副本。"
        allReady && role != "Leader" && blockers.isEmpty() -> "等待队长 $leader 启动。"
        mine?.participating == false -> "你已取消参战；若要参加，可重新确认备战配置。"
        pending.isNotEmpty() -> "${pending.joinToString("、")} 尚未确认；请等待对方操作并刷新名单。"
        else -> "${if (role == "Leader") "请你" else "等待队长 $leader"}处理当前缺项后继续。"
    }
    val chooseReason = when {
        raid.busy -> "提交或读取中，请等待结果"
        raid.startUncertain -> "请先查询当前场次"
        dirty || raid.conflict -> "请先由队长保存并核对配置"
        !trusted -> "请先刷新准备状态"
        ready?.canChoose != true -> "当前状态不允许修改参战选择"
        else -> null
    }
    val showChoice = !started && !legacy && config != null && mine != null
    val startReason = when {
        raid.busy -> "启动或提交中，请勿重复点击"
        raid.startUncertain -> "请先查询当前场次，不能直接再次启动"
        dirty || raid.conflict -> "请先保存并核对配置，双方重新确认后再启动"
        ready == null -> "请先刷新准备状态"
        !ready.canStart -> missing.firstOrNull() ?: "当前不满足启动条件，请刷新核对"
        else -> null
    }
    val summary = config?.let { "${option?.name ?: "当前副本"}，${raidObjectiveLabel(it.objective)}，${raidDurationLabel(it.durationMinutes)}，${raidDifficultyLabel(it.difficulty)}" }
        ?: "${option?.name ?: "待选择副本"}，配置待保存"
    return RaidFeedback(stage, heading, summary,
        if (trusted && config != null) "${if (started) "开战确认" else "已准备"} ${config.readyCount} / ${config.members.size} 人"
            else "准备人数待核实", next, rows, missing,
        if (showChoice && (!trusted || mine?.participating != true)) RaidFeedbackAction("确认参战", chooseReason == null, chooseReason) else null,
        if (showChoice && (!trusted || mine?.participating != false)) RaidFeedbackAction("取消参战", chooseReason == null, chooseReason) else null,
        if (!started && !legacy && role == "Leader" && config != null) RaidFeedbackAction("启动副本", startReason == null, startReason) else null,
        if (ready?.runId != null && raid.battleTarget == null) RaidFeedbackAction("进入战斗", !raid.busy,
            if (raid.busy) "正在核对场次，请稍候" else null) else null,
        RaidFeedbackAction(if (raid.startUncertain) "查询当前场次" else if (raid.message != null) "刷新核对并重试" else "刷新准备状态", !raid.busy))
}

@Composable
fun RaidPreparationFeedbackPanel(state: RaidPreparationState, role: String?, model: HomeViewModel) {
    val feedback = raidPreparationFeedback(state, role)
    RaidBanner {
        val config = state.readiness?.preparation ?: state.saved
        if (config != null) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RaidPixelPortrait("boss", "副本首领")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(state.options.find { it.templateId == config.templateId }?.name ?: "Habits守护者",
                        style = MaterialTheme.typography.titleLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppBadge(raidDifficultyLabel(config.difficulty), symbol = AppSymbol.Shield)
                        AppBadge(raidDurationLabel(config.durationMinutes), symbol = AppSymbol.Clock)
                    }
                }
            }
        } else Text(feedback.heading, style = MaterialTheme.typography.titleLarge)
    }
    val config = state.readiness?.preparation ?: state.saved
    if (config?.objective == TIMED_RAID_OBJECTIVE) {
        config.challenge?.let {
            Text(raidChallengeSummary(it), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    AppSectionTitle("参战成员", symbol = AppSymbol.People) {
        if (state.readiness != null) AppBadge(feedback.readyText)
    }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (!state.busy && state.message == null) {
        val reasons = when {
            state.startUncertain || state.readiness == null -> listOf(feedback.nextStep)
            feedback.stage == RaidFeedbackStage.Ready && role != "Leader" -> emptyList()
            else -> feedback.missing.filterNot { it.startsWith("等待 ") || it.startsWith("已准备 ") || it.endsWith("已取消参战，可重新确认或由队长调整名单") }
        }
        reasons.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
    HabitGroup {
        feedback.members.forEach { member ->
            val player = state.roster.firstOrNull { it.membershipId == member.membershipId }
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (player != null) ProfileAvatar(player.avatar, player.nickname, Modifier.size(48.dp), player.frame)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(member.name, style = MaterialTheme.typography.titleMedium)
                    Text(member.identity, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val done = member.status == "已准备"
                AppBadge(if (member.status.startsWith("配置已更新")) "待确认" else member.status,
                    tone = if (done) AppTone.Primary else AppTone.Muted, symbol = if (done) AppSymbol.Check else null)
            }
        }
    }
    if (feedback.stage == RaidFeedbackStage.Ready && role != "Leader") {
        RaidWaitingCard("等待队长启动副本")
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (config != null && config.objective != TIMED_RAID_OBJECTIVE && state.canEdit(role)) {
            val option = state.options.firstOrNull { it.selectable && TIMED_RAID_OBJECTIVE in it.objectives }
            if (option != null) Button(onClick = { model.openRaidConfiguration(option.templateId) },
                modifier = Modifier.fillMaxWidth()) { Text("重新配置限时挑战") }
        }
        feedback.confirm?.let { action ->
            Button(enabled = action.enabled, modifier = Modifier.fillMaxWidth(),
                    onClick = { model.chooseRaidParticipation(true) }) { Text(action.label) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            feedback.cancel?.let { action ->
                OutlinedButton(modifier = Modifier.weight(1f), enabled = action.enabled,
                    onClick = { model.chooseRaidParticipation(false) }) { Text(action.label) }
            }
            feedback.start?.let { action ->
                Button(enabled = action.enabled, modifier = Modifier.weight(1.4f),
                    onClick = model::startRaid) { Text(action.label) }
            }
        }
        feedback.enter?.let { action ->
            Button(enabled = action.enabled, modifier = Modifier.fillMaxWidth(), onClick = model::enterCurrentRaid) { Text(action.label) }
        }
    }
}
