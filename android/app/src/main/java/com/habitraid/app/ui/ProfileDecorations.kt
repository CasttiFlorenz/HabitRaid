package com.habitraid.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.habitraid.app.R
import com.habitraid.app.data.ProfileShowcase
import java.text.BreakIterator

/** Same artwork for the editor, profile and the home shortcut. Never resolve server-provided paths. */
@Composable
fun ProfileAvatar(
    avatar: String?,
    nickname: String?,
    modifier: Modifier = Modifier,
    frame: String = "frame_default"
) {
    val colors = MaterialTheme.colorScheme
    val border = when (frame) {
        "frame_leaf" -> R.drawable.frame_leaf
        "frame_tide" -> R.drawable.frame_tide
        else -> R.drawable.frame_default
    }
    val portrait = when (avatar) {
        "adventurer" -> R.drawable.raid_adventurer_pixel
        "guardian" -> R.drawable.raid_guardian_pixel
        else -> null
    }
    BoxWithConstraints(
        modifier.size(80.dp).clearAndSetSemantics { contentDescription = when (frame) {
            "frame_leaf" -> "${appAvatarLabel(avatar)}，新叶头像框"
            "frame_tide" -> "${appAvatarLabel(avatar)}，潮汐头像框"
            else -> appAvatarLabel(avatar)
        } }
            .background(colors.surface, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        val diameter = minOf(maxWidth, maxHeight)
        Box(Modifier.size(diameter * 0.85f).clip(CircleShape).background(colors.primaryContainer),
            contentAlignment = Alignment.Center) {
            if (portrait != null) {
                Image(painterResource(portrait), null, Modifier.fillMaxSize())
            } else {
                val name = nickname?.trim().orEmpty()
                if (name.isBlank()) {
                    AppIcon(AppSymbol.Person, size = diameter * 0.48f, tint = colors.primary)
                } else {
                    val end = BreakIterator.getCharacterInstance().apply { setText(name) }.next()
                    val initial = name.substring(0, end)
                    val textSize = with(LocalDensity.current) { (diameter * 0.38f).toSp() }
                    Text(initial, fontSize = textSize, lineHeight = textSize, maxLines = 1,
                        fontWeight = FontWeight.Bold, color = colors.onPrimaryContainer)
                }
            }
        }
        // Draw the frame last so the leaves and the wave stay visible over the portrait.
        Image(painterResource(border), null, Modifier.size(diameter))
    }
}

@Composable
internal fun ProfileDecorations(profile: ProfileShowcase, level: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        ProfileAvatar(profile.avatar, profile.nickname, frame = profile.frame.resource)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(profile.nickname?.takeIf { it.isNotBlank() } ?: "未设置昵称",
                style = MaterialTheme.typography.titleLarge)
            AppBadge(level, tone = AppTone.Gold, symbol = AppSymbol.Trophy)
        }
    }
}
