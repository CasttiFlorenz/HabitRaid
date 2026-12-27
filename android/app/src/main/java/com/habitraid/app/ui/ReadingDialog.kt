package com.habitraid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal fun reviewStatus(status: String): String = when(status) {
    "Pending" -> "待审核"
    "Approved" -> "已通过"
    "Rejected" -> "已拒绝"
    "Expired" -> "已过期"
    else -> "已失效"
}

@Composable
internal fun ReadingDialog(state: ReadingState, controller: ReadingController, returned: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(controller, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) controller.visible(true)
            if (event == Lifecycle.Event.ON_PAUSE) controller.visible(false)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); controller.visible(false) }
    }
    val back = { if (controller.close()) returned(); Unit }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.systemBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (state.page == ReadingPage.Report) {
                    AppPageHeader("个人周报", back)
                    Column(Modifier.verticalScroll(rememberScrollState())) { WeeklySection(state) }
                    return@Column
                }
                val inbox = state.page == ReadingPage.Inbox
                val detail = state.detail
                val listState = rememberLazyListState()
                val heading = if (inbox) "待审核" else "图文归档"
                AppPageHeader(if (detail == null) heading else if (inbox) "审核详情" else "打卡详情",
                    back, if (detail == null) "返回" else "返回$heading")
                state.message?.let { message ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { controller.refresh() }, enabled = !state.busy) { Text("重试") }
                    }
                }
                if (detail == null) {
                    if (state.rows.isEmpty() && state.message == null) {
                        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                            if (state.busy) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                            else AppEmptyState(AppSymbol.Records, if (inbox) "暂无待审核的打卡" else "暂无图文记录")
                        }
                    }
                    LazyColumn(Modifier.fillMaxWidth(), state = listState,
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.rows, key = { it.id }) { row ->
                            Surface(onClick = { controller.select(row.id) }, shape = MaterialTheme.shapes.large) {
                                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    ProfileAvatar(null, row.authorName, Modifier.size(44.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(row.habitName, style = MaterialTheme.typography.titleMedium,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Row(verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(row.authorName, Modifier.weight(1f, fill = false),
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(beijingTime(row.submittedAt).substringAfter('-'),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    if (!inbox) AppBadge(reviewStatus(row.status))
                                    AppIcon(AppSymbol.Arrow, tint = MaterialTheme.colorScheme.primary, size = 20.dp)
                                }
                            }
                        }
                    }
                } else key(detail.id) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        HabitGroup {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                ProfileAvatar(null, detail.authorName, Modifier.size(44.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(detail.authorName, style = MaterialTheme.typography.titleMedium)
                                    Text(beijingTime(detail.submittedAt), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                AppBadge(reviewStatus(detail.status), symbol = if (inbox) AppSymbol.Clock else AppSymbol.Records)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                            Text(detail.habitName, style = MaterialTheme.typography.titleLarge)
                            detail.note?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                            ReviewGallery(detail.images, state.images)
                        }
                    }
                    if (inbox && detail.canDecide && detail.status == "Pending") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AppSecondaryButton({ controller.refresh(vote = false) }, Modifier.weight(1f), enabled = !state.busy) {
                                Text("不通过")
                            }
                            AppButton({ controller.refresh(vote = true) }, Modifier.weight(1f), enabled = !state.busy) {
                                AppIcon(AppSymbol.Check, size = 18.dp)
                                Spacer(Modifier.width(6.dp))
                                Text("通过")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewGallery(ids: List<String>, images: Map<String, ByteArray>) {
    val columns = when (ids.size) { 1 -> 1; 3 -> 3; else -> 2 }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ids.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { id ->
                    val bytes = images[id]
                    key(id, bytes) {
                        var expanded by remember { mutableStateOf(false) }
                        var failed by remember { mutableStateOf(false) }
                        val picture by produceState<android.graphics.Bitmap?>(null) {
                            if (bytes != null) {
                                value = decodeEvidence(bytes)
                                failed = value == null
                            }
                        }
                        val bitmap = picture?.asImageBitmap()
                        Box(Modifier.weight(1f).aspectRatio(if (columns == 1) 1.2f else 1f)
                            .clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center) {
                            if (bitmap != null) {
                                Image(bitmap, "放大查看打卡图片", Modifier.fillMaxSize().clickable { expanded = true },
                                    contentScale = ContentScale.Crop)
                                if (expanded) EvidenceViewer(bitmap) { expanded = false }
                            } else if (failed) Text("图片无法显示", style = MaterialTheme.typography.bodySmall)
                            else CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
