package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.time.OffsetDateTime
import java.util.Locale

internal fun BattleChallenge.attackSummary() =
    "鼓舞 $inspirationStacks 层 +$bonusPercent% · 预计攻击 $expectedAttack"

internal fun RaidBattleSnapshot.nightBreakdown(): String {
    val base = challenge?.nightDamage ?: return "夜袭信息待同步"
    val risk = myRisk ?: return "基础伤害 $base 点，个人抵扣待同步"
    return "基础 $base 点 · 护盾抵扣 ${minOf(base, risk.shield)} 点 · 盾后 ${risk.expectedDamage} 点"
}

fun raidInstant(raw: String?): Long? = raw?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
fun raidCountdown(deadline: String?, serverNow: Long?, ended: Boolean = false): String {
    if (ended) return "已结束"
    val end = raidInstant(deadline) ?: return "等待服务端时间"
    val now = serverNow ?: return "正在校时"
    val seconds = ((end - now).coerceAtLeast(0) + 999) / 1000
    if (seconds == 0L) return "等待服务端结算"
    return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}
fun raidNightReports(snapshot: RaidBattleSnapshot): List<RaidBattleEvent> = snapshot.recentEvents
    .filter { it.kind == "night" }.sortedByDescending { it.version ?: -1 }
    .distinctBy { it.businessDate ?: it.at }.sortedByDescending { it.businessDate ?: it.at }

fun raidActionCost(snapshot: RaidBattleSnapshot, kind: String) = when (kind) {
    "attack" -> snapshot.costs.attack; "defense" -> snapshot.costs.defense; "support" -> snapshot.costs.support; "rescue" -> snapshot.costs.rescue; else -> Int.MAX_VALUE
}
fun raidActionTargets(snapshot: RaidBattleSnapshot, kind: String): List<RaidBattleMember> = when (kind) {
    "defense" -> snapshot.members.filter { !it.down }
    "support" -> snapshot.members.filter { !it.isMe && !it.down && it.currentHp < it.maxHp }
    "rescue" -> snapshot.members.filter { !it.isMe && it.down && it.rescuesRemaining > 0 &&
        (it.canRescue || it.rescueBlockedReason == "insufficient_action_points") }
    else -> emptyList()
}
fun raidActionDisabled(state: RaidBattleState, kind: String): String? {
    val s = state.snapshot ?: return "战况尚未取得"
    if (state.connection != RaidConnectionStatus.Live || state.message != null || state.refreshing) return "请先恢复连接并刷新战况"
    if (s.phase != "active") return "本场已结束"
    val now = state.serverNowMillis ?: return "正在校准服务端时间"
    val end = raidInstant(s.endsAt) ?: return "截止时间无效，请刷新"
    if (now >= end) return "已到截止时间，等待服务端结算"
    if (s.members.none { it.isMe && !it.down }) return "本人已倒地，不能行动"
    if (s.myBalance < raidActionCost(s, kind)) return "行动点不足"
    if (kind == "support" && raidActionTargets(s, kind).isEmpty()) return "没有受伤且存活的队友"
    if (kind == "rescue" && raidActionTargets(s, kind).isEmpty()) return "没有可救援队友，或救援次数已耗尽"
    val allowed = when (kind) { "attack" -> s.actions.attack; "defense" -> s.actions.defense; "support" -> s.actions.support; "rescue" -> s.actions.rescue; else -> false }
    return if (allowed) null else "当前状态不允许此行动，请刷新"
}

fun raidIsSpectating(s: RaidBattleSnapshot) = s.members.any { it.isMe && it.down }
fun raidSpectatorMessage(s: RaidBattleSnapshot): String {
    val remaining=s.members.firstOrNull{it.isMe}?.rescuesRemaining ?: 0
    return "倒地期间不能行动，仍会同步队友战况。" +
        if(remaining>0) "本场剩余可被救援 $remaining 次，等待队友救援后恢复操作。" else "本场救援次数已耗尽，可继续观战。"
}
fun raidRescueStatus(member: RaidBattleMember): String = when {
    member.rescuesRemaining <= 0 -> "救援次数已耗尽"
    member.rescueBlockedReason == "insufficient_action_points" -> "行动点不足，可打卡补点后返回"
    member.canRescue -> "可以救援"
    member.rescueBlockedReason == "raid_ended" -> "本场已结束"
    member.rescueBlockedReason == "raid_character_down" -> "本人倒地，无法救援"
    else -> "暂不可救援，请刷新战况"
}
