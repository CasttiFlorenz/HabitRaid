package com.habitraid.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    val frames = items.orEmpty().filter { it.category == "avatarFrame" }
    var page by remember(profile?.email) { mutableStateOf<String?>(null) }
    Surface(Modifier.fillMaxWidth(), color = palette.surface, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp)) {
            AppSectionTitle("我的物品", symbol = AppSymbol.Trophy)
            listOf("头像框", "勋章").forEach { title ->
                Row(Modifier.fillMaxWidth().clickable { page = title }.heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(if (title == "头像框") R.drawable.frame_leaf else R.drawable.medal_first),
                        contentDescription = null, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    AppIcon(AppSymbol.Back, modifier = Modifier.rotate(180f), size = 18.dp)
                }
            }
        }
    }
    val title = page ?: return
    Dialog(onDismissRequest = { page = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = palette.background) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { page = null }) { AppIcon(AppSymbol.Back, "返回") }
                    Text(title, style = MaterialTheme.typography.titleLarge)
                }
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.message?.let {
                        Text(it, color = palette.error)
                        TextButton(onClick = onRefresh) { Text("重试") }
                    }
                    if (title == "头像框") {
                        val worn = frames.firstOrNull { it.equipped }
                        var selected by remember(worn?.id) { mutableStateOf<String?>(null) }
                        val preview = frames.firstOrNull { it.id == selected } ?: worn
                        Column(Modifier.fillMaxWidth().padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            ProfileAvatar(profile?.avatar, profile?.nickname, Modifier.size(132.dp),
                                preview?.resource ?: "frame_default")
                            Text(preview?.name ?: "基础头像框", style = MaterialTheme.typography.titleMedium)
                            Text("点选下方头像框预览", style = MaterialTheme.typography.bodySmall,
                                color = palette.onSurfaceVariant)
                        }
                        frames.forEach { item ->
                            Surface(onClick = { selected = item.id }, shape = MaterialTheme.shapes.large,
                                color = if (preview == item) palette.secondaryContainer else palette.surface) {
                                Box(Modifier.padding(12.dp)) {
                                    InventoryItem(item.name, item.resource, item.equipped) {
                                        FilledTonalButton(enabled = !state.loading && state.message == null,
                                            onClick = { onEquip(if (item.equipped) null else item.id) }) {
                                            Text(if (item.equipped) "卸下" else "佩戴")
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        medals.forEach { InventoryItem(it.name, it.resource) }
                    }
                    if (!state.loading && state.message == null &&
                        (if (title == "头像框") frames.isEmpty() else medals.isEmpty())) {
                        Text("暂未获得$title", color = palette.onSurfaceVariant)
                    }
                }
            }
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
