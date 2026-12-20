package com.habitraid.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.habitraid.app.R
import com.habitraid.app.data.DisplayItem
import com.habitraid.app.data.OwnedProfileItem
import com.habitraid.app.data.ProfileShowcase

fun ownedProfileItemResource(key: String): Int? = when (key) {
    "frame_default" -> R.drawable.frame_default
    "frame_leaf" -> R.drawable.frame_leaf
    "frame_tide" -> R.drawable.frame_tide
    "medal_first" -> R.drawable.medal_first
    "medal_streak" -> R.drawable.medal_streak
    else -> null
}

/** /auth/me exposes medals too. Prefer inventory entries and only add missing display items. */
internal fun profileMedals(profile: ProfileShowcase?, items: List<OwnedProfileItem>): List<DisplayItem> {
    val medals = items.filter { it.category == "medal" }.map { DisplayItem(it.name, it.resource) }
    return medals + profile?.medals.orEmpty().filterNot { it in medals }
}

@Composable
fun ProfileInventoryPanel(
    state: ProfileInventoryState,
    onRefresh: () -> Unit,
    profile: ProfileShowcase? = state.snapshot?.profile,
    onEquip: (String?) -> Unit
) {
    val palette = MaterialTheme.colorScheme
    val items = state.snapshot?.takeIf { profile == null || it.profile.email == profile.email }?.items
    val medals = profileMedals(profile, items.orEmpty())
    val gear = items.orEmpty().filterNot { it.category == "medal" }
    Surface(Modifier.fillMaxWidth(), color = palette.surface, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppSectionTitle("我的物品", symbol = AppSymbol.Trophy)
            if (state.loading && (items == null || state.changingFrame)) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.message?.let { message ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), color = palette.error, style = MaterialTheme.typography.bodyMedium)
                    TextButton(enabled = !state.loading, onClick = onRefresh) { Text("重试") }
                }
            }
            if (gear.isEmpty() && medals.isEmpty() && !state.loading && state.message == null) {
                AppBadge(if (items == null) "物品尚未读取" else "暂未拥有物品", tone = AppTone.Muted)
            }
            gear.forEach { item ->
                InventoryItem(item.name, item.resource,
                    equipped = if (item.category == "avatarFrame") item.equipped else null,
                    action = if (item.category != "avatarFrame") null else {
                        {
                            FilledTonalButton(
                                enabled = !state.loading && state.message == null,
                                onClick = { onEquip(if (item.equipped) null else item.id) }
                            ) { Text(if (item.equipped) "卸下" else "佩戴") }
                        }
                    })
            }
            if (medals.isNotEmpty()) key(profile?.email) { MedalShelf(medals) }
        }
    }
}

@Composable
private fun MedalShelf(medals: List<DisplayItem>) {
    var open by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(if (open) 90f else -90f, tween(200), label = "medals")
    val palette = MaterialTheme.colorScheme
    Surface(onClick = { open = !open }, shape = MaterialTheme.shapes.medium,
        color = palette.tertiaryContainer, contentColor = palette.onTertiaryContainer) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                medals.take(2).forEach { medal ->
                    val icon = ownedProfileItemResource(medal.resource)
                    if (icon != null) Image(painterResource(icon), null, Modifier.size(30.dp))
                    else AppIcon(AppSymbol.Trophy, size = 30.dp)
                }
            }
            Text(if (open) "收起勋章" else "查看勋章", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text("${medals.size} 枚", style = MaterialTheme.typography.labelMedium)
            AppIcon(AppSymbol.Back, modifier = Modifier.rotate(angle), size = 18.dp)
        }
    }
    AnimatedVisibility(visible = open) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            medals.forEach { item -> InventoryItem(item.name, item.resource) }
        }
    }
}

@Composable
private fun InventoryItem(name: String, resource: String, equipped: Boolean? = null,
    action: (@Composable () -> Unit)? = null) {
    val palette = MaterialTheme.colorScheme
    val icon = ownedProfileItemResource(resource)
    // Only avatar frames can be equipped. A medal's false flag is not an unequipped state.
    val tileColor = when (equipped) {
        true -> palette.secondaryContainer
        false -> palette.surfaceVariant
        null -> palette.tertiaryContainer
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Surface(shape = MaterialTheme.shapes.medium, color = tileColor) {
            if (icon != null) Image(painterResource(icon), null, Modifier.padding(6.dp).size(40.dp))
            else AppIcon(AppSymbol.Trophy, modifier = Modifier.padding(14.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            if (equipped != null) Text(if (equipped) "佩戴中" else "头像框", color = palette.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            if (icon == null) Text("图标暂缺", color = palette.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        action?.invoke()
    }
}
