package com.habitraid.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewSubmissionPanel(
    state: ReviewSubmissionState, controller: ReviewSubmissionController,
    pickImages: () -> Unit, back: () -> Unit, settings: () -> Unit, team: () -> Unit
) {
    AppPageHeader(state.habitName.ifBlank { "图文打卡" }, back, enabled = !state.working) {
        IconButton(enabled = !state.working, onClick = settings) { AppIcon(AppSymbol.Settings, "配置方案") }
    }
    val receipt = state.receipt
    if (receipt != null) {
        HabitGroup {
            AppSectionTitle(if (receipt.status == "Pending") "已提交，等待队友审核" else "已找回提交结果", symbol = AppSymbol.Check)
            Text(when (receipt.status) {
                "Approved" -> "本笔已通过审核，请返回首页刷新进度。"
                "Rejected" -> "本笔已被拒绝，可以重新提交。"
                "Expired" -> "本笔已跨周归档，可以重新提交。"
                "Invalidated" -> "本笔已失效，可以重新提交。"
                else -> "任一指定队友通过后才计入周目标；待审不增加行动点。周一零点关闭上周未决审核。"
            })
            AppButton(onClick = back, modifier = Modifier.fillMaxWidth()) { Text("返回今日习惯") }
            AppSecondaryButton(onClick = controller::another, modifier = Modifier.fillMaxWidth()) { Text("再提交一笔") }
        }
        return
    }
    Text("上传图片并指定同队其他成员审核，通过后计入本周次数。")
    if (state.pending != null) AppBadge("提交结果未确认，请重试原提交。核对结果前暂不能修改内容。")
    state.message?.let { AppBadge(it) }
    HabitGroup {
        AppSectionTitle("打卡图片 ${state.images.size}/5", symbol = AppSymbol.Leaf)
        Text("1 至 5 张 JPEG/PNG，单张不超过 5 MiB。")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            state.images.forEachIndexed { index, image ->
                key(state.owner, state.habitId, image.uri) {
                    Column(Modifier.width(128.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        EvidenceThumbnail(image.uri, index + 1)
                        Text(when {
                            state.uploadingUri == image.uri -> "上传中…"
                            image.error != null -> image.error
                            image.uploaded != null -> "已上传"
                            else -> "待上传"
                        }, style = MaterialTheme.typography.bodySmall)
                        TextButton(enabled = !state.locked, onClick = { controller.removeImage(image.uri) }) { Text("移除第 ${index + 1} 张") }
                    }
                }
            }
        }
        AppSecondaryButton(onClick = pickImages, enabled = !state.locked && state.images.size < 5,
            modifier = Modifier.fillMaxWidth()) { Text(if (state.images.isEmpty()) "选择图片" else "补选图片") }
        if (state.images.isNotEmpty()) TextButton(onClick = controller::uploadImages,
            enabled = !state.locked && !state.loadingMembers && !state.loadingSquads) { Text("上传 / 重传失败图片") }
    }
    OutlinedTextField(value = state.note, onValueChange = controller::note, enabled = !state.locked,
        modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
        label = { Text("说明（可选）") }, supportingText = { Text("${ReviewNoteRules.length(state.note)}/200 字") })
    HabitGroup {
        AppSectionTitle("选择小队", symbol = AppSymbol.People)
        if (state.loadingSquads) LinearProgressIndicator(Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.squads.forEach { squad ->
                FilterChip(selected = state.squadId == squad.id, enabled = !state.locked,
                    onClick = { controller.selectSquad(squad.id) }, label = { Text("${squad.name}（${squad.memberCount}人）") })
            }
        }
        if (!state.loadingSquads && state.squads.isEmpty()) Text("还没有小队，请先创建或加入小队。")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = controller::reloadSquads, enabled = !state.locked && !state.loadingSquads) { Text("刷新小队") }
            TextButton(onClick = team, enabled = !state.working && state.pending == null) { Text("前往组队") }
        }
        if (state.squadId != null) {
            HorizontalDivider()
            Text("指定审核人（可多选，不包含自己）", style = MaterialTheme.typography.titleSmall)
            if (state.loadingMembers) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.members.forEach { member ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = member.membershipId in state.reviewers, role = Role.Checkbox, enabled = !state.locked,
                    onValueChange = { controller.reviewer(member.membershipId, it) }), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = member.membershipId in state.reviewers, onCheckedChange = null, enabled = !state.locked)
                    Text(member.nickname?.ifBlank { null } ?: "未设置昵称的队员", Modifier.weight(1f))
                    if (member.role == "Leader") AppBadge("队长")
                }
            }
            if (!state.loadingMembers && state.members.isEmpty()) Text("暂无其他成员，请邀请队友后重新选择小队。")
        }
    }
    if (state.working) LinearProgressIndicator(Modifier.fillMaxWidth())
    AppButton(onClick = controller::send, enabled = state.canSubmit, modifier = Modifier.fillMaxWidth()) {
        Text(if (state.pending != null) "重试原提交" else if (state.working) "提交中…" else "提交给队友审核")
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
    Surface(Modifier.size(128.dp), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
        val current = bitmap
        if (current != null) Image(current.asImageBitmap(), "第 $number 张图片预览", contentScale = ContentScale.Crop)
        else Box(contentAlignment = Alignment.Center) { Text("第 $number 张图片\n预览不可用") }
    }
}
