package com.habitraid.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.RaidReport
import com.habitraid.app.data.RaidReportReward

internal data class ReportContent(val title: String, val result: RaidReport?, val reward: RaidReportReward?) {
    val levelChange: String? get() {
        val xp = reward?.experience ?: return null
        val before = xp.levelBefore ?: return null
        val after = xp.levelAfter ?: return null
        return if (after > before) "等级 $before → $after" else null
    }
    val noReward: String? get() = reward?.noRewardReason?.let(::raidNoRewardReason)
    val share: Float? get() = result?.takeIf { it.teamContribution > 0 }?.let {
        (it.myContribution.toFloat() / it.teamContribution).coerceIn(0f, 1f)
    }
}

internal fun reportContent(state: RaidReportState): ReportContent {
    val result = state.report?.takeIf {
        it.runId == state.runId && state.stage in setOf(RaidReportStage.Completed, RaidReportStage.Settling)
    }
    val title = result?.let { raidReportReason(it.reason) } ?: when (state.stage) {
        RaidReportStage.Failed -> "报告读取失败"
        RaidReportStage.Denied -> "无法查看本场报告"
        RaidReportStage.NotEnded -> "战斗尚未结束"
        else -> "正在读取"
    }
    val reward = result?.reward?.takeIf { state.stage == RaidReportStage.Completed && result.phase == "completed" }
    return ReportContent(title, result, reward)
}

fun raidReportCanViewProfile(state: RaidReportState) = reportContent(state).reward != null

@Composable
fun RaidReportPanel(state: RaidReportState, onRefresh: () -> Unit, onClose: () -> Unit,
    onProfile: () -> Unit, onHall: () -> Unit, closeLabel: String = "返回首页", squadName: String? = null) {
    val content = reportContent(state)
    AppPageHeader("副本结算", onClose, closeLabel) {
        if (state.stage in setOf(RaidReportStage.Settling, RaidReportStage.Failed))
            AppRefreshButton("刷新结算报告", !state.loading, onRefresh, state.loading)
    }
    val report = content.result
    if (report == null) {
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        else AppEmptyState(AppSymbol.Shield, content.title)
    } else {
        val victory = report.reason == "Victory"
        RaidBanner(victory = victory) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(shape = CircleShape, color = LocalContentColor.current.copy(alpha = .15f)) {
                    AppIcon(if (victory) AppSymbol.Trophy else AppSymbol.Flag, modifier = Modifier.padding(12.dp),
                        tint = if (victory) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surface,
                        size = 34.dp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    squadName?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                    Text(content.title, style = MaterialTheme.typography.headlineMedium)
                    Text(beijingTime(report.endedAtUtc), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (content.reward != null) RewardCard(content)
        else AppBadge("奖励结算中", tone = AppTone.Muted, symbol = AppSymbol.Clock)
        ContributionCard(content)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppSecondaryButton(onClick = onHall, modifier = Modifier.weight(1f)) { Text("副本大厅") }
        if (content.reward != null)
            AppButton(onClick = onProfile, modifier = Modifier.weight(1f)) { Text("我的资料") }
    }
}

@Composable
private fun RewardCard(content: ReportContent) {
    val reward = content.reward ?: return
    val colors = MaterialTheme.colorScheme
    val empty = reward.experience.amount == 0L && reward.items.isEmpty()
    Surface(shape = MaterialTheme.shapes.large, color = if (empty) colors.surfaceVariant else colors.tertiaryContainer,
        contentColor = if (empty) colors.onSurfaceVariant else colors.onTertiaryContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppIcon(AppSymbol.Spark)
                Text(if (empty) content.noReward ?: "本场无奖励" else "+${reward.experience.amount} 经验",
                    Modifier.weight(1f), style = if (empty) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge)
                content.levelChange?.let { AppBadge(it, tone = AppTone.Success) }
            }
            reward.items.forEach { item ->
                Surface(shape = MaterialTheme.shapes.medium, color = colors.surface.copy(alpha = .72f)) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val resource = ownedProfileItemResource(item.resource)
                        if (resource == null) AppIcon(AppSymbol.Trophy, tint = colors.tertiary)
                        else Image(painterResource(resource), null, Modifier.size(32.dp))
                        Text(item.name, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun ContributionCard(content: ReportContent) {
    val report = content.result ?: return
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f).clearAndSetSemantics {
                    contentDescription = "我的贡献 ${report.myContribution}"
                }) {
                    Text("我的贡献", style = MaterialTheme.typography.labelLarge)
                    Text(report.myContribution.toString(), color = colors.primary, style = MaterialTheme.typography.headlineSmall)
                }
                Column(Modifier.weight(1f).clearAndSetSemantics {
                    contentDescription = "全队贡献 ${report.teamContribution}"
                }, horizontalAlignment = Alignment.End) {
                    Text("全队贡献", style = MaterialTheme.typography.labelLarge)
                    Text(report.teamContribution.toString(), style = MaterialTheme.typography.headlineSmall)
                }
            }
            content.share?.let {
                LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = colors.primary, trackColor = colors.primaryContainer)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("首领生命 ${report.finalBossHp}", Modifier.weight(1f), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
                report.myFinalHp?.let {
                    Text("我的生命 $it", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
