package com.habitraid.app.ui

data class RaidRiskContent(val available: Boolean, val deadline: String, val midnight: String,
    val personal: String, val notice: String)

fun raidRiskContent(state: RaidPreparationState): RaidRiskContent {
    val preview = state.readiness?.preview
    if (preview == null) return RaidRiskContent(false, "预计截止时间待查询", "夜袭信息待查询",
        "配置有效且双方确认后可预览夜袭风险", "暂无数据不代表没有夜袭，请刷新预览。")
    val personal = preview.myRisk?.let { (if (it.missedHabits > 0) "本人预计漏打 ${it.missedHabits} 项，" else "") +
        "预计夜袭伤害 ${it.nightDamage}，当前预览护盾 ${it.shield}" }
        ?: if (preview.nextMidnight == null) "截止前无夜袭" else "本人夜袭风险暂不可用，请刷新预览"
    return RaidRiskContent(true, "现在开战，预计截止时间\n${beijingTime(preview.endsAt)}",
        if (preview.nextMidnight == null) "本场无夜袭"
        else beijingTime(preview.nextMidnight), personal,
        if ((preview.myRisk?.missedHabits ?: 0) > 0) "预估伤害不代表已扣血，打卡后返回并刷新。"
        else "夜袭伤害由难度决定，护盾可抵扣伤害。")
}
