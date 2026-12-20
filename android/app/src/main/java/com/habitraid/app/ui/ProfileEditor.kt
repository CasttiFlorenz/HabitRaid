package com.habitraid.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.ProfileShowcase

@Composable
fun ProfileEditor(
    original: ProfileShowcase?, nickname: String, avatar: String,
    busy: Boolean, message: String?, onNickname: (String) -> Unit,
    onAvatar: (String) -> Unit,
    onBack: () -> Unit, onSave: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val done = KeyboardActions(onDone = { focus.clearFocus() })
    val name = nickname.trim()
    val length = name.codePointCount(0, name.length)
    val validName = length == 0 || length in 2..20
    val changed = name != original?.nickname.orEmpty() || avatar != original?.avatar.orEmpty()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(enabled = !busy, onClick = onBack) { AppIcon(AppSymbol.Back, "返回资料") }
        Text("编辑资料", style = MaterialTheme.typography.titleLarge)
    }
    Surface(shape = MaterialTheme.shapes.large, color = c.surface) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(c.primaryContainer, c.secondaryContainer)))
                .padding(18.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ProfileAvatar(avatar, name, Modifier.size(72.dp), original?.frame?.resource ?: "frame_default")
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name.ifBlank { "未设置昵称" }, style = MaterialTheme.typography.titleLarge,
                        color = c.onPrimaryContainer, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(appAvatarLabel(avatar), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppTextField(nickname, onNickname, enabled = !busy, singleLine = true, isError = !validName,
                    label = { Text("昵称") }, placeholder = { Text("2 至 20 个字符") },
                    trailingIcon = { Text("$length/20", Modifier.padding(end = 12.dp), style = MaterialTheme.typography.labelMedium) },
                    supportingText = if (validName) null else ({ Text("昵称需要 2 至 20 个字符") }),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = done)
                Text("选择头像", style = MaterialTheme.typography.titleMedium)
                val choices = listOf("", "adventurer", "guardian")
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    choices.forEach { key ->
                        val active = avatar == key
                        val background = animateColorAsState(if (active) c.primaryContainer else c.surfaceVariant.copy(alpha = .35f), label = "avatar")
                        Surface(selected = active, onClick = { focus.clearFocus(); onAvatar(key) },
                            shape = MaterialTheme.shapes.medium, enabled = !busy, modifier = Modifier.weight(1f),
                            color = background.value, border = if (active) BorderStroke(2.dp, c.primary) else null) {
                            Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ProfileAvatar(key, name, Modifier.size(48.dp))
                                Text(if (key.isEmpty()) "默认" else appAvatarLabel(key), textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelLarge, color = if (active) c.primary else c.onSurface)
                            }
                        }
                    }
                }
                original?.avatar?.takeIf { it !in choices }?.let { custom ->
                    FilterChip(selected = avatar == custom, enabled = !busy, onClick = { onAvatar(custom) },
                        label = { Text("保留当前自定义头像") })
                }
            }
        }
    }
    message?.let { Text(it, color = c.error) }
    AppButton(modifier = Modifier.fillMaxWidth(),
        enabled = original != null && changed && !busy && validName,
        onClick = { focus.clearFocus(); onSave() }) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("保存资料")
    }
}
