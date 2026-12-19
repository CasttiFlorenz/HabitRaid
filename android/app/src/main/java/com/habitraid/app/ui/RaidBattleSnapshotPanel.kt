package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

fun raidConnectionLabel(status: RaidConnectionStatus): String = when (status) {
    RaidConnectionStatus.Idle -> "尚未进入场次"
    RaidConnectionStatus.Connecting -> "正在连接，自动查询战况"
    RaidConnectionStatus.Live -> "实时同步中"
    RaidConnectionStatus.Recovering -> "连接中断，正在重连 · 当前为上次战况"
    RaidConnectionStatus.Paused -> "已暂停，返回前台后更新"
    RaidConnectionStatus.Unavailable -> "场次无法访问"
}
private fun actionName(kind: String) = when (kind) { "attack" -> "攻击"; "defense" -> "防御"; "rescue" -> "救援"; else -> "支援" }

@Composable
fun RaidBattleSnapshotPanel(state: RaidBattleState, model: HomeViewModel, onCheckIns: () -> Unit, onBack: () -> Unit = model::closeBattleEntry) {
    val action by model.raidAction.collectAsStateWithLifecycle()
    val s = state.snapshot
    val ended = s != null && s.phase != "active"
    val spectating = s?.let(::raidIsSpectating) == true
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (ended) { if (s?.phase == "completed") "副本已结束" else "正在结算" } else "团队战斗", style = MaterialTheme.typography.headlineSmall)
        Text(raidConnectionLabel(state.connection), color = if (state.connection == RaidConnectionStatus.Live)
            MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
        state.message?.let { Text(it) }
        if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.connection != RaidConnectionStatus.Live)
            OutlinedButton(onClick = model::reconnectBattle) { Text("重新连接") }
        if (s == null) {
            Text("正在取得敌我战况")
        } else {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        RaidPixelPortrait("boss", "Habits守护者首领")
                        Column(Modifier.weight(1f)) {
                            Text(s.boss.name, style = MaterialTheme.typography.titleLarge)
                            Text("Boss 生命 ${s.boss.currentHp} / ${s.boss.maxHp}", style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    LinearProgressIndicator(progress = { (s.boss.currentHp.toFloat() / s.boss.maxHp.coerceAtLeast(1)).coerceIn(0f,1f) }, modifier = Modifier.fillMaxWidth())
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
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    RaidPixelPortrait("member", "${m.displayName}角色${if(m.down)"，已倒地" else ""}")
                    Column(Modifier.weight(1f)) {
                        Text("${m.displayName}${if (m.isMe) " · 我" else ""}${if (m.down) " · 已倒地" else ""}", style = MaterialTheme.typography.titleMedium)
                        Text("生命 ${m.currentHp} / ${m.maxHp} · 护盾 ${m.shield}")
                        LinearProgressIndicator(progress = { (m.currentHp.toFloat()/m.maxHp.coerceAtLeast(1)).coerceIn(0f,1f) }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        if(spectating) {
            Text("已倒地 · 正在观战",style=MaterialTheme.typography.titleMedium)
            Text(raidSpectatorMessage(s!!))
        }
        if(!spectating) {
        Text("攻击削减首领生命；防御抵挡下一次夜袭；支援治疗受伤且存活的队友。",style=MaterialTheme.typography.bodySmall)
        Text("技能", style = MaterialTheme.typography.titleMedium)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val buttons: @Composable (Modifier) -> Unit = { modifier ->
                listOf("attack", "defense", "support").forEach { kind ->
                    Button(enabled = raidActionDisabled(state, kind) == null && !action.submissionBlocked && action.pending == null && action.stage != RaidActionStage.Waiting,
                        onClick = { s?.let { model.selectRaidAction(kind, it.runId, it.version) } }, modifier = modifier) {
                        Text("${actionName(kind)} · ${s?.let { raidActionCost(it, kind) } ?: "—"} 点")
                    }
                }
            }
            if (maxWidth < 320.dp) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { buttons(Modifier.fillMaxWidth()) }
            else Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { buttons(Modifier.weight(1f)) }
        }
        if (!ended && s != null) listOf("attack", "defense", "support").mapNotNull { kind ->
            raidActionDisabled(state, kind)?.let { "${actionName(kind)}：$it" }
        }.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        if(s!=null) {
            Text("救援 · ${s.costs.rescue} 点",style=MaterialTheme.typography.titleMedium)
            Text("救援使倒地队友复起，支援只治疗存活队友；两者分别选择并确认，不会自动消费。",style=MaterialTheme.typography.bodySmall)
            val down=s.members.filter{!it.isMe && it.down}
            if(down.isEmpty())Text("暂无倒地队友")
            down.forEach { Text("${it.displayName} · 剩余可被救援 ${it.rescuesRemaining} 次 · ${raidRescueStatus(it)}") }
            Button(enabled=raidActionDisabled(state,"rescue")==null && !action.submissionBlocked && action.pending==null && action.stage!=RaidActionStage.Waiting,
                onClick={model.selectRaidAction("rescue",s.runId,s.version)},modifier=Modifier.fillMaxWidth()) { Text("选择救援队友 · ${s.costs.rescue} 点") }
            raidActionDisabled(state,"rescue")?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
        }
        }
        action.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if(s!=null && !ended && !spectating && (listOf(s.costs.attack,s.costs.defense,s.costs.support,s.costs.rescue).any { it>s.myBalance } || action.stage==RaidActionStage.Insufficient))
            Button(onClick=onCheckIns,enabled=action.stage!=RaidActionStage.Waiting,modifier=Modifier.fillMaxWidth()) { Text("行动点不足，去打卡补点") }
        if (action.pending != null && action.stage != RaidActionStage.Waiting)
            Button(onClick = model::retryRaidAction, modifier = Modifier.fillMaxWidth()) { Text("查询原请求结果") }
        if (s != null && !ended) {
            if (s.nextMidnight == null) Text("本场截止前没有下一次午夜夜袭") else {
                Text("夜袭倒计时：${raidCountdown(s.nextMidnight, state.serverNowMillis)}", style = MaterialTheme.typography.titleMedium)
                Text(beijingRaidTime(s.nextMidnight))
                s.myRisk?.let { Text("本人预计漏打 ${it.missedHabits} 项 · 基础伤害 ${it.baseDamage} · 护盾 ${it.shield} · 预计伤害 ${it.expectedDamage}") }
                    ?: Text(if(spectating) "本人已倒地，救援后重新查询夜袭风险" else "本人风险暂不可用，请刷新")
                Text("预计伤害随打卡和周目标达标变化，尚未结算时生命不变。归零仅查询，扣血由服务端结算。", style = MaterialTheme.typography.bodySmall)
            }
        }
        if(s!=null) RaidNightExplanationPanel(s,onCheckIns)
        if (ended) Text(if (s?.phase == "completed") "本场已结算，可返回小队安排下一场。" else "结算处理中，完成前不能另开一场。")
        if (s != null) {
            var expanded by remember(s.runId) { mutableStateOf(false) }
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起贡献与战报" else "贡献与战报") }
            if (expanded) {
                Text("团队贡献 ${s.teamContribution}")
                s.members.forEach { Text("${it.displayName} · 贡献 ${it.contribution}") }
                s.recentEvents.filter{it.kind=="rescue" || it.kind=="support"}.forEach { event ->
                    val target=s.members.find{it.membershipId==event.targetMembershipId}?.displayName ?: "队友"
                    Text("${actionName(event.kind)} · $target · 恢复 ${event.amount ?: 0} 点生命")
                }
                Text("近期午夜战报", style = MaterialTheme.typography.titleMedium)
                val reports = raidNightReports(s)
                if (reports.isEmpty()) Text("暂无已结算的午夜战报")
                reports.forEach { report ->
                    Text("${report.businessDate ?: beijingRaidTime(report.at)} · 午夜结算")
                    report.team.forEach { row ->
                        Text("${s.members.find { it.membershipId == row.membershipId }?.displayName ?: "参战成员"}：生命 ${row.hpBefore} → ${row.hpAfter}")
                    }
                    report.myNight?.let { Text(raidNightExplanation(it)) }
                }
            }
            var details by remember(s.runId) { mutableStateOf(false) }
            TextButton(onClick = { details = !details }) { Text("战况详情") }
            if (details) {
                Text("场次编号：${s.runId}")
                Text("战况版本：${s.version} · 截止 ${beijingRaidTime(s.endsAt)}")
                Text("服务端时间：${beijingRaidTime(s.serverTime)}")
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = model::refreshBattle, modifier = Modifier.weight(1f)) { Text("刷新战况") }
            OutlinedButton(onClick = onCheckIns, enabled = action.stage != RaidActionStage.Waiting, modifier = Modifier.weight(1f)) { Text("返回打卡") }
        }
        TextButton(onClick = onBack) { Text("返回") }
        Text("离开页面仅关闭战斗展示，不会退出本场。",style=MaterialTheme.typography.bodySmall)
    }
    val draft = action.draft
    if (action.stage == RaidActionStage.Selecting && draft != null && s != null) {
        val changed = draft.version != s.version
        val disabledReason = raidActionDisabled(state,draft.kind)
        AlertDialog(onDismissRequest = model::dismissRaidAction,
            title = { Text("确认${actionName(draft.kind)}") }, text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("消耗 ${raidActionCost(s, draft.kind)} 行动点")
                    Text(raidConfirmationTarget(s,draft))
                    Text(s.myRisk?.let { "当前本人夜袭风险：预计扣血 ${it.expectedDamage}，护盾 ${it.shield}；尚未实际扣血。" }
                        ?: if(s.nextMidnight==null) "本场截止前没有下一次夜袭" else "本人风险暂不可用，请刷新核对")
                    s.myRiskSummary?.let { Text("本周目标豁免 ${it.weeklyExempt} 项，预计漏打 ${it.missed} 项") }
                    if (changed) Text("战况已变化，请取消后重新选择；不会自动替换目标。")
                    disabledReason?.let { Text("暂不能提交：$it") }
                    if (draft.kind == "defense") Text("选择本人或存活队友，护盾用于下一次午夜夜袭。")
                    if (draft.kind == "support") Text("仅可治疗受伤且存活的队友。")
                    if (draft.kind == "rescue") Text("仅救援倒地队友，成功消耗该队友一次被救援机会；支援治疗需单独确认。")
                    raidActionTargets(s, draft.kind).forEach { member ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !changed) { model.selectRaidActionTarget(member.membershipId) }) {
                            RadioButton(selected = draft.membershipId == member.membershipId, enabled = !changed,
                                onClick = { model.selectRaidActionTarget(member.membershipId) })
                            Text("${member.displayName}${if (member.isMe) " · 我" else ""} · ${member.currentHp}/${member.maxHp}" + if(draft.kind=="rescue") " · 剩余 ${member.rescuesRemaining} 次" else "")
                        }
                    }
                }
            }, confirmButton = {
                TextButton(enabled = !changed && disabledReason==null && (draft.kind == "attack" || draft.membershipId != null), onClick = model::confirmRaidAction) { Text("确认提交") }
            }, dismissButton = { TextButton(onClick = model::dismissRaidAction) { Text("取消") } })
    }
}
