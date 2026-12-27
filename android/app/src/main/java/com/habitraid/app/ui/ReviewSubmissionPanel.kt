package com.habitraid.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.habitraid.app.data.SquadMember
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.AndroidEvidenceImages
import kotlinx.coroutines.CancellationException

@Composable
internal fun ReviewSubmissionPanel(
    state: ReviewSubmissionState, controller: ReviewSubmissionController,
    pickImages: () -> Unit, back: () -> Unit, settings: () -> Unit, team: () -> Unit
) {
    AppPageHeader(state.habitName.ifBlank { "图文打卡" }, back, enabled = !state.working) {
        IconButton(enabled = !state.working, onClick = settings) { AppIcon(AppSymbol.Settings, "配置方案") }
    }
    val colors = MaterialTheme.colorScheme
    var picking by remember(state.owner, state.habitId) { mutableStateOf(false) }
    if (picking) ReviewerPicker(state, controller) { picking = false }
    HabitGroup {
        BasicTextField(
            value = state.note, onValueChange = controller::note, enabled = !state.locked,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "打卡说明" },
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary), minLines = 3, maxLines = 6,
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth()) {
                    if (state.note.isEmpty()) Text("记录今天的进展…", color = colors.onSurfaceVariant)
                    field()
                }
            }
        )
        val slots = (state.images.size + 1).coerceAtMost(5)
        (0 until slots).chunked(3).forEach { indices ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                indices.forEach { index ->
                    val image = state.images.getOrNull(index)
                    val tile = Modifier.weight(1f).aspectRatio(1f).clip(MaterialTheme.shapes.medium)
                    if (image == null) {
                        Box(tile.background(colors.surfaceVariant).clickable(enabled = !state.locked,
                            role = Role.Button, onClick = pickImages), contentAlignment = Alignment.Center) {
                            AppIcon(AppSymbol.Plus, "选择图片", tint = colors.primary, size = 30.dp)
                        }
                    } else key(state.owner, state.habitId, image.uri) {
                        Box(tile.background(colors.surfaceVariant)) {
                            EvidenceThumbnail(image.uri, index + 1)
                            if (!state.locked) {
                                IconButton(onClick = { controller.removeImage(image.uri) },
                                    modifier = Modifier.align(Alignment.TopEnd).size(40.dp)
                                        .semantics { contentDescription = "移除第 ${index + 1} 张" }) {
                                    Box(Modifier.size(24.dp).background(Color.Black.copy(alpha = .6f), CircleShape),
                                        contentAlignment = Alignment.Center) {
                                        Text("×", color = Color.White, style = MaterialTheme.typography.titleMedium)
                                    }
                                }
                            }
                            if (state.uploadingUri == image.uri)
                                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center).size(25.dp), strokeWidth = 3.dp)
                        }
                    }
                }
                repeat(3 - indices.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("图片 ${state.images.size}/5", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            Text("${ReviewNoteRules.length(state.note)}/200", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
        state.images.forEachIndexed { index, image ->
            image.error?.let { Text("第 ${index + 1} 张：$it", style = MaterialTheme.typography.bodySmall, color = colors.error) }
        }
    }
    HabitGroup {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AppSectionTitle("审核人", Modifier.weight(1f), AppSymbol.People)
            when {
                state.loadingSquads -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                state.rosterFailed -> TextButton(onClick = controller::reloadSquads) { Text("重试") }
                state.rosters.values.all { it.isEmpty() } -> TextButton(onClick = team) { Text("前往组队") }
                else -> FilledTonalIconButton(enabled = !state.locked, onClick = {
                    picking = true
                    controller.reloadSquads()
                }) { AppIcon(AppSymbol.Plus, "添加审核人") }
            }
        }
        if (state.reviewers.isNotEmpty()) SelectedReviewers(state, controller)
        else if (!state.loadingSquads && !state.rosterFailed && state.rosters.values.all { it.isEmpty() })
            Text("暂无可选队友", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    if (state.images.none { it.error != null }) state.message?.let {
        Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium)
    }
    if (state.working) LinearProgressIndicator(Modifier.fillMaxWidth())
    AppButton(onClick = controller::send, enabled = state.canSubmit, modifier = Modifier.fillMaxWidth()) {
        Text(when {
            state.working -> "提交中…"
            state.pending != null -> "重试原提交"
            state.images.any { it.error != null } -> "重试提交"
            else -> "提交审核"
        })
    }
}

@Composable
private fun SelectedReviewers(state: ReviewSubmissionState, controller: ReviewSubmissionController) {
    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.selectedMembers, key = { it.membershipId }) { member ->
            val name = member.displayName()
            InputChip(selected = true, enabled = !state.locked, onClick = {
                controller.reviewer(member.membershipId, false)
            }, avatar = { ProfileAvatar(member.avatar, name, Modifier.size(26.dp), member.frame) },
                label = { Text(name, Modifier.widthIn(max = 116.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Text("×", Modifier.semantics { contentDescription = "移除$name" },
                    style = MaterialTheme.typography.titleMedium) })
        }
    }
}

private fun SquadMember.displayName() = nickname?.takeIf { it.isNotBlank() } ?: "队员"

@Composable
private fun ReviewerPicker(state: ReviewSubmissionState, controller: ReviewSubmissionController, close: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.systemBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppPageHeader("选择审核人", close, "返回图文打卡") {
                    AppBadge("已选 ${state.reviewers.size} 人")
                }
                if (state.reviewers.isNotEmpty()) SelectedReviewers(state, controller)
                if (state.loadingSquads) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.rosterFailed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("审核人加载失败", Modifier.weight(1f), color = colors.error)
                        TextButton(onClick = controller::reloadSquads) { Text("重试") }
                    }
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(state.squads, key = { it.id }) { squad ->
                        val members = state.rosters[squad.id].orEmpty()
                        HabitGroup {
                            AppSectionTitle(squad.name, symbol = AppSymbol.People)
                            if (members.isEmpty()) Text("暂无可选队友", color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium)
                            members.forEach { member ->
                                val selected = state.selected(member)
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .toggleable(value = selected, role = Role.Checkbox,
                                        enabled = !state.loadingSquads && !state.rosterFailed,
                                        onValueChange = { controller.reviewer(member.membershipId, it) }),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    ProfileAvatar(member.avatar, member.displayName(), Modifier.size(38.dp), member.frame)
                                    Text(member.displayName(), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (member.role == "Leader") AppBadge("队长")
                                    Checkbox(checked = selected, onCheckedChange = null)
                                }
                            }
                        }
                    }
                }
                AppButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text("完成") }
            }
        }
    }
}

@Composable
private fun EvidenceThumbnail(uri: String, number: Int) {
    val context = LocalContext.current
    val source = remember(context) { AndroidEvidenceImages(context) }
    val bitmap by produceState<Bitmap?>(null, uri) {
        value = try { source.thumbnail(uri) } catch (error: Exception) {
            if (error is CancellationException) throw error
            null
        }
    }
    val current = bitmap
    if (current != null) Image(current.asImageBitmap(), "第 $number 张图片预览",
        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AppIcon(AppSymbol.Records, "第 $number 张图片预览", tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
