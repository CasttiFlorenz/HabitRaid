package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RaidHistoryState(val open: Boolean = false, val items: List<RaidHistoryEntry> = emptyList(),
    val loaded: Boolean = false, val loading: Boolean = false, val nextCursor: String? = null,
    val message: String? = null, val owner: String? = null)

class RaidHistoryController(private val scope: CoroutineScope,
    private val read: suspend (String?) -> RaidHistoryPage, private val unauthorized: () -> Unit) {
    private val mutableState = MutableStateFlow(RaidHistoryState())
    val state = mutableState.asStateFlow()
    private var owner: String? = null
    private var generation = 0
    private var job: Job? = null
    private var failedCursor: String? = null

    fun attach(account: String?) {
        if (owner == account) return
        pause(); owner = account; failedCursor = null
        mutableState.value = RaidHistoryState(owner = account)
    }
    fun open() {
        if (owner == null) return
        mutableState.value = mutableState.value.copy(open = true)
        if (!state.value.loaded && state.value.message == null) refresh()
    }
    fun close() { pause(); mutableState.value = state.value.copy(open = false) }
    fun pause() { generation++; job?.cancel(); job = null; mutableState.value = state.value.copy(loading = false) }
    fun resume() { if (state.value.open && !state.value.loaded && state.value.message == null) refresh() }
    fun refresh() = load(null)
    fun retry() = load(failedCursor)
    fun more() { if (state.value.loaded) state.value.nextCursor?.let { load(it) } }

    private fun load(cursor: String?) {
        if (owner == null || !state.value.open || state.value.loading) return
        val epoch = ++generation
        mutableState.value = state.value.copy(loading = true, message = null)
        job = scope.launch {
            try {
                val page = withTimeout(15_000) { read(cursor) }
                if (epoch != generation) return@launch
                require(page.nextCursor == null || page.nextCursor != cursor)
                require(page.items.isNotEmpty() || page.nextCursor == null)
                val entries = if (cursor == null) page.items else state.value.items + page.items
                mutableState.value = state.value.copy(items = entries.distinctBy { it.raidRunId },
                    loaded = true, loading = false, nextCursor = page.nextCursor, message = null)
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (epoch != generation) return@launch
                if (error is ApiFailure && error.status == 401) { attach(null); unauthorized(); return@launch }
                failedCursor = cursor
                mutableState.value = state.value.copy(loading = false,
                    message = if (cursor == null) "战报历史加载失败，请检查网络后重试" else "更多战报加载失败，已加载记录仍可查看")
            }
        }
    }
}

fun raidHistoryOutcome(outcome: String) = when (outcome) {
    "Victory" -> "胜利"; "Wipe" -> "全队倒地"; "Timeout" -> "时间耗尽"; else -> "结局待确认"
}
fun raidHistoryPhase(phase: String) = when (phase) {
    "Completed" -> "已结算"; "Pending", "Processing" -> "结算处理中"
    "Failed" -> "结算待重试"; else -> "结算状态待核实"
}
