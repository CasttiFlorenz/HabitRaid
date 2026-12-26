package com.habitraid.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
    val receipt = state.receipt
    if (receipt != null) {
        HabitGroup {
            AppSectionTitle(when (receipt.status) {
                "Pending" -> "等待审核"
                "Approved" -> "审核通过"
                "Rejected" -> "审核未通过"
                "Expired" -> "已归档"
                else -> "已失效"
            }, symbol = if (receipt.status == "Pending") AppSymbol.Clock else AppSymbol.Records)
            AppButton(onClick = back, modifier = Modifier.fillMaxWidth()) { Text("返回今日习惯") }
            TextButton(onClick = controller::another, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("继续打卡")
            }
        }
        return
    }
    val single = state.squads.singleOrNull()?.id
    LaunchedEffect(state.owner, state.habitId, single, state.loadingSquads) {
        if (single != null && state.squadId == null && !state.loadingSquads && !state.locked)
            controller.selectSquad(single)
    }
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
        AppSectionTitle("小队", symbol = AppSymbol.People)
        if (state.loadingSquads) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            state.squads.forEach { squad ->
                val selected = squad.id == state.squadId
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(selected, enabled = !state.locked && !state.loadingSquads, role = Role.RadioButton,
                        onClick = { if (!selected || state.members.isEmpty()) controller.selectSquad(squad.id) }),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(squad.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    Text("${squad.memberCount} 人", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    RadioButton(selected = selected, onClick = null, enabled = !state.locked, modifier = Modifier.size(32.dp))
                }
            }
        }
        if (state.squadId != null) {
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("审核人", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Text("已选 ${state.reviewers.size} 人", style = MaterialTheme.typography.labelMedium, color = colors.primary)
            }
            if (state.loadingMembers) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.members.forEach { member ->
                val checked = member.membershipId in state.reviewers
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = checked, role = Role.Checkbox, enabled = !state.locked,
                    onValueChange = { controller.reviewer(member.membershipId, it) }),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProfileAvatar(member.avatar, member.nickname, Modifier.size(38.dp), member.frame)
                    Text(member.nickname?.ifBlank { null } ?: "队员", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (member.role == "Leader") AppBadge("队长")
                    Checkbox(checked = checked, onCheckedChange = null, enabled = !state.locked, modifier = Modifier.size(32.dp))
                }
            }
        }
        if (!state.loadingSquads && !state.loadingMembers && !state.locked &&
            (state.squads.isEmpty() || (state.squadId != null && state.members.isEmpty()))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (state.squads.isEmpty()) "暂无小队" else "暂无可选队友",
                    Modifier.weight(1f), color = colors.onSurfaceVariant)
                if (state.message != null) TextButton(onClick = {
                    state.squadId?.let(controller::selectSquad) ?: controller.reloadSquads()
                }) { Text("重试") }
                TextButton(onClick = team) { Text("前往组队") }
            }
        }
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
