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

internal fun RaidReport.experienceLine(): String {
    val amount = reward?.experience?.amount ?: return "结算中"
    return experiencePercent?.let { "$myContribution 贡献 × $it% = $amount 经验" } ?: "+$amount 经验"
}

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
    val title = result?.let { report ->
        when {
            report.experiencePercent == null -> raidReportReason(report.reason)
            report.reason == "Timeout" -> "挑战到期"
            report.reason == "Wipe" -> "全员倒下"
            else -> raidReportReason(report.reason)
        }
    } ?: when (state.stage) {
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
    closeLabel: String = "返回首页", squadName: String? = null) {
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
        AppSectionTitle("团队贡献榜", symbol = AppSymbol.Trophy)
        HabitGroup {
            if (report.ranking.isEmpty()) Text("暂无排名")
            report.ranking.forEach { member ->
                val rank = report.ranking.indexOfFirst { it.contribution == member.contribution } + 1
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppBadge(rank.toString(), tone = if (rank == 1) AppTone.Primary else AppTone.Muted)
                    Text(member.name + if (member.isMe) "（我）" else "", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall)
                    Text(member.contribution.toString(), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        val reward = content.reward
        AppSectionTitle("经验收入", symbol = AppSymbol.Spark)
        HabitGroup {
            Text(report.experienceLine(),
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        }
        AppSectionTitle("物品收入", symbol = AppSymbol.Leaf)
        HabitGroup {
            if (reward == null) Text("结算中")
            else if (reward.items.isEmpty()) Text("未获得物品")
            else reward.items.forEach { item ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val image = ownedProfileItemResource(item.resource)
                    if (image != null) Image(painterResource(image), null, Modifier.size(40.dp))
                    else AppIcon(AppSymbol.Trophy)
                    Text(item.name, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
