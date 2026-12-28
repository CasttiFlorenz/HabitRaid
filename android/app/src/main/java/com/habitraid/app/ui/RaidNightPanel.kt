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

@Composable
internal fun RaidNightRules(showDamage: Boolean = true) {
    RaidRule(AppSymbol.Spark, "鼓舞", "每项习惯当日首次达标时获得 1 层，每层提升 10% 攻击伤害。上限 5 层，每日 00:00 重置。")
    val damage = if (showDamage) "普通 3 点，困难 8 点。" else ""
    RaidRule(AppSymbol.Shield, "夜袭", "每日 00:00，守护者对全体存活成员造成固定伤害，护盾优先抵扣。$damage")
}
