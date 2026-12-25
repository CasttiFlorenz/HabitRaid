package com.habitraid.app.ui

import android.graphics.BitmapFactory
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
    "Pending" -> "待审"; "Approved" -> "通过"; "Rejected" -> "拒绝"; "Expired" -> "过期"; else -> "失效"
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
                if (state.page != ReadingPage.Inbox && state.detail == null) {
                    val date = if (state.page == ReadingPage.Report) state.reportWeek else state.week
                    Text("$date 至 ${date.plusDays(6)}", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { controller.week(-1) }) { Text("上一周") }
                        TextButton(onClick = { controller.week(1) }, enabled = date < if (state.page == ReadingPage.Report) monday().minusWeeks(1) else monday()) { Text("下一周") }
                    }
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.message?.let { AppBadge(it) }
                AppSecondaryButton(onClick = { controller.refresh(retry = state.page == ReadingPage.Report && (state.report?.canRetry == true || state.report == null)) }, enabled = !state.busy) { Text("刷新 / 重试") }
                if (state.page == ReadingPage.Report) {
                    state.report?.let { report ->
                        if (report.status == "Generating") Text("建议正在生成，可以稍后返回查看。")
                        if (report.status == "Failed") Text("建议暂未生成，统计仍可查看，请重试。")
                        if (report.metrics.isEmpty()) AppEmptyState(AppSymbol.Leaf, "本周没有习惯统计")
                        report.metrics.forEach { metric -> HabitGroup {
                            AppSectionTitle(metric.name, symbol = AppSymbol.Leaf)
                            Text("完成 ${metric.completed} / 目标 ${metric.target} ${metric.unit}")
                            report.advice[metric.id]?.let { Text(it) }
                        } }
                    }
                } else {
                    val detail = state.detail
                    if (detail == null) {
                        if (state.rows.isEmpty() && !state.busy) AppEmptyState(AppSymbol.Records, "暂无图文记录")
                        state.rows.forEach { row -> HabitGroup {
                            AppSectionTitle(row.habitName, symbol = AppSymbol.Leaf)
                            Text("${row.authorName} · ${reviewStatus(row.status)}")
                            Text(beijingTime(row.submittedAt))
                            AppSecondaryButton(onClick = { controller.select(row.id) }) { Text("查看图文") }
                        } }
                    } else HabitGroup {
                        AppSectionTitle(detail.habitName, symbol = AppSymbol.Leaf)
                        Text("${detail.authorName} · ${reviewStatus(detail.status)}")
                        detail.note?.let { Text(it) }
                        detail.images.forEach { id ->
                            val bytes = state.images[id]
                            val bitmap = remember(bytes) { bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inSampleSize = 4 }) } }
                            if (bitmap != null) Image(bitmap.asImageBitmap(), "打卡图片", Modifier.fillMaxWidth().heightIn(max = 360.dp))
                            else Text("图片待加载，请刷新")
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
