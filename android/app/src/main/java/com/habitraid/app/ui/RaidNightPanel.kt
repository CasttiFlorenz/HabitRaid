package com.habitraid.app.ui

import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.habitraid.app.R
import com.habitraid.app.data.*

fun raidPixelResource(role: String): Int? = when(role) {
    "boss" -> R.drawable.raid_guardian_pixel
    "member" -> R.drawable.raid_adventurer_pixel
    else -> null
}
@Composable
fun RaidPixelPortrait(role: String, description: String) {
    val context = LocalContext.current
    val id = raidPixelResource(role)
    val available = remember(id, context) { id != null && runCatching { context.resources.getDrawable(id, context.theme) }.isSuccess }
    if (available && id != null) Image(painterResource(id), contentDescription = description, modifier = Modifier.size(48.dp))
    else Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
        Text(if(role=="boss") "守" else "队", modifier = Modifier.padding(12.dp))
    }
}
fun raidRiskExplanation(s: RaidBattleSnapshot): String = s.myRiskSummary?.let {
    "${it.businessDate} 共 ${it.totalHabits} 项习惯\n今日已打卡 ${it.checkedToday} 项，预计漏打 ${it.missed} 项\n周目标达标豁免 ${it.weeklyExempt} 项" +
        (it.weeklyTargetMet?.let { met -> "\n本周达标 $met 项，今日已打卡的不重复豁免。" } ?: "")
} ?: "暂无数据不代表没有夜袭风险，请刷新战况。"
fun raidNightExplanation(cause: RaidNightCause): String =
    "漏打 ${cause.missed} 项，周目标豁免 ${cause.weeklyExempt} 项\n基础伤害 ${cause.rawDamage}，护盾实际减免 ${cause.mitigated}\n" +
        "本人实际扣血 ${(cause.hpBefore-cause.hpAfter).coerceAtLeast(0)}，生命 ${cause.hpBefore} → ${cause.hpAfter}"
fun raidYesterdayReport(s: RaidBattleSnapshot): RaidBattleEvent? {
    val yesterday = beijingDateTime(s.serverTime)?.toLocalDate()?.minusDays(1)?.toString() ?: return null
    return raidNightReports(s).firstOrNull { it.businessDate == yesterday }
}
fun raidConfirmationTarget(s: RaidBattleSnapshot, draft: RaidActionDraft): String =
    if (draft.kind == "attack") "目标：${s.boss.name}" else s.members.find { it.membershipId == draft.membershipId }?.let {
        "目标：${it.displayName}${if(it.isMe)"（我）" else ""}，生命 ${it.currentHp}/${it.maxHp}"
    } ?: "请选择实际目标"

