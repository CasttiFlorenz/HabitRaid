package com.habitraid.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.habitraid.app.data.AccountRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun HistoryDetail(item: AccountRecord.CheckIn, model: HomeViewModel, close: () -> Unit) {
    val record = item.record
    val review = record.plan?.method == "review"
    val hidden = item.reviewedByMe && item.submitterName == null
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.systemBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                AppPageHeader(if (item.reviewedByMe) "审核详情" else "打卡详情", close, "返回打卡记录")
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    CompletionHero(item)
                    if (review && !hidden) {
                        item.note?.takeIf(String::isNotBlank)?.let { note ->
                            HabitGroup { Text(note, style = MaterialTheme.typography.bodyLarge) }
                        }
                        if (item.imageIds.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val cells = if (item.imageIds.size == 1) 1 else if (item.imageIds.size == 3) 3 else 2
                                item.imageIds.chunked(cells).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        row.forEach { id ->
                                            key(id) {
                                                HistoryPicture(id, model, Modifier.weight(1f)
                                                    .aspectRatio(if (cells == 1) 1.35f else 1f))
                                            }
                                        }
                                        repeat(cells - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                    HabitGroup {
                        if (!hidden) item.submittedAtUtc?.let {
                            DetailLine(AppSymbol.Calendar, if (review) "提交时间" else "打卡时间", beijingTime(it))
                        }
                        if (review) item.approvedAt?.let { DetailLine(AppSymbol.Check, "通过时间", beijingTime(it)) }
                        if (!item.reviewedByMe && record.pointsAwarded > 0)
                            DetailLine(AppSymbol.Bolt, "行动点", "+${record.pointsAwarded}")
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailLine(symbol: AppSymbol, label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppIcon(symbol, tint = MaterialTheme.colorScheme.primary, size = 18.dp)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun CompletionHero(item: AccountRecord.CheckIn) {
    val record = item.record
    val plan = record.plan
    val review = plan?.method == "review"
    val timed = plan?.method == "timed"
    val symbol = when {
        item.reviewedByMe -> AppSymbol.People
        review -> AppSymbol.Records
        timed -> AppSymbol.Clock
        else -> AppSymbol.Leaf
    }
    Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
        .background(Brush.linearGradient(listOf(Color(0xff5947d6), Color(0xff32295e))))
        .padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppIcon(symbol, tint = Color.White, size = 22.dp)
            Text(item.habitName, Modifier.weight(1f), color = Color.White,
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (review && record.status == "Expired") AppBadge("已过期", tone = AppTone.Muted, symbol = AppSymbol.Clock)
            else if (review) AppBadge(if (item.reviewedByMe) "我已通过" else reviewStatus(record.status))
            else if (record.status == "Withdrawn") AppBadge("已撤回")
        }
        if (item.reviewedByMe) item.submitterName?.let {
            Text("提交人  $it", style = MaterialTheme.typography.bodyLarge, color = Color.White)
        }
        if (!review) {
            val actual = record.actualValue ?: 0
            val target = (if (timed) plan?.targetDurationSeconds else plan?.targetCount) ?: 0
            fun format(amount: Int) = if (timed) durationLabel(amount) else "$amount ${plan?.unit?.takeIf { it.isNotBlank() } ?: "次"}"
            Text(format(actual), color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            if (target > 0) {
                val progress = actual.toFloat() / target
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(progress.coerceIn(0f, 1f)).clip(CircleShape).background(Color(0xff7cebd8)))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("目标  ${format(target)}", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    Text("${actual.toLong() * 100 / target}%", style = MaterialTheme.typography.labelLarge, color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun HistoryPicture(id: String, model: HomeViewModel, modifier: Modifier) {
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var picture by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(id, retry) {
        failed = false
        try {
            val bytes = model.historyImage(id)
            picture = decodeEvidence(bytes)
            failed = picture == null
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val bitmap = picture
    Box(modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap.asImageBitmap(), "放大查看打卡图片", Modifier.fillMaxSize().clickable { expanded = true },
            contentScale = ContentScale.Crop)
        else if (failed) TextButton(onClick = { retry++ }) { Text("重新加载") }
        else CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
    }
    if (expanded && bitmap != null) EvidenceViewer(bitmap.asImageBitmap()) { expanded = false }
}

@Composable
internal fun EvidenceViewer(picture: ImageBitmap, close: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Image(picture, "打卡图片", Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { close() }, onDoubleTap = { at ->
                        scale = if (scale > 1f) 1f else 2f
                        pan = (Offset(size.width / 2f, size.height / 2f) - at) * (scale - 1f)
                    })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { center, delta, zoom, _ ->
                        val next = (scale * zoom).coerceIn(1f, 5f)
                        val focus = center - Offset(size.width / 2f, size.height / 2f)
                        val proposed = focus + (pan - focus) * (next / scale) + delta
                        val maxX = size.width * (next - 1f) / 2f
                        val maxY = size.height * (next - 1f) / 2f
                        pan = Offset(proposed.x.coerceIn(-maxX, maxX), proposed.y.coerceIn(-maxY, maxY))
                        scale = next
                    }
                }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y },
                contentScale = ContentScale.Fit)
            IconButton(onClick = close, modifier = Modifier.systemBarsPadding().padding(12.dp)
                .background(Color.Black.copy(alpha = 0.5f), CircleShape)) {
                AppIcon(AppSymbol.Back, "关闭图片", tint = Color.White)
            }
        }
    }
}

internal suspend fun decodeEvidence(bytes: ByteArray) = withContext(Dispatchers.Default) {
    val config = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, config)
    config.inJustDecodeBounds = false
    config.inSampleSize = 1
    while (maxOf(config.outWidth, config.outHeight) / config.inSampleSize > 1600) config.inSampleSize *= 2
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, config)
}
