package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.ProfileShowcase

data class GrowthCardContent(val level: String, val progress: String?, val remaining: String,
    val fraction: Float?)

fun growthCardContent(profile: ProfileShowcase): GrowthCardContent {
    if (profile.isMaxLevel) return GrowthCardContent("等级 ${profile.level} · 已满级", null,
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
    var decorationsOpen by remember(profile.email) { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ProfileDecorations(profile, showMedals = decorationsOpen, showLevel = false)
            // Separate lines keep the level and editor available with long names and large fonts.
            Text(content.level, style = MaterialTheme.typography.titleLarge)
            Text("累计经验 ${profile.experience.coerceAtLeast(0)}")
            content.progress?.let { Text(it) }
            content.fraction?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            Text(content.remaining, color = MaterialTheme.colorScheme.primary)
            OutlinedButton(enabled = !busy, onClick = onEdit, modifier = Modifier.fillMaxWidth()) {
                Text("编辑资料")
            }
            TextButton(onClick = { decorationsOpen = !decorationsOpen }, modifier = Modifier.fillMaxWidth()) {
                Text(if (decorationsOpen) "收起勋章" else "查看勋章")
            }
            Text(profile.email, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("时区：${profile.timeZone}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
