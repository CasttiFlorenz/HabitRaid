package com.habitraid.app.data

import org.json.JSONObject

data class RaidBattleBoss(val name: String, val currentHp: Int, val maxHp: Int, val defense: Int)
data class RaidBattleMember(val membershipId: String, val displayName: String, val isMe: Boolean,
    val currentHp: Int, val maxHp: Int, val down: Boolean, val canRescue: Boolean,
    val contribution: Long, val shield: Int, val rescuesRemaining: Int, val rescueBlockedReason: String?)
data class RaidBattleActions(val attack: Boolean, val defense: Boolean, val support: Boolean, val rescue: Boolean)
data class RaidBattleRisk(val missedHabits: Int, val baseDamage: Int, val shield: Int, val expectedDamage: Int)
data class RaidNightMember(val membershipId: String, val hpBefore: Int, val hpAfter: Int)
data class RaidNightCause(val missed: Int, val weeklyExempt: Int, val rawDamage: Int, val mitigated: Int, val hpBefore: Int, val hpAfter: Int)
data class RaidRiskSummary(val businessDate: String, val totalHabits: Int, val checkedToday: Int, val weeklyExempt: Int, val missed: Int, val weeklyTargetMet: Int? = null)
data class RaidBattleEvent(val kind: String, val at: String, val version: Int?, val actorMembershipId: String?,
    val targetMembershipId: String?, val amount: Int?, val businessDate: String?, val team: List<RaidNightMember>, val myNight: RaidNightCause? = null)
data class RaidSkillEffects(val attack: Int, val defense: Int, val support: Int, val rescue: Int,
    val inspirationStacks: Int? = null, val bonusPercent: Int? = null)
data class BattleChallenge(val version: Int, val remainingSeconds: Long, val myContribution: Long,
    val inspirationStacks: Int, val bonusPercent: Int, val expectedAttack: Int, val nightDamage: Int,
    val experiencePercent: Int)

data class RaidBattleSnapshot(val runId: String, val version: Int, val phase: String, val endsAt: String,
    val endReason: String?, val boss: RaidBattleBoss, val members: List<RaidBattleMember>,
    val teamContribution: Long, val myBalance: Long, val costs: RaidCosts, val actions: RaidBattleActions,
    val nextMidnight: String?, val myRisk: RaidBattleRisk?, val recentEvents: List<RaidBattleEvent>,
    val serverTime: String? = null, val myRiskSummary: RaidRiskSummary? = null,
    val effects: RaidSkillEffects? = null, val shieldCap: Int? = null, val challenge: BattleChallenge? = null)

interface RaidBattleRepository {
    suspend fun raidBattle(token: String, squadId: String, runId: String): RaidBattleSnapshot
}

internal fun parseRaidBattle(raw: String): RaidBattleSnapshot {
    val root = JSONObject(raw)
    fun JSONObject.text(key: String) = if (isNull(key)) null else getString(key)
    fun JSONObject.number(key: String) = if (isNull(key)) null else getInt(key)
    val boss = root.getJSONObject("boss")
    val members = root.getJSONArray("members")
    val costs = root.getJSONObject("costs")
    val actions = root.getJSONObject("actions")
    val risk = root.optJSONObject("myRisk")
    val events = root.getJSONArray("recentEvents")
    val summary = root.optJSONObject("myRiskSummary")
    return RaidBattleSnapshot(root.getString("runId"), root.getInt("version"), root.getString("phase"),
        root.getString("endsAt"), root.text("endReason"),
        RaidBattleBoss(boss.getString("name"), boss.getInt("currentHp"), boss.getInt("maxHp"), boss.getInt("defense")),
        List(members.length()) { i -> members.getJSONObject(i).let { m ->
            RaidBattleMember(m.getString("membershipId"), m.getString("displayName"), m.getBoolean("isMe"),
                m.getInt("currentHp"), m.getInt("maxHp"), m.getBoolean("down"), m.getBoolean("canRescue"),
                m.getLong("contribution"), m.optInt("shield", 0), m.optInt("rescuesRemaining", 0), m.text("rescueBlockedReason")) } },
        root.getLong("teamContribution"), root.getLong("myBalance"),
        RaidCosts(costs.getInt("attack"), costs.getInt("defense"), costs.getInt("support"), costs.getInt("rescue"), costs.getString("unit")),
        RaidBattleActions(actions.getBoolean("attack"), actions.getBoolean("defense"), actions.getBoolean("support"), actions.getBoolean("rescue")),
        root.text("nextMidnight"), risk?.let { RaidBattleRisk(it.getInt("missedHabits"), it.getInt("baseDamage"),
            it.getInt("shield"), it.getInt("expectedDamage")) },
        List(events.length()) { i -> events.getJSONObject(i).let { e ->
            val team = e.optJSONArray("team")
            RaidBattleEvent(e.getString("kind"), e.getString("at"), e.number("version"), e.text("actorMembershipId"),
                e.text("targetMembershipId"), e.number("amount"), e.text("businessDate"),
                if (team == null) emptyList() else List(team.length()) { j -> team.getJSONObject(j).let {
                    RaidNightMember(it.getString("membershipId"), it.getInt("hpBefore"), it.getInt("hpAfter")) } },
                e.optJSONObject("myNight")?.let { RaidNightCause(it.getInt("missed"), it.getInt("weeklyExempt"), it.getInt("rawDamage"),
                    it.getInt("mitigated"), it.getInt("hpBefore"), it.getInt("hpAfter")) }) } }, root.text("serverTime"),
        summary?.let { RaidRiskSummary(it.getString("businessDate"), it.getInt("totalHabits"), it.getInt("checkedToday"), it.getInt("weeklyExempt"), it.getInt("missed"), it.number("weeklyTargetMet")) },
        root.optJSONObject("effects")?.let { RaidSkillEffects(it.getInt("attack"), it.getInt("defense"),
            it.getInt("support"), it.getInt("rescue"), it.number("inspirationStacks"), it.number("bonusPercent")) }, root.number("shieldCap"),
        root.optJSONObject("challenge")?.let { c ->
            BattleChallenge(c.getInt("version"), c.getLong("remainingSeconds"), c.getLong("myContribution"),
                c.getInt("inspirationStacks"), c.getInt("bonusPercent"), c.getInt("expectedAttack"),
                c.getInt("nightDamage"), c.getInt("experiencePercent"))
        })
}