/** Keep each value with its label. Narrow devices and large text get two rows. */
@Composable
internal fun RaidStatGrid(vararg stats: Pair<String, Int>) {
    val palette = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val minCell = maxOf(58, stats.maxOf { it.second.toString().length } * 12 + 8)
        val capacity = (maxWidth.value / (minCell * LocalDensity.current.fontScale)).toInt()
        val columns = when {
            capacity >= stats.size -> stats.size
            capacity >= 2 && stats.size == 4 -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            stats.toList().chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (label, number) ->
                        Surface(Modifier.weight(1f).semantics(mergeDescendants = true) {},
                            shape = MaterialTheme.shapes.small, color = palette.surface) {
                            Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(label, style = MaterialTheme.typography.labelSmall,
                                    color = palette.onSurfaceVariant, textAlign = TextAlign.Center)
                                Text(number.toString(), style = MaterialTheme.typography.titleMedium,
                                    color = palette.onPrimaryContainer)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Moonlight() {
    Canvas(Modifier.size(52.dp)) {
        val u = size.minDimension / 52f
        drawCircle(Color(0xFFACA1FE).copy(alpha = .14f))
        drawPath(Path().apply {
            moveTo(25f * u, 8f * u)
            cubicTo(2f * u, 11f * u, 6f * u, 46f * u, 30f * u, 42f * u)
            quadraticTo(39f * u, 41f * u, 43f * u, 31f * u)
            cubicTo(28f * u, 37f * u, 16f * u, 22f * u, 25f * u, 8f * u)
            close()
        }, Color(0xFFFFE8A8))
        drawPath(Path().apply {
            moveTo(35f * u, 9f * u)
            lineTo(37f * u, 16f * u)
            lineTo(42f * u, 18f * u)
            lineTo(37f * u, 20f * u)
            lineTo(35f * u, 27f * u)
            lineTo(33f * u, 20f * u)
            lineTo(28f * u, 18f * u)
            lineTo(33f * u, 16f * u)
            close()
        }, Color(0xFF8CF3D0))
        drawCircle(Color.White, u * 1.5f, Offset(45f * u, 27f * u))
    }
}

/** Both screens present a forecast. Only active battle snapshots include base damage. */
@Composable
internal fun RaidNightCard(time: String, countdown: String? = null, body: @Composable ColumnScope.() -> Unit) {
    val palette = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = palette.primaryContainer) {
        Column {
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.horizontalGradient(listOf(palette.onBackground, palette.onPrimaryContainer)))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(if (countdown == null) "夜袭预估" else "夜袭倒计时",
                        style = MaterialTheme.typography.labelLarge, color = Color.White)
                    if (countdown != null) Text(countdown, color = Color.White,
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleLarge)
                    val displayTime = if (LocalDensity.current.fontScale > 1.15f)
                        time.replace("（北京时间）", "\n北京时间") else time
                    Text(displayTime, color = palette.primaryContainer, style = MaterialTheme.typography.bodySmall)
                }
                Moonlight()
            }
            Column(Modifier.fillMaxWidth().padding(10.dp), content = body)
        }
    }
}

@Composable
internal fun RaidNightForecast(s: RaidBattleSnapshot, now: Long?) {
    val midnight = s.nextMidnight ?: return
    RaidNightCard(beijingTime(midnight), raidCountdown(midnight, now)) {
        val risk = s.myRisk
        when {
            raidIsSpectating(s) -> Text("获救后重新计算夜袭风险")
            risk == null -> Text("本人风险暂不可用，请刷新")
            else -> RaidStatGrid("预计漏打" to risk.missedHabits, "基础伤害" to risk.baseDamage,
                "护盾" to risk.shield, "预计伤害" to risk.expectedDamage)
        }
    }
}

@Composable
internal fun RaidNightReport(s: RaidBattleSnapshot, report: RaidBattleEvent) {
    Text("${report.businessDate ?: beijingTime(report.at)} 已结算", style = MaterialTheme.typography.titleSmall)
    report.myNight?.let { Text(raidNightExplanation(it), style = MaterialTheme.typography.bodyMedium) }
        ?: Text("本人扣血原因未提供，请刷新查询", style = MaterialTheme.typography.bodySmall)
    report.team.forEach { row ->
        val member = s.members.find { it.membershipId == row.membershipId }
        if (member?.isMe == true && report.myNight != null) return@forEach
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(member?.displayName ?: "参战成员", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            AppBadge("生命 ${row.hpBefore} → ${row.hpAfter}", tone = AppTone.Muted)
        }
    }
}

@Composable
internal fun RaidNightRules() {
    Text("北京时间 00:00 结算上一日，跨周先算周日。当天打卡或当周达标的习惯免伤，离线也会结算。",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("行动不会触发反击，防御只抵挡下一次夜袭。",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun RaidNightExplanationPanel(s: RaidBattleSnapshot, onCheckIns: () -> Unit, canLeave: Boolean = true) {
    AppDisclosure("夜袭原因与昨日战报") {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val atRisk = s.phase == "active" && s.nextMidnight != null && !raidIsSpectating(s)
                if (atRisk) {
                    Text(raidRiskExplanation(s), style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(enabled = canLeave, onClick = onCheckIns) { Text("去打卡降低风险") }
                }
                RaidNightRules()
                HorizontalDivider()
                val yesterday = raidYesterdayReport(s)
                if (yesterday == null) Text("暂无昨日战报", style = MaterialTheme.typography.bodyMedium)
                else RaidNightReport(s, yesterday)
            }
        }
    }
}
