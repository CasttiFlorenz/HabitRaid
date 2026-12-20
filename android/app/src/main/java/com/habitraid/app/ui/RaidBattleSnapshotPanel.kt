package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.data.RaidBattleSnapshot
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

fun raidConnectionLabel(status: RaidConnectionStatus): String = when (status) {
    RaidConnectionStatus.Idle -> "尚未进入场次"
    RaidConnectionStatus.Connecting -> "正在连接，自动查询战况"
    RaidConnectionStatus.Live -> "实时同步中"
    RaidConnectionStatus.Recovering -> "连接中断，正在重连，当前为上次战况"
    RaidConnectionStatus.Paused -> "已暂停，返回前台后更新"
    RaidConnectionStatus.Unavailable -> "场次无法访问"
}
private fun actionName(kind: String) = when (kind) { "attack" -> "攻击"; "defense" -> "防御"; "rescue" -> "救援"; else -> "支援" }
private fun actionIcon(kind: String) = when (kind) {
    "attack" -> AppSymbol.Target
    "defense" -> AppSymbol.Shield
    "rescue" -> AppSymbol.People
    else -> AppSymbol.Plus
}

private val skills = listOf("attack", "defense", "support", "rescue")

@Composable
fun RaidBattleSnapshotPanel(state: RaidBattleState, model: HomeViewModel, onCheckIns: () -> Unit, onBack: () -> Unit = model::closeBattleEntry) {
    val action by model.raidAction.collectAsStateWithLifecycle()
    val s = state.snapshot
    val ended = s != null && s.phase != "active"
    val spectating = s?.let(::raidIsSpectating) == true
    val canLeave = action.stage != RaidActionStage.Waiting
    val needsPoints = s != null && !ended && !spectating &&
        (skills.any { raidActionCost(s, it) > s.myBalance } || action.stage == RaidActionStage.Insufficient)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RaidHeaderRow({
            Text(if (ended) { if (s?.phase == "completed") "副本已结束" else "正在结算" } else "团队战斗",
                style = MaterialTheme.typography.headlineSmall)
        }) {
            AppRefreshButton("刷新战况", !state.refreshing, model::refreshBattle, state.refreshing)
        }
        AppBadge(raidConnectionLabel(state.connection), tone = when (state.connection) {
            RaidConnectionStatus.Live -> AppTone.Success
            RaidConnectionStatus.Recovering, RaidConnectionStatus.Unavailable -> AppTone.Danger
            else -> AppTone.Muted
        })
        state.message?.let { Text(it) }
        if (state.connection != RaidConnectionStatus.Live)
            OutlinedButton(onClick = model::reconnectBattle) { Text("重新连接") }
        if (s != null) {
            key(s.runId) {
                RaidBanner {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        RaidPixelPortrait("boss", "Habits守护者首领")
                        Column(Modifier.weight(1f)) {
                            Text(s.boss.name, style = MaterialTheme.typography.titleLarge)
                            Text("Boss 生命 ${s.boss.currentHp} / ${s.boss.maxHp}", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    RaidHealth(s.boss.currentHp, s.boss.maxHp, MaterialTheme.colorScheme.primaryContainer)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(if (ended) "本场状态" else "副本截止倒计时")
                            Text(raidCountdown(s.endsAt, state.serverNowMillis, ended), style = MaterialTheme.typography.titleMedium)
                        }
                        Column(Modifier.weight(1f)) { Text("本人行动点"); Text(s.myBalance.toString(), style = MaterialTheme.typography.titleLarge) }
                    }
                }
            }
            s.members.sortedByDescending { it.isMe }.forEach { m ->
                key(s.runId, m.membershipId) {
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            RaidPixelPortrait("member", "${m.displayName}角色${if(m.down)"，已倒地" else ""}")
                            Column(Modifier.weight(1f)) {
                                Text("${m.displayName}${if (m.isMe) "（我）" else ""}${if (m.down) "（已倒地）" else ""}", style = MaterialTheme.typography.titleMedium)
                                Text("生命 ${m.currentHp} / ${m.maxHp}，护盾 ${m.shield}")
                                Spacer(Modifier.height(6.dp))
                                RaidHealth(m.currentHp, m.maxHp, if (m.down) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary)
                            }
                        }
                    }
                }
            }
        }
        if (s != null && spectating && !ended) {
            AppBadge("已倒地，正在观战", tone = AppTone.Muted, symbol = AppSymbol.Shield)
            Text(raidSpectatorMessage(s), style = MaterialTheme.typography.bodyMedium)
        }
        if (s != null && !spectating && !ended) {
            AppSectionTitle("技能", symbol = AppSymbol.Bolt)
            val down = s.members.filter { !it.isMe && it.down }
            val unavailable = skills.associateWith { raidActionDisabled(state, it) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                skills.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { kind ->
                            Button(
                                enabled = unavailable[kind] == null && !action.submissionBlocked &&
                                    action.pending == null && action.stage != RaidActionStage.Waiting,
                                modifier = Modifier.weight(1f),
                                onClick = { model.selectRaidAction(kind, s.runId, s.version) }
                            ) {
                                AppIcon(actionIcon(kind), size = 20.dp)
                                Spacer(Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(actionName(kind))
                                    Text("${raidActionCost(s, kind)} 点", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
            // The full-width check-in action already explains a low balance.
            unavailable.entries.filter { it.value != null && it.value != "行动点不足" }
                .groupBy { it.value }.forEach { (reason, entries) ->
                val prefix = if (entries.size == skills.size) "" else
                    entries.joinToString("、", postfix = "：") { actionName(it.key) }
                Text("$prefix$reason", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            down.forEach {
                val reason = if (needsPoints && it.rescueBlockedReason == "insufficient_action_points") ""
                    else "，${raidRescueStatus(it)}"
                Text("${it.displayName} 剩余救援 ${it.rescuesRemaining} 次$reason", style = MaterialTheme.typography.bodyMedium)
            }
        }
        action.message?.let { message ->
            when {
                needsPoints && action.stage == RaidActionStage.Insufficient -> AppBadge("本次未扣费", tone = AppTone.Muted)
                needsPoints && message == "行动点不足" -> Unit
                else -> AppBadge(message, tone = when (action.stage) {
                    RaidActionStage.Success -> AppTone.Success
                    RaidActionStage.Waiting -> AppTone.Primary
                    else -> AppTone.Danger
                })
            }
        }
        if (needsPoints) Button(onClick = onCheckIns, enabled = canLeave, modifier = Modifier.fillMaxWidth()) {
            Text("行动点不足，去打卡补点")
        }
        if (action.pending != null && action.stage != RaidActionStage.Waiting)
            Button(onClick = model::retryRaidAction, modifier = Modifier.fillMaxWidth()) { Text("查询原请求结果") }
        if (s != null) key(s.runId) {
            if (!ended) RaidNightForecast(s, state.serverNowMillis)
            else AppBadge(if (s.phase == "completed") "已结算，可返回小队安排下一场" else "结算完成前不能另开一场")
            RaidNightExplanationPanel(s, onCheckIns, canLeave)
            AppDisclosure("贡献与战报") { BattleContributions(s) }
            AppDisclosure("战况详情") {
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppBadge("战况版本：${s.version}", tone = AppTone.Muted)
                        Text("场次编号：${s.runId}", style = MaterialTheme.typography.bodyMedium)
                        Text("截止 ${beijingTime(s.endsAt)}", style = MaterialTheme.typography.bodyMedium)
                        Text("服务端时间：${beijingTime(s.serverTime)}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        OutlinedButton(onClick = onCheckIns, enabled = canLeave, modifier = Modifier.fillMaxWidth()) { Text("返回打卡") }
        TextButton(onClick = onBack) { AppIcon(AppSymbol.Back, size = 18.dp); Text("返回") }
    }
    val draft = action.draft
    if (action.stage == RaidActionStage.Selecting && draft != null && s != null) {
        val changed = draft.version != s.version
        val disabledReason = raidActionDisabled(state,draft.kind)
        AlertDialog(onDismissRequest = model::dismissRaidAction,
            title = { Text("确认${actionName(draft.kind)}") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("消耗 ${raidActionCost(s, draft.kind)} 行动点")
                    Text(raidConfirmationTarget(s,draft))
                    Text(s.myRisk?.let { "当前本人夜袭风险：预计扣血 ${it.expectedDamage}，护盾 ${it.shield}；尚未实际扣血。" }
                        ?: if(s.nextMidnight==null) "本场截止前没有下一次夜袭" else "本人风险暂不可用，请刷新核对")
                    s.myRiskSummary?.let { Text("本周目标豁免 ${it.weeklyExempt} 项，预计漏打 ${it.missed} 项") }
                    if (changed) Text("战况已变化，请取消后重新选择；不会自动替换目标。")
                    disabledReason?.let { Text("暂不能提交：$it") }
                    if (draft.kind == "defense") Text("选择本人或存活队友，护盾只抵挡下次夜袭。")
                    if (draft.kind == "support") Text("仅可治疗受伤且存活的队友。")
                    if (draft.kind == "rescue") Text("仅救援倒地队友，成功消耗该队友一次被救援机会；支援治疗需单独确认。")
                    raidActionTargets(s, draft.kind).forEach { member ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(draft.membershipId == member.membershipId, enabled = !changed, role = Role.RadioButton, onClick = { model.selectRaidActionTarget(member.membershipId) }), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            RadioButton(selected = draft.membershipId == member.membershipId, enabled = !changed,
                                onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text("${member.displayName}${if (member.isMe) "（我）" else ""}，${member.currentHp}/${member.maxHp}" + if(draft.kind=="rescue") "，剩余 ${member.rescuesRemaining} 次" else "")
                        }
                    }
                }
            }, confirmButton = {
                TextButton(enabled = !changed && disabledReason==null && (draft.kind == "attack" || draft.membershipId != null), onClick = model::confirmRaidAction) { Text("确认提交") }
            }, dismissButton = { TextButton(onClick = model::dismissRaidAction) { Text("取消") } })
    }
}

@Composable
private fun BattleContributions(s: RaidBattleSnapshot) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSectionTitle("团队贡献 ${s.teamContribution}", symbol = AppSymbol.Trophy)
            s.members.forEach { member ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(member.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    AppBadge("贡献 ${member.contribution}", tone = AppTone.Gold)
                }
            }
            s.recentEvents.filter { it.kind == "rescue" || it.kind == "support" }.forEach { event ->
                val target = s.members.find { it.membershipId == event.targetMembershipId }?.displayName ?: "队友"
                Text("${actionName(event.kind)}$target，恢复 ${event.amount ?: 0} 点生命", style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
            AppSectionTitle("近期午夜战报", symbol = AppSymbol.Records)
            val reports = raidNightReports(s)
            if (reports.isEmpty()) Text("暂无已结算的午夜战报", style = MaterialTheme.typography.bodyMedium)
            reports.forEach { report -> RaidNightReport(s, report) }
        }
    }
}
