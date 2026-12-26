package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.RaidAffordability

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

@Composable
fun RaidRiskPreviewPanel(state: RaidPreparationState, model: HomeViewModel, onCheckIns: () -> Unit) {
    val content = raidRiskContent(state)
    val preview = state.readiness?.preview
    if (state.saved != null) {
        val risk = preview?.myRisk
        if (preview?.nextMidnight != null && risk != null) {
            RaidNightCard(content.midnight) {
                Box(Modifier.clearAndSetSemantics { contentDescription = content.personal }) {
                    RaidStatGrid("护盾" to risk.shield, "预计伤害" to risk.nightDamage)
                }
            }
        } else AppBadge(content.personal, tone = AppTone.Muted, symbol = AppSymbol.Clock)
    }
    AppDisclosure("开战属性与夜袭规则") {
        if (preview != null) {
            Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val difficulty = state.saved?.difficulty?.let(::raidDifficultyLabel) ?: "待保存"
                    AppSectionTitle("Boss 属性", symbol = AppSymbol.Shield) { AppBadge("难度：$difficulty") }
                    RaidStatGrid("生命" to preview.bossMaxHp, "防御" to preview.bossDefense)
                    preview.characters.forEach { character ->
                        val member = state.roster.firstOrNull { it.membershipId == character.membershipId }
                        val name = member?.nickname?.ifBlank { null } ?: "参战成员"
                        Text(if (member?.isMe == true) "$name（我）" else name,
                            style = MaterialTheme.typography.titleSmall)
                        RaidStatGrid("等级" to character.level, "生命" to character.maxHp,
                            "攻击" to character.attack, "防御" to character.defense)
                    }
                }
            }
        }
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (content.available) {
                    Text(content.deadline, style = MaterialTheme.typography.bodyMedium)
                    if (preview?.nextMidnight == null || preview.myRisk == null || state.saved == null)
                        Text(content.midnight, style = MaterialTheme.typography.bodyMedium)
                }
                if (state.saved == null) Text(content.personal, style = MaterialTheme.typography.bodyMedium)
                if (!content.available || preview?.myRisk != null) {
                    Text(content.notice, style = MaterialTheme.typography.bodySmall)
                }
                RaidNightRules()

            }
        }
        RaidHeaderRow({
            Button(enabled = !state.busy, modifier = Modifier.fillMaxWidth(), onClick = onCheckIns) { Text("返回首页打卡") }
        }) {
            if (state.saved != null) AppRefreshButton("刷新风险预览", !state.busy, model::refreshRaidReadiness, state.busy)
        }
    }
}

@Composable
private fun RaidAffordabilitySummary(costs: RaidAffordability) {
    val abilities = mapOf("攻击" to costs.attack, "防御" to costs.defense, "支援" to costs.support, "救援" to costs.rescue)
    val missing = abilities.filterValues { !it }.keys
    when (missing.size) {
        0 -> AppBadge("所有技能均可支付", tone = AppTone.Success, symbol = AppSymbol.Coin)
        abilities.size -> AppBadge("行动点不足，仍可开战", tone = AppTone.Gold, symbol = AppSymbol.Coin)
        else -> AppBadge("${missing.joinToString("、")}行动点不足，仍可开战", tone = AppTone.Gold, symbol = AppSymbol.Coin)
    }
}
