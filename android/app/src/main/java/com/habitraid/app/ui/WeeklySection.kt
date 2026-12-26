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
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal fun WeeklyMetric.frequencyLabel(current: Boolean): String {
    if (current) return "本周目标：$target $unit"
    val suggested = completed.coerceAtLeast(1).coerceAtMost(target.coerceAtLeast(1))
    return if (suggested == target) "建议维持：每周 $target $unit"
    else "建议调整为：每周 $suggested $unit"
}

private val weekFormat = DateTimeFormatter.ofPattern("M月d日")
private fun WeeklyMetric.fraction() = (completed.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f)
private fun WeeklyMetric.schedule(): String = when {
    unit == "次" -> "完成后即拍即传，预留队友审核时间。"
    "睡前" in name || "阅读" in name -> "睡前留出固定的阅读时间，将手机调至免打扰。"
    "喝水" in name -> "前一晚在桌上备好水，起床洗漱后完成。"
    "英语" in name || "单词" in name -> "把复习安排在早餐后，通勤途中再回顾错词。"
    "俯卧撑" in name || "深蹲" in name -> "优先安排在不相邻的训练日，热身后分组完成。"
    "晨" in name -> "起床后、早餐前留出固定时间，提前备好所需物品。"
    "素描" in name || "吉他" in name -> "晚饭后先做短练习，结束时选好下次要练的内容。"
    "散步" in name || "跑" in name -> "提前选好路线，工作日下班后出发，雨天改为室内活动。"
    else -> "优先安排固定时段，另留一个备用时段。"
}

@Composable
internal fun WeeklySection(state: ReadingState, controller: ReadingController) {
    val week = state.reportWeek
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val current = week == monday()
        Text("${week.year}年  ${week.format(weekFormat)} — ${week.plusDays(6).format(weekFormat)}",
            style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp))
        val report = state.report
        if (state.busy || report?.status == "Generating") LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!state.busy && (state.message != null || report?.canRetry == true)) {
            TextButton(onClick = { controller.refresh(retry = report?.canRetry == true) }) {
                Text(if (report?.canRetry == true) "重新生成建议" else "重新加载周报")
            }
        }
        if (report == null) return@Column
        val rows = report.metrics.sortedByDescending { it.fraction() }
        if (rows.isEmpty()) {
            AppEmptyState(AppSymbol.Leaf, "本周暂无记录")
            return@Column
        }
        val score = (rows.map { it.fraction() }.average() * 100).roundToInt()
        val met = rows.count { it.completed >= it.target }
        val title = when {
            met == rows.size -> "恭喜，全部达标！"
            met > 0 -> "恭喜，${met} 项习惯达标！"
            score > 0 -> "每一次坚持都算数"
            current -> "本周还有机会，先完成一项"
            else -> "下周，从一次开始"
        }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(Brush.linearGradient(listOf(Color(0xff5845d6),Color(0xff30295d))))) {
            Canvas(Modifier.matchParentSize()) {
                val center = Offset(size.width * .85f,size.height * .22f)
                listOf(.18f,.26f,.35f).forEach { drawCircle(Color.White.copy(alpha=.055f),size.width*it,center) }
            }
            Column(Modifier.padding(22.dp)) {
                Text("本周目标平均完成率",color=Color.White.copy(alpha=.84f),fontSize=14.sp)
                Text("$score%",color=Color.White,fontSize=46.sp,lineHeight=56.sp,fontWeight=FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(title,color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=19.sp)
            }
        }
        AppSectionTitle("本周回顾",symbol=AppSymbol.Records)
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
        AppSectionTitle(if (current) "本周安排" else "下周建议", symbol = AppSymbol.Spark)
        HabitGroup {
            rows.sortedBy { it.fraction() }.forEachIndexed { index, m ->
                if (index > 0) HorizontalDivider(color = colors.surfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold)
                    AppBadge(m.frequencyLabel(current))
                }
                val advice = report.advice[m.id]?.trim()?.takeIf { text ->
                    text.isNotEmpty() && report.advice.values.count { it.trim() == text } == 1
                }
                Text(advice ?: m.schedule(), style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
            }
        }
    }
}
