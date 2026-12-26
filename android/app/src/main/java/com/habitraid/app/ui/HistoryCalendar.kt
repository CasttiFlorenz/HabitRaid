package com.habitraid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

@Composable
internal fun HistoryCalendar(selected: LocalDate?, weekly: Boolean, close: () -> Unit, choose: (LocalDate) -> Unit) {
    val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    var month by remember { mutableStateOf(YearMonth.from(selected ?: today)) }
    val colors = MaterialTheme.colorScheme
    val first = month.atDay(1)
    val grid = first.minusDays(first.dayOfWeek.value - 1L)
    Dialog(onDismissRequest = close) {
        Surface(shape = RoundedCornerShape(26.dp), color = colors.surface) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ month = month.minusMonths(1) }) { AppIcon(AppSymbol.Back, "上个月") }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text("${month.year} 年 ${month.monthValue} 月", style = MaterialTheme.typography.titleMedium)
                    }
                    IconButton({ month = month.plusMonths(1) }, enabled = month < YearMonth.from(today)) {
                        AppIcon(AppSymbol.Back, "下个月", Modifier.rotate(180f))
                    }
                }
                Row {
                    "一二三四五六日".forEach { day ->
                        Box(Modifier.weight(1f).height(38.dp), contentAlignment = Alignment.Center) {
                            Text(day.toString(), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                repeat((first.dayOfWeek.value - 1 + month.lengthOfMonth() + 6) / 7) { row ->
                    val start = grid.plusWeeks(row.toLong())
                    val highlight = weekly && start == selected
                    Row(Modifier.padding(vertical = 2.dp).clip(CircleShape)
                        .background(if (highlight) colors.primary else Color.Transparent)
                        .then(if (weekly) Modifier.clickable(enabled = start <= today) { choose(start) } else Modifier)) {
                        repeat(7) { col ->
                            val day = start.plusDays(col.toLong())
                            val active = !weekly && selected == day
                            val enabled = day <= today
                            val tint = when {
                                highlight || active -> colors.onPrimary
                                !enabled -> colors.onSurface.copy(alpha = .26f)
                                day == today -> colors.primary
                                day.month != month.month -> colors.onSurfaceVariant.copy(alpha = .55f)
                                else -> colors.onSurface
                            }
                            Box(Modifier.weight(1f).aspectRatio(1f).clip(CircleShape)
                                .background(if (active) colors.primary else if (!highlight && day == today) colors.primaryContainer else Color.Transparent)
                                .semantics { contentDescription = day.toString() }
                                .then(if (!weekly) Modifier.clickable(enabled = enabled) { choose(day) } else Modifier),
                                contentAlignment = Alignment.Center) {
                                Text(day.dayOfMonth.toString(), color = tint, style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (day == today) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { choose(if (weekly) monday() else today) }) { Text(if (weekly) "本周" else "今天") }
                    TextButton(onClick = close) { Text("取消") }
                }
            }
        }
    }
}
