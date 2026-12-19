package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun beijingRaidTime(raw: String?): String = raw?.let {
    runCatching { DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(
        OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.of("Asia/Shanghai"))) + "（北京时间）" }
        .getOrDefault("时间暂不可用，请刷新")
} ?: "时间待查询"

data class RaidRiskContent(val available: Boolean, val deadline: String, val midnight: String,
    val personal: String, val notice: String)

fun raidRiskContent(state: RaidPreparationState): RaidRiskContent {
    val preview = state.readiness?.preview
    if (preview == null) return RaidRiskContent(false, "预计截止时间待查询", "夜袭信息待查询",
        "双方确认且配置有效后可查看本场属性与本人风险", "请刷新预览；暂无数据不代表没有夜袭。")
    val personal = preview.myRisk?.let { "本人预计漏打 ${it.missedHabits} 项 · 预计夜袭伤害 ${it.nightDamage} · 当前预览护盾 ${it.shield}" }
        ?: if (preview.nextMidnight == null) "截止前无夜袭，不计算本人漏打伤害" else "本人风险未提供；不展示或推测队友的漏打明细"
    return RaidRiskContent(true, "按当前时刻开场，预计截止：${beijingRaidTime(preview.endsAt)}",
        if (preview.nextMidnight == null) "本场截止前没有北京时间午夜，本场无夜袭"
        else "下次夜袭：${beijingRaidTime(preview.nextMidnight)}", personal,
        "这是随打卡变化的预计伤害，不代表已扣血；打卡后返回并刷新。实际截止时间以开战后场次为准。")
}

@Composable
fun RaidRiskPreviewPanel(state: RaidPreparationState, model: HomeViewModel, onCheckIns: () -> Unit) {
    val content = raidRiskContent(state)
    if(state.saved!=null)Text(content.personal,style=MaterialTheme.typography.bodyMedium)
    AppDisclosure("开战属性与夜袭规则") {
            Text("Habits守护者 · 开战与午夜风险", style = MaterialTheme.typography.titleLarge)
            Text("难度：${state.saved?.difficulty?.let(::raidDifficultyLabel) ?: "待保存"}")
            state.readiness?.preview?.let { preview ->
                Text("Boss 生命 ${preview.bossMaxHp} · 防御 ${preview.bossDefense}")
                Text("双方角色属性", style = MaterialTheme.typography.titleMedium)
                preview.characters.forEach { character ->
                    val member = state.roster.firstOrNull { it.membershipId == character.membershipId }
                    Text("${member?.nickname?.ifBlank { null } ?: "参战成员"}${if (member?.isMe == true) " · 我" else ""}",
                        style = MaterialTheme.typography.titleMedium)
                    Text("等级 ${character.level} · 生命 ${character.maxHp} · 攻击 ${character.attack} · 防御 ${character.defense}")
                }
            }
            Text(content.deadline)
            Text(content.midnight, style = MaterialTheme.typography.titleMedium)
            Text(content.personal)
            Text(content.notice)
            Text("北京时间 00:00 逐人结算上一日漏打。当日已打卡、该周已达标的习惯豁免；跨周先算周日，漏打为 0 不扣血。")
            Text("玩家行动不触发反击；防御抵挡下一次夜袭，离线照常结算。")
            state.readiness?.canAfford?.let {
                fun label(value: Boolean) = if (value) "可支付" else "行动点不足"
                Text("本人支付能力：攻击${label(it.attack)}、防御${label(it.defense)}、支援${label(it.support)}、救援${label(it.rescue)}。余额不足不阻止开战。")
            }
            OutlinedButton(enabled = !state.busy && state.saved != null, modifier = Modifier.fillMaxWidth(),
                onClick = model::refreshRaidReadiness) { Text("刷新风险预览") }
            Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(), onClick = onCheckIns) { Text("返回首页打卡") }
    }
}
