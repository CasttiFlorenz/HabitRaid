package com.habitraid.app.ui

import androidx.compose.foundation.clickable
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
            Column(Modifier.systemBarsPadding().padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppPageHeader(when(state.page) { ReadingPage.Report -> "个人周报"; ReadingPage.Inbox -> "待我审核"; else -> "图文归档" }, back)
                if (state.page == ReadingPage.Report) WeeklySection(state, controller) else {
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.message?.let { AppBadge(it) }
                    if (!state.busy && state.message != null) TextButton(onClick = { controller.refresh() }) { Text("重试") }
                    val detail = state.detail
                    if (detail == null) {
                        if (state.rows.isEmpty() && !state.busy) AppEmptyState(AppSymbol.Records, "暂无图文记录")
                        state.rows.forEach { row -> HabitGroup {
                            AppSectionTitle(row.habitName, symbol = AppSymbol.Leaf)
                            Text("${row.authorName}  ${reviewStatus(row.status)}")
                            Text(beijingTime(row.submittedAt))
                            AppSecondaryButton(onClick = { controller.select(row.id) }) { Text("查看图文") }
                        } }
                    } else HabitGroup {
                        AppSectionTitle(detail.habitName, symbol = AppSymbol.Leaf)
                        Text("${detail.authorName}  ${reviewStatus(detail.status)}")
                        detail.note?.let { Text(it) }
                        detail.images.forEach { id ->
                            val bytes = state.images[id]
                            var expanded by remember(id, bytes) { mutableStateOf(false) }
                            val bitmap by produceState<android.graphics.Bitmap?>(null, id, bytes) {
                                value = null
                                if (bytes != null) value = decodeEvidence(bytes)
                            }
                            val current = bitmap
                            if (current != null && bytes != null) {
                                Image(current.asImageBitmap(), "打卡图片", Modifier.fillMaxWidth().heightIn(max = 360.dp)
                                    .clickable { expanded = true })
                                if (expanded) EvidenceViewer(current.asImageBitmap()) { expanded = false }
                            } else Text("图片加载中")
                        }
                        if (state.page == ReadingPage.Inbox && detail.canDecide && detail.status == "Pending") {
                            AppButton(onClick = { controller.refresh(vote = true) }, enabled = !state.busy) { Text("通过") }
                            AppSecondaryButton(onClick = { controller.refresh(vote = false) }, enabled = !state.busy) { Text("不通过") }
                        }
                    }
                }
            }
        }
    }
}
