package com.habitraid.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.habitraid.app.data.RaidBattleMember
import com.habitraid.app.data.RaidBattleSnapshot
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Shape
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
private fun actionIcon(kind: String) = when (kind) {
    "attack" -> AppSymbol.Target
    "defense" -> AppSymbol.Shield
    "rescue" -> AppSymbol.People
    else -> AppSymbol.Plus
}

private val skills = listOf("attack", "defense", "support", "rescue")

internal val BattleInk = Color(0xFF100D22)
private val Panel = Color(0xFF211C3B)
private val Lavender = Color(0xFFC4B6FF)
private val Gold = Color(0xFFFFD776)
private val Life = Color(0xFF60E4B0)
private val Frost = Color(0xFF69CAFF)
private val Flame = Color(0xFFFF8097)
private val Quiet = Color(0xFFBCB6D1)
private val NightColors = darkColorScheme(primary = Lavender, onPrimary = BattleInk,
    surface = Panel, onSurface = Color.White, background = BattleInk, onBackground = Color.White,
    surfaceVariant = Color(0xFF352D50), onSurfaceVariant = Quiet)

@Composable
fun RaidBattleSnapshotPanel(state: RaidBattleState, model: HomeViewModel, onBack: () -> Unit) {
    val action by model.raidAction.collectAsStateWithLifecycle()
    val waiting = action.stage == RaidActionStage.Waiting
    val s = state.snapshot
    val draft = action.draft?.takeIf {
        action.stage == RaidActionStage.Selecting && s != null && it.target.runId == s.runId &&
            it.version == s.version && raidActionDisabled(state, it.kind) == null
    }
    BackHandler(enabled = waiting || action.draft != null) {
        if (!waiting) model.dismissRaidAction()
    }
    LaunchedEffect(action.draft, s?.version, s?.runId) {
        val old = action.draft
        if (old != null && old === model.raidAction.value.draft &&
            (s == null || s.version != old.version || s.runId != old.target.runId)) model.dismissRaidAction()
    }
    MaterialTheme(colorScheme = NightColors) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalIconButton(onClick = { if (action.draft != null) model.dismissRaidAction() else onBack() }, enabled = !waiting,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = Panel, contentColor = Color.White)) {
                        AppIcon(AppSymbol.Back, "返回")
                    }
                    Text("团队战斗", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (state.connection == RaidConnectionStatus.Live)
                        Box(Modifier.size(7.dp).background(Life, CircleShape).semantics { contentDescription = "实时同步中" })
                    if (s != null) Energy(s.myBalance.toString(), "行动点 ${s.myBalance}")
                    AppRefreshButton("刷新战况", !state.refreshing, model::refreshBattle, state.refreshing)
                }
                if (state.connection != RaidConnectionStatus.Live || state.message != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(state.message ?: raidConnectionLabel(state.connection), Modifier.weight(1f),
                            color = Quiet, style = MaterialTheme.typography.bodySmall)
                        if (state.connection != RaidConnectionStatus.Connecting)
                            TextButton(onClick = model::reconnectBattle) { Text("重新连接") }
                    }
                }
                if (s == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else key(s.runId) {
                    BossStage(s, state.serverNowMillis, draft?.takeIf { it.kind == "attack" }, model)
                    Party(s, draft, model)
                    if (s.phase == "active" && !raidIsSpectating(s)) Skills(state, s, action, model)
                    else if (s.phase == "active") Text(raidSpectatorMessage(s), color = Quiet,
                        style = MaterialTheme.typography.bodyMedium)
                    else Text("正在结算", color = Lavender)
                    action.message?.takeUnless { action.stage == RaidActionStage.Success && action.pending == null }?.let {
                        Text(it, color = when (action.stage) {
                            RaidActionStage.Success -> Life
                            RaidActionStage.Waiting -> Lavender
                            else -> Flame
                        }, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (action.pending != null && !waiting)
                        Button(onClick = model::retryRaidAction, modifier = Modifier.fillMaxWidth()) { Text("查询原请求结果") }
                    BattleContributions(s)
                }
            }
        }
    }
}

