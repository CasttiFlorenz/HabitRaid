package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RecordsState(
    val owner: String? = null, val category: RecordCategory = RecordCategory.CheckIns,
    val items: List<AccountRecord> = emptyList(), val page: Int = 0, val hasMore: Boolean = false,
    val loading: Boolean = false, val failedPage: Int? = null
) {
    val busy get() = loading
}

internal class RecordsController(
    private val scope: CoroutineScope,
    private val read: suspend (RecordCategory, Int) -> RecordsPage,
    private val unauthorized: () -> Unit
) {
    private val mutable = MutableStateFlow(RecordsState())
    val state = mutable.asStateFlow()
    private var generation = 0
    private var job: Job? = null

    fun attach(owner: String?) {
        generation++
        job?.cancel()
        mutable.value = RecordsState(owner)
    }

    fun select(category: RecordCategory) {
        val current = state.value
        if (current.owner == null) return
        generation++
        job?.cancel()
        mutable.value = RecordsState(current.owner, category)
        refresh()
    }

    fun refresh() = load(1)
    fun retry() { state.value.failedPage?.let(::load) }
    fun more() {
        val current = state.value
        if (current.hasMore && current.failedPage == null) load(current.page + 1)
    }

    private fun load(page: Int) {
        val previous = state.value
        if (previous.owner == null || previous.busy) return
        mutable.value = previous.copy(loading = true, failedPage = null)
        launchRequest(onFailure = { mutable.value = previous.copy(failedPage = page) }, onSuccess = { mutable.value = it }) {
            val response = read(previous.category, page)
            require(response.page == page && (!response.hasMore || response.items.isNotEmpty()))
            val combined = if (page == 1) response.items else previous.items + response.items
            RecordsState(previous.owner, previous.category, combined.distinctBy { it.id }, page, response.hasMore)
        }
    }

    private fun <T> launchRequest(onFailure: (Exception) -> Unit, onSuccess: (T) -> Unit,
        request: suspend () -> T) {
        val epoch = ++generation
        job = scope.launch {
            try {
                val result = withTimeout(15_000) { request() }
                if (epoch != generation) return@launch
                onSuccess(result)
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (epoch != generation) return@launch
                if (error is ApiFailure && error.status == 401) {
                    attach(null)
                    unauthorized()
                } else onFailure(error)
            }
        }
    }
}
