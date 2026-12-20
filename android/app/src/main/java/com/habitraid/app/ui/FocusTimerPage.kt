package com.habitraid.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun remainingClock(target: Int, elapsed: Int): String {
    val seconds = (target - elapsed.coerceAtLeast(0)).coerceAtLeast(0)
    return (seconds / 60).toString().padStart(2, '0') + ":" + (seconds % 60).toString().padStart(2, '0')
}

@Composable
internal fun FocusTimerPage(detail: HabitDetailState, model: HomeViewModel,
    onDetails: () -> Unit, onReturn: (() -> Unit)?) {
    val target = detail.plan?.targetDurationSeconds ?: return
    val timer = detail.timer
    val done = detail.successfulCheckIn != null || detail.progress?.todayAchieved == true
    val elapsed = if (done) target else rememberTimerSeconds(timer)
    val running = timer?.status == "Running"
    val ready = detail.timerLookup == TimerLookup.Ready
    val reached = elapsed >= target
    val colors = MaterialTheme.colorScheme
    val accent = if (done) colors.secondary else colors.primary
    val fraction = (elapsed.toFloat() / target.coerceAtLeast(1)).coerceIn(0f, 1f)
    val clock = remainingClock(target, elapsed)
    AppPageHeader(detail.habit?.name.orEmpty(), model::closeHabit, enabled = !detail.busy) {
        IconButton(enabled = !detail.busy, onClick = onDetails) {
            AppIcon(AppSymbol.Settings, "习惯详情与设置")
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(28.dp)) {
        AppBadge("目标 ${durationLabel(target)}", symbol = AppSymbol.Target)
        BoxWithConstraints(Modifier.widthIn(max = 330.dp).fillMaxWidth().aspectRatio(1f),
            contentAlignment = Alignment.Center) {
            val font = (maxWidth.value * (if (clock.length > 5) .158f else .216f) /
                LocalDensity.current.fontScale).sp
            Canvas(Modifier.fillMaxSize().padding(10.dp).semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            }) {
                val stroke = Stroke(9.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(Brush.radialGradient(listOf(colors.surface, accent.copy(alpha = .06f))))
                drawCircle(accent.copy(alpha = .16f), style = stroke)
                if (!done) drawArc(accent, -90f, 360f * (1f - fraction), false, style = stroke)
                if (fraction > 0f) drawArc(colors.secondary, -90f, -360f * fraction, false, style = stroke)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(clock, fontSize = font, lineHeight = font * 1.15f, maxLines = 1,
                    fontWeight = FontWeight.Medium, style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"))
                Text(when {
                    done -> "今日已打卡"
                    !ready -> "待同步"
                    reached -> if (detail.busy) "正在同步" else "已达标"
                    running -> "专注中"
                    timer != null -> "已暂停"
                    else -> "准备专注"
                }, color = accent, style = MaterialTheme.typography.titleMedium)
            }
        }
        when {
            done -> {
                detail.successfulCheckIn?.let { AppBadge("+${it.pointsAwarded} 行动点", tone = AppTone.Success, symbol = AppSymbol.Coin) }
                Button(enabled = !detail.busy, onClick = onReturn ?: model::closeHabit) {
                    Text(if (onReturn == null) "返回首页" else "返回战斗")
                }
            }
            !ready -> Button(enabled = !detail.busy, onClick = model::refreshTimer) { Text("重试计时查询") }
            reached -> if (detail.busy || detail.pendingCheckInRequestId == null) {
                CircularProgressIndicator()
            } else Button(onClick = model::submitTimedCheckIn) { Text("重试同步") }
            else -> {
                val label = when { running -> "暂停计时"; timer == null -> "开始计时"; else -> "继续计时" }
                FilledIconButton(
                    enabled = !detail.busy,
                    onClick = {
                        if (timer == null) model.startTimer()
                        else model.changeTimer(if (running) "pause" else "resume")
                    },
                    shape = CircleShape,
                    modifier = Modifier.size(84.dp).semantics { contentDescription = label }
                ) {
                    Canvas(Modifier.size(32.dp)) {
                        val w = size.width
                        if (running) {
                            for (x in listOf(.22f, .6f)) drawRoundRect(Color.White,
                                androidx.compose.ui.geometry.Offset(w*x,w*.1f),
                                androidx.compose.ui.geometry.Size(w*.18f,w*.8f),
                                androidx.compose.ui.geometry.CornerRadius(w*.07f))
                        } else drawPath(Path().apply {
                            moveTo(w*.22f,w*.06f)
                            lineTo(w*.93f,w*.5f)
                            lineTo(w*.22f,w*.94f)
                            close()
                        }, Color.White)
                    }
                }
            }
        }
        if (!detail.busy && !done) detail.message?.takeUnless {
            it in setOf("计时已开始", "计时已暂停", "计时已继续")
        }?.let { Text(it, color = colors.error) }
    }
}
