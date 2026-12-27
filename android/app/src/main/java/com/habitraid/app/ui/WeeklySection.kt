package com.habitraid.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.habitraid.app.data.WeeklyMetric
import java.time.LocalDate
import com.habitraid.app.data.WeeklyReading
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

// Reports saved before suggestedTarget only carry the model's written recommendation.
private val legacyKeepGoal = Regex("(?:保持|维持|沿用)(?:当前|现有|原有|原|目前|既定)(?:的)?(?:目标|频率|次数|天数)")

internal fun WeeklyMetric.frequencyLabel(suggestedTarget: Int? = null, legacyAdvice: String = ""): String {
    val goal = target.coerceAtLeast(1)
    val proposed = suggestedTarget?.takeIf { it > 0 && (unit != "天" || it <= 7) }
        ?: if (legacyKeepGoal.containsMatchIn(legacyAdvice)) goal else completed.coerceIn(1, goal)
    return if (completed >= goal || proposed == goal) "建议保持：每周 $goal $unit"
        else "建议调整为：每周 $proposed $unit"
}

private val weekFormat = DateTimeFormatter.ofPattern("M月d日")
private fun WeeklyMetric.fraction() = (completed.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f)
@Composable
internal fun WeeklySection(state: ReadingState) {
    val week = state.reportWeek
    val current = week == monday()
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("${week.year}年  ${week.format(weekFormat)} — ${week.plusDays(6).format(weekFormat)}",
            style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp))
        if (state.busy && state.report == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.message?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
        val report = state.report ?: return@Column
        val rows = report.metrics.sortedByDescending { it.fraction() }
        if (rows.isEmpty()) {
            val label = when {
                current -> "本周暂无记录"
                report.status == "Generating" -> "周报生成中"
                report.status == "Unavailable" -> "该周暂无周报"
                else -> "该周暂无记录"
            }
            Text(label, color = colors.onSurfaceVariant)
        } else {
            val score = (rows.map { it.fraction() }.average() * 100).roundToInt()
            val met = rows.count { it.completed >= it.target }
            val title = "已达标 $met / ${rows.size} 项"
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(Color(0xff5845d6),Color(0xff30295d))))) {
                Canvas(Modifier.matchParentSize()) {
                    val center = Offset(size.width * .85f,size.height * .22f)
                    listOf(.18f,.26f,.35f).forEach { drawCircle(Color.White.copy(alpha=.055f),size.width*it,center) }
                }
                Column(Modifier.padding(22.dp)) {
                    Text("目标平均完成率",color=Color.White.copy(alpha=.84f),fontSize=14.sp)
                    Text("$score%",color=Color.White,fontSize=46.sp,lineHeight=56.sp,fontWeight=FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(title,color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=19.sp)
                }
            }
            AppSectionTitle(if (current) "本周进度" else "习惯回顾", symbol = AppSymbol.Records)
            HabitGroup {
                rows.forEach { m ->
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(m.name,Modifier.weight(1f),fontWeight=FontWeight.Medium)
                        Text("${m.completed} / ${m.target} ${m.unit}",color=colors.onSurfaceVariant,fontSize=14.sp)
                    }
                    LinearProgressIndicator(progress={m.fraction()},modifier=Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(8.dp)),
                        color=if(m.completed>=m.target) Color(0xff168777) else colors.primary,trackColor=colors.surfaceVariant)
                }
            }
        }
        if (current) {
            state.previousReport?.let { WeeklyAdvice(it, week.minusWeeks(1), true) }
        } else if (rows.isNotEmpty()) {
            WeeklyAdvice(report, week, false)
        }
    }
}

@Composable
private fun WeeklyAdvice(report: WeeklyReading, week: LocalDate, current: Boolean) {
    val colors = MaterialTheme.colorScheme
    val rows = report.metrics.filter { !report.advice[it.id].isNullOrBlank() }.sortedBy { it.fraction() }
    if (report.status != "Completed" || rows.isEmpty()) {
        Text(when (report.status) {
            "Generating" -> "周报生成中"
            "Failed" -> "本期建议暂不可用"
            else -> if (current) "上周暂无建议" else "本期暂无建议"
        }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        return
    }
    AppSectionTitle(if (current) "本周建议" else "下周建议", symbol = AppSymbol.Spark)
    if (current) Text("依据 ${week.format(weekFormat)} — ${week.plusDays(6).format(weekFormat)} 周报",
        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    HabitGroup {
        rows.forEachIndexed { index, metric ->
            if (index > 0) HorizontalDivider(color = colors.surfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(metric.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                AppBadge(metric.frequencyLabel(report.suggestedTargets[metric.id], report.advice.getValue(metric.id)))
            }
            Text(report.advice.getValue(metric.id).trim(), style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant)
        }
    }
}