@Composable
private fun Energy(value: String, description: String, tint: Color = Gold) {
    Row(Modifier.background(tint.copy(alpha = .13f), CircleShape)
        .padding(horizontal = 8.dp, vertical = 3.dp).semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        AppIcon(AppSymbol.Bolt, tint = tint, size = 15.dp)
        Text(value, color = tint, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Meter(value: Number, max: Number, color: Color, label: String, modifier: Modifier = Modifier) {
    val target = if (max.toFloat() > 0) (value.toFloat() / max.toFloat()).coerceIn(0f, 1f) else 0f
    val amount by animateFloatAsState(target, label = "Meter")
    Box(modifier.fillMaxWidth().clip(CircleShape).background(Color.White.copy(alpha = .11f))
        .semantics { contentDescription = label }) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(amount).clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(color.copy(alpha = .72f), color))))
    }
}

private fun attackIntent(s: RaidBattleSnapshot): String {
    if (s.phase != "active") return "战斗结束"
    val whenAt = beijingDateTime(s.nextMidnight) ?: return "本场无夜袭"
    val time = whenAt.format(java.time.format.DateTimeFormatter.ofPattern("MM/dd HH:mm"))
    val damage = s.myRisk?.expectedDamage ?: return "$time  夜袭"
    return "$time  夜袭  预计造成 ${damage} 点伤害"
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Modifier.aim(label: String?, tint: Color, shape: Shape, reveal: Boolean, cast: () -> Unit): Modifier {
    if (label == null) return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(label, reveal) { if (reveal) requester.bringIntoView() }
    val pulse by rememberInfiniteTransition(label = "可选目标").animateFloat(
        .45f, 1f, infiniteRepeatable(tween(550), RepeatMode.Reverse), label = "瞄准")
    return this.bringIntoViewRequester(requester).clip(shape).border(3.dp, tint.copy(alpha = pulse), shape)
        .semantics { contentDescription = label }
        .clickable(role = Role.Button, onClickLabel = label, onClick = cast)
}

@Composable
private fun BossStage(s: RaidBattleSnapshot, now: Long?, draft: RaidActionDraft?, model: HomeViewModel) {
    val boss = s.boss
    val challenge = s.challenge
    Column(Modifier.fillMaxWidth()
        .aim(draft?.let { "点击首领释放攻击" }, Flame, MaterialTheme.shapes.large, true) {
            if (draft != null) model.castRaidAction(draft)
        }.clip(MaterialTheme.shapes.large)
        .background(Brush.verticalGradient(listOf(Color(0xFF392757), Color(0xFF201943), Panel)))
        .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(boss.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            AppIcon(AppSymbol.Clock, "副本截止倒计时", tint = Gold, size = 16.dp)
            val deadline = if (challenge != null && now == null) {
                val seconds = challenge.remainingSeconds
                "%02d:%02d:%02d".format(java.util.Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
            } else raidCountdown(s.endsAt, now, s.phase != "active")
            Text(deadline, color = Gold,
                style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace)
        }
        if (challenge != null) {
            Text("我的贡献 ${challenge.myContribution}", color = Gold, style = MaterialTheme.typography.titleMedium)
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Meter(boss.currentHp, boss.maxHp, Flame, "首领生命", Modifier.weight(1f).height(9.dp))
            Text("${boss.currentHp} / ${boss.maxHp}", style = MaterialTheme.typography.labelMedium)
        }
        val intent = Flame
        var showRules by remember(s.runId) { mutableStateOf(false) }
        if (showRules) AlertDialog(
            onDismissRequest = { showRules = false },
            title = { Text("守护者的技能") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (challenge == null) s.myRisk?.let { risk ->
                        Text("预计造成 ${risk.expectedDamage} 点伤害", color = Flame, style = MaterialTheme.typography.titleLarge)
                        HorizontalDivider()
                    }
                    RaidNightRules()
                    if (challenge != null) s.nextMidnight?.let { midnight ->
                        Text(beijingTime(midnight))
                        Text(s.nightBreakdown())
                    } ?: Text("本场无夜袭")
                }
            },
            confirmButton = { TextButton(onClick = { showRules = false }) { Text("知道了") } }
        )
        Text(attackIntent(s) + "  ›", Modifier.clip(CircleShape).background(intent.copy(alpha = .13f))
            .clickable(onClickLabel = "查看夜袭规则") { showRules = true }
            .padding(horizontal = 12.dp, vertical = 5.dp), color = intent, style = MaterialTheme.typography.labelMedium)
        Box(contentAlignment = Alignment.BottomCenter) {
            GuardianArt(boss.name, s.phase == "active" && (challenge != null || boss.currentHp > 0))
            if (draft != null) Text("点击首领释放攻击",
                Modifier.background(Flame, CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
                color = BattleInk, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun PartyKnight(member: RaidBattleMember, snapshot: RaidBattleSnapshot) {
    val stacks = snapshot.challenge?.inspirationStacks ?: snapshot.effects?.inspirationStacks ?: 0
    if (!member.isMe || member.down || snapshot.phase != "active" || stacks <= 0) {
        KnightArt(if (member.isMe) Lavender else Gold, member.down)
        return
    }
    val bonus = snapshot.challenge?.bonusPercent ?: snapshot.effects?.bonusPercent
    // Keep the badge beside the helmet. Its full width participates in layout before the name.
    Box(Modifier.clearAndSetSemantics {
        contentDescription = "鼓舞 ${stacks} 层" + (bonus?.let { "，攻击伤害提高 $it%" } ?: "")
    }) {
        Box(Modifier.size(48.dp)
            .background(Brush.radialGradient(listOf(Gold.copy(.08f), Gold.copy(.40f), Gold.copy(.02f))), CircleShape)
            .border(1.dp, Gold.copy(.8f), CircleShape), contentAlignment = Alignment.Center) {
            KnightArt(Lavender, false)
        }
        Box(Modifier.padding(start = 40.dp).defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
            .background(Gold, CircleShape).border(1.dp, Panel, CircleShape).padding(horizontal = 3.dp),
            contentAlignment = Alignment.Center) {
            Text(stacks.toString(), color = BattleInk, style = MaterialTheme.typography.labelSmall,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun Party(s: RaidBattleSnapshot, draft: RaidActionDraft?, model: HomeViewModel) {
    val eligible = draft?.let { raidActionTargets(s, it.kind).sortedByDescending { m -> m.isMe } }.orEmpty()
    val tint = when (draft?.kind) { "support" -> Life; "defense" -> Frost; else -> Lavender }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 318.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            s.members.sortedByDescending { it.isMe }.chunked(columns).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { m ->
                        key(m.membershipId) {
                            val aim = draft?.takeIf { m in eligible }
                            val label = aim?.let { "对${m.displayName}释放${actionLabel(it.kind)}" }
                            Surface(Modifier.weight(1f).aim(label, tint, MaterialTheme.shapes.medium,
                                m == eligible.firstOrNull()) {
                                if (aim != null) model.castRaidAction(aim, m.membershipId)
                            }, color = if (aim != null) Color(0xFF342E57) else Panel, shape = MaterialTheme.shapes.medium,
                                border = if (m.isMe) BorderStroke(1.dp, Lavender.copy(.58f)) else null) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        PartyKnight(m, s)
                                        Spacer(Modifier.width(5.dp))
                                        Text(m.displayName, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.labelLarge)
                                        if (m.down || m.isMe) Text(if (m.down) "倒地" else "我",
                                            color = if (m.down) Flame else Lavender, style = MaterialTheme.typography.labelSmall)
                                    }
                                    StatLine(AppSymbol.Plus, m.currentHp, m.maxHp, Life, "生命")
                                    // Shield stacks. The full bar represents one maximum night hit, not a hard cap.
                                    StatLine(AppSymbol.Shield, m.shield, s.shieldCap ?: m.maxHp, Frost, "护盾")
                                    if (aim != null) Text("点击" + skillEffect(s, aim.kind, m), color = tint,
                                        style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatLine(icon: AppSymbol, value: Int, maximum: Int, color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        AppIcon(icon, tint = color, size = 14.dp)
        Meter(value, maximum, color, "$label $value", Modifier.weight(1f).height(6.dp))
        Text(if (icon == AppSymbol.Plus) "$value/$maximum" else "$value", color = color,
            style = MaterialTheme.typography.labelSmall)
    }
}

private fun skillEffect(s: RaidBattleSnapshot, kind: String, target: RaidBattleMember? = null): String {
    val effect = s.effects
    return when (kind) {
        "attack" -> effect?.let { "造成 ${it.attack} 伤害" } ?: "攻击首领"
        "defense" -> effect?.let { "增加 ${it.defense} 护盾" } ?: "抵挡夜袭"
        "support" -> when {
            effect == null -> "治疗受伤队友"
            target == null -> "最多恢复 ${effect.support} 生命"
            else -> "恢复 ${minOf(effect.support, target.maxHp - target.currentHp)} 生命"
        }
        else -> when {
            effect == null -> "复活倒地队友"
            target == null -> "复活至最多 ${effect.rescue} 生命"
            else -> "复活至 ${minOf(effect.rescue, target.maxHp)} 生命"
        }
    }
}

@Composable
private fun Skills(state: RaidBattleState, s: RaidBattleSnapshot, action: RaidActionState, model: HomeViewModel) {
    val canSubmit = !action.submissionBlocked && action.pending == null && action.stage != RaidActionStage.Waiting
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        skills.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { kind ->
                    val enabled = canSubmit && raidActionDisabled(state, kind) == null
                    val selected = enabled && action.draft?.kind == kind
                    val accent = if (!enabled) Quiet.copy(.65f) else when (kind) {
                        "attack" -> Flame
                        "defense" -> Frost
                        "support" -> Life
                        else -> Lavender
                    }
                    val cost = raidActionCost(s, kind)
                    Surface(onClick = {
                        if (selected) model.dismissRaidAction() else model.selectRaidAction(kind, s.runId, s.version)
                    },
                        enabled = enabled, modifier = Modifier.weight(1f),
                        color = if (selected) accent.copy(.32f) else if (enabled) accent.copy(.17f) else Panel,
                        border = if (selected) BorderStroke(2.dp, accent) else BorderStroke(1.dp, accent.copy(if (enabled) .58f else .12f)),
                        shape = MaterialTheme.shapes.medium) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                AppIcon(actionIcon(kind), tint = accent, size = 19.dp)
                                Text(actionLabel(kind), Modifier.weight(1f), color = accent,
                                    style = MaterialTheme.typography.titleSmall)
                                Energy(cost.toString(), "消耗 $cost 行动点", if (enabled) Gold else accent)
                            }
                            Text(skillEffect(s, kind), color = if (enabled) Color.White else accent,
                                style = MaterialTheme.typography.labelMedium)

                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BattleContributions(s: RaidBattleSnapshot) {
    Surface(shape = MaterialTheme.shapes.medium, color = Panel) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                AppIcon(AppSymbol.Trophy, tint = Gold, size = 18.dp)
                Text("团队贡献", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Text(s.teamContribution.toString(), color = Gold, style = MaterialTheme.typography.titleMedium)
            }
            val ranked = s.members.sortedByDescending { it.contribution }
            ranked.forEachIndexed { i, member ->
                val color = when (i) { 0 -> Gold; 1 -> Frost; else -> Lavender }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(24.dp).background(color.copy(.14f), CircleShape), contentAlignment = Alignment.Center) {
                        Text((i + 1).toString(), color = color, style = MaterialTheme.typography.labelMedium)
                    }
                    Text(member.displayName, Modifier.weight(.8f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium)
                    Meter(member.contribution, s.teamContribution, color, "贡献 ${member.contribution}",
                        Modifier.weight(1f).height(7.dp))
                    Text(member.contribution.toString(), color = color, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
