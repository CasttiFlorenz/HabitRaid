package com.habitraid.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.habitraid.app.R
import com.habitraid.app.data.*
import java.time.OffsetDateTime
import java.time.ZoneId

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
    "${it.businessDate} 本人共 ${it.totalHabits} 项责任：今日已打卡 ${it.checkedToday} 项，周目标达标豁免 ${it.weeklyExempt} 项，预计漏打 ${it.missed} 项。" +
        (it.weeklyTargetMet?.let { met -> "已完成周目标 $met 项；今日已打卡的习惯不重复计入周豁免。" } ?: "")
} ?: "本人责任统计暂不可用，请刷新；暂无数据不代表没有夜袭风险。"
fun raidNightExplanation(cause: RaidNightCause): String =
    "本人实际结算：漏打 ${cause.missed} 项，周目标豁免 ${cause.weeklyExempt} 项；基础伤害 ${cause.rawDamage}，护盾实际减免 ${cause.mitigated}，实际扣血 ${(cause.hpBefore-cause.hpAfter).coerceAtLeast(0)}。生命 ${cause.hpBefore} → ${cause.hpAfter}。"
fun raidYesterdayReport(s: RaidBattleSnapshot): RaidBattleEvent? {
    val yesterday = s.serverTime?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDate().minusDays(1).toString() }.getOrNull() } ?: return null
    return raidNightReports(s).firstOrNull { it.businessDate == yesterday }
}
fun raidConfirmationTarget(s: RaidBattleSnapshot, draft: RaidActionDraft): String =
    if (draft.kind == "attack") "目标：${s.boss.name}" else s.members.find { it.membershipId == draft.membershipId }?.let {
        "目标：${it.displayName}${if(it.isMe)" · 我" else ""}，生命 ${it.currentHp}/${it.maxHp}"
    } ?: "请选择实际目标"

@Composable
fun RaidNightExplanationPanel(s: RaidBattleSnapshot, onCheckIns: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("夜袭原因与昨日战报", style = MaterialTheme.typography.titleMedium)
            Text(if(raidIsSpectating(s)) "本人已倒地，救援后重新计算本人责任与夜袭风险。" else raidRiskExplanation(s))
            Text("完成今日打卡或当周目标可豁免对应习惯；北京时间 00:00 结算上一日，跨周先算周日。行动不触发反击，防御用于下一次夜袭。", style = MaterialTheme.typography.bodySmall)
            val yesterday = raidYesterdayReport(s)
            if (yesterday == null) Text("近期记录中暂无昨日已结算战报") else {
                Text("${yesterday.businessDate} · 已实际结算")
                yesterday.myNight?.let { Text(raidNightExplanation(it)) } ?: Text("本人扣血原因未提供，请刷新查询")
                yesterday.team.forEach { row ->
                    Text("${s.members.find { it.membershipId==row.membershipId }?.displayName ?: "参战成员"}：生命 ${row.hpBefore} → ${row.hpAfter}")
                }
            }
            Text("以上为文字说明，关闭动画仍可查看；队友仅展示公开生命、护盾和贡献。", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onCheckIns) { Text("去打卡降低风险") }
        }
    }
}
