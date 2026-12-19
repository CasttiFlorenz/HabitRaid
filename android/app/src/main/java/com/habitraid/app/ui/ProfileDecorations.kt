package com.habitraid.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.habitraid.app.R
import com.habitraid.app.data.ProfileShowcase

@Composable
fun ProfileDecorations(profile: ProfileShowcase, showMedals: Boolean = true, showLevel: Boolean = true) {
    val frame = when (profile.frame.resource) {
        "frame_leaf" -> R.drawable.frame_leaf
        "frame_tide" -> R.drawable.frame_tide
        else -> R.drawable.frame_default
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Image(painterResource(frame), null, Modifier.size(56.dp))
            if(profile.avatar in listOf("adventurer","guardian"))RaidPixelPortrait(if(profile.avatar=="guardian")"boss" else "member",appAvatarLabel(profile.avatar))
            else Text(profile.nickname?.firstOrNull()?.uppercase() ?: "?",style = MaterialTheme.typography.titleMedium)
        }
        Column(Modifier.weight(1f)) {
            Text(profile.nickname ?: "未设置昵称", style = MaterialTheme.typography.titleMedium)
            Text(if (showLevel) "等级 ${profile.level} · ${profile.frame.name}" else profile.frame.name)
            Text(appAvatarLabel(profile.avatar),color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (showMedals && profile.medals.isEmpty()) Text("暂无勋章")
    if (showMedals) profile.medals.forEach { item ->
        val icon = when (item.resource) {
            "medal_first" -> R.drawable.medal_first
            "medal_streak" -> R.drawable.medal_streak
            else -> null
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            icon?.let { Image(painterResource(it), null, Modifier.size(32.dp)) }
            Text(item.name)
        }
    }
}
