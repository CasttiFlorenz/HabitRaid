package com.habitraid.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.RaidChallenge

internal fun raidExperienceMultiplier(percent: Int): String =
    "×" + percent.toBigDecimal().movePointLeft(2).stripTrailingZeros().toPlainString()

internal fun raidChallengeSummary(challenge: RaidChallenge): String =
    "夜袭伤害 ${challenge.nightDamage} 点，经验倍率 ${raidExperienceMultiplier(challenge.experiencePercent)}"

@Composable
internal fun RaidChallengeComparison(
    challenges: List<RaidChallenge>, selected: String?, enabled: Boolean, onSelect: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        challenges.forEach { challenge ->
            val active = challenge.difficulty == selected
            val label = raidDifficultyLabel(challenge.difficulty)
            Surface(Modifier.weight(1f).fillMaxHeight(), shape = MaterialTheme.shapes.large,
                color = if (active) colors.primaryContainer else colors.surface,
                border = if (active) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outlineVariant)) {
                Column(Modifier.fillMaxSize()
                    .selectable(active, enabled = enabled, role = Role.RadioButton) { onSelect(challenge.difficulty) }
                    .clearAndSetSemantics { contentDescription = "$label，${raidChallengeSummary(challenge)}" }
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        RadioButton(active, onClick = null, enabled = enabled, modifier = Modifier.size(20.dp))
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                    DifficultyMetric("夜袭伤害", "${challenge.nightDamage} 点")
                    DifficultyMetric("经验倍率", raidExperienceMultiplier(challenge.experiencePercent))
                }
            }
        }
    }
}

@Composable
private fun DifficultyMetric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
internal fun RaidRule(symbol: AppSymbol, title: String, body: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppIcon(symbol, tint = MaterialTheme.colorScheme.primary, size = 20.dp)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun RaidChallengeRules() {
    RaidNightRules(showDamage = false)
    RaidRule(AppSymbol.Trophy, "贡献结算", "造成的伤害、实际治疗量和护盾抵扣量计入贡献。时间耗尽或全员倒下时结算。\n个人经验 = 个人贡献 × 经验倍率")
}
