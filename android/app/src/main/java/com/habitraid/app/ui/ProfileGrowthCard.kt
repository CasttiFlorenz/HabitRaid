package com.habitraid.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.progressSemantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.ProfileShowcase

data class GrowthCardContent(val level: String, val progress: String?, val remaining: String,
    val fraction: Float?)

fun growthCardContent(profile: ProfileShowcase): GrowthCardContent {
    if (profile.isMaxLevel) return GrowthCardContent("等级 ${profile.level} 已满级", null,
        "已达到当前最高等级", null)
    val required = profile.experienceRequiredForLevelUp?.takeIf { it > 0 }
    val earned = profile.experienceInLevel.coerceAtLeast(0)
    return GrowthCardContent("等级 ${profile.level}",
        required?.let { "本级经验 ${earned.coerceAtMost(it)} / $it" },
        profile.experienceRemainingForLevelUp?.let { "距离升级还差 ${it.coerceAtLeast(0)} 经验" }
            ?: "升级进度待刷新",
        required?.let { (earned.toDouble() / it.toDouble()).coerceIn(0.0, 1.0).toFloat() })
}

@Composable
fun ProfileGrowthCard(profile: ProfileShowcase, busy: Boolean, onEdit: () -> Unit) {
    val content = growthCardContent(profile)
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = colors.surface) {
        Column {
            Box(Modifier.fillMaxWidth().background(Brush.linearGradient(
                listOf(colors.primary, colors.onPrimaryContainer, colors.onSecondaryContainer)))) {
                ProfileConstellation(Modifier.matchParentSize())
                CompositionLocalProvider(LocalContentColor provides colors.onPrimary) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ProfileDecorations(profile, content.level)
                        key(profile.email, profile.level) {
                            ExperienceBar(content, profile)
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().padding(16.dp)) {
                val stacked = maxWidth.value / LocalDensity.current.fontScale < 298f
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { ProfileDetail(AppSymbol.Mail, profile.email) }
                        if (!stacked) EditProfileButton(!busy, onEdit)
                    }
                    if (stacked) EditProfileButton(!busy, onEdit, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun ProfileConstellation(modifier: Modifier) {
    Canvas(modifier) {
        val center = Offset(size.width * .98f, size.height * .1f)
        val radius = minOf(size.height, size.width) * .32f
        drawCircle(Color.White.copy(alpha = .06f), radius, center)
        drawCircle(Color.White.copy(alpha = .12f), radius * 1.26f, center, style = Stroke(1.dp.toPx()))
        drawCircle(Color.White.copy(alpha = .09f), radius * 1.72f, center, style = Stroke(1.dp.toPx()))
        drawCircle(Color(0xFF8FF6D6), 3.dp.toPx(), center + Offset(-radius * 1.26f, 0f))
        drawCircle(Color(0xFFFFD18A), 2.dp.toPx(), center + Offset(-radius * 1.38f, radius * 1.025f))
        drawCircle(Color.White.copy(alpha = .8f), 1.5.dp.toPx(), center + Offset(-radius * .62f, radius * .43f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExperienceBar(content: GrowthCardContent, profile: ProfileShowcase) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            content.progress?.let {
                Text(it, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelLarge)
            }
            Text("累计经验 ${profile.experience.coerceAtLeast(0)}", style = MaterialTheme.typography.bodyMedium)
        }
        content.fraction?.let { fraction ->
            val progress by animateFloatAsState(fraction, tween(250), label = "本级经验")
            Box(Modifier.fillMaxWidth().height(8.dp).progressSemantics(fraction)
                .clip(CircleShape).background(Color.White.copy(alpha = .24f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(Color(0xFF6FDFBA), Color(0xFFB6FFDF)))))
            }
        }
        if (!profile.isMaxLevel) Text(content.remaining,
            color = MaterialTheme.colorScheme.secondaryContainer, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ProfileDetail(symbol: AppSymbol, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppIcon(symbol, size = 18.dp, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EditProfileButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AppSecondaryButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text("编辑资料") }
}
