package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

@Composable
fun RaidHistoryPanel(state: RaidHistoryState, scroll: LazyListState, onBack: () -> Unit,
    onRefresh: () -> Unit, onRetry: () -> Unit, onMore: () -> Unit, onOpen: (String) -> Unit,
    modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppSectionTitle("副本战报历史", symbol = AppSymbol.Trophy)
        Row(Modifier.fillMaxWidth().zIndex(1f), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onBack) { Text("返回我的") }
            AppRefreshButton("刷新战报历史", !state.loading, onRefresh, state.loading)
        }
        state.message?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
            AppSecondaryButton(onClick = onRetry, enabled = !state.loading) { Text("重试加载战报") }
        }
        if (state.loaded && state.items.isEmpty() && !state.loading && state.message == null)
            AppEmptyState(AppSymbol.Records, "还没有副本战报", "参与副本并结束后，可以在这里重看战报")
        LazyColumn(state = scroll, modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
            verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(state.items, key = { it.raidRunId }) { entry ->
                Surface(onClick = { onOpen(entry.raidRunId) }, shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(entry.squadName, style = MaterialTheme.typography.titleMedium)
                            Text(beijingTime(entry.endedAtUtc), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            AppBadge(raidHistoryOutcome(entry.outcome),
                                tone = if (entry.outcome == "Victory") AppTone.Success else AppTone.Primary)
                            Text(raidHistoryPhase(entry.phase), style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        AppIcon(AppSymbol.Records, "查看战报", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (state.nextCursor != null) item {
                AppSecondaryButton(onClick = onMore, enabled = !state.loading,
                    modifier = Modifier.fillMaxWidth()) { Text(if (state.loading) "正在加载" else "加载更多战报") }
            }
        }
    }
}
