package com.habitraid.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.RaidChallenge

internal fun raidChallengeSummary(challenge: RaidChallenge): String =
    "${raidDifficultyLabel(challenge.difficulty)} · 每日夜袭 ${challenge.nightDamage} 点 · 经验 ${challenge.experiencePercent}%"

@Composable
internal fun RaidChallengeComparison(challenges: List<RaidChallenge>, selected: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        challenges.forEach { challenge ->
            Text(raidChallengeSummary(challenge),
                color = if (challenge.difficulty == selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun RaidChallengeRules() {
    Text("限时积累个人贡献，到期或全员倒下时结算。个人经验 = 累计贡献 × 难度倍率。")
    Text("每日 00:00 对存活成员发动夜袭，先抵扣护盾，伤害最低为 0。")
}
