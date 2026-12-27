package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.*
import java.time.temporal.TemporalAdjusters

internal enum class ReadingPage { Report, Inbox, Archive }
internal data class ReadingState(val owner: String? = null, val page: ReadingPage? = null,
    val week: LocalDate = monday(), val reportWeek: LocalDate = week,
    val report: WeeklyReading? = null, val previousReport: WeeklyReading? = null,
    val rows: List<ReviewReading> = emptyList(),
    val detail: ReviewReading? = null, val images: Map<String, ByteArray> = emptyMap(),
    val busy: Boolean = false, val message: String? = null)
internal fun monday(): LocalDate = LocalDate.now(ZoneId.of("Asia/Shanghai"))
    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

internal class ReadingController(private val scope: CoroutineScope,
    private val report: suspend (String) -> WeeklyReading,
    private val list: suspend (String?) -> List<ReviewReading>,
    private val detail: suspend (String) -> ReviewReading,
    private val image: suspend (String) -> ByteArray,
    private val decide: suspend (String, Boolean) -> Unit,
    private val unauthorized: () -> Unit) {
    private val mutable = MutableStateFlow(ReadingState())
    val state = mutable.asStateFlow()
    private var epoch = 0
    private var visible = false
    private var job: Job? = null
    private var resumeDetailId: String? = null
    private suspend fun readWeek(date: LocalDate): WeeklyReading = try {
        report(date.toString())
    } catch (failure: ApiFailure) {
        if (failure.status != 404) throw failure
        WeeklyReading("Unavailable", false, emptyList(), emptyMap())
    }

    fun attach(owner: String?) { resumeDetailId = null; epoch++; job?.cancel(); visible = false; mutable.value = ReadingState(owner) }
    fun open(page: ReadingPage) {
        resumeDetailId = null
        epoch++; job?.cancel()
        mutable.value = state.value.copy(page = page, detail = null, images = emptyMap(),
            reportWeek = if (page == ReadingPage.Report) monday() else state.value.reportWeek,
            report = null, previousReport = null, rows = emptyList(), busy = false, message = null)
        visible(true)
    }
    fun visible(value: Boolean) {
        visible = value; epoch++; job?.cancel()
        val old = state.value
        if (!value && old.page == ReadingPage.Inbox) {
            // Keep only navigation state until the server confirms access again.
            resumeDetailId = old.detail?.id ?: resumeDetailId
            mutable.value = old.copy(busy = false, rows = emptyList(), detail = null, images = emptyMap())
        } else mutable.value = old.copy(busy = false, images = emptyMap())
        if (value && old.page != null) refresh()
    }
    fun close(): Boolean {
        if (state.value.detail != null) { epoch++; job?.cancel(); mutable.value = state.value.copy(detail = null, images = emptyMap(), busy = false); refresh(); return false }
        visible(false); mutable.value = state.value.copy(page = null); return true
    }
    fun week(delta: Long) {
        val old = state.value
        val date = (if (old.page == ReadingPage.Report) old.reportWeek else old.week).plusWeeks(delta)
        selectWeek(date)
    }
    fun selectWeek(monday: LocalDate) {
        val old = state.value
        if (old.page != ReadingPage.Report && old.page != ReadingPage.Archive) return
        if (monday.dayOfWeek != DayOfWeek.MONDAY || monday > com.habitraid.app.ui.monday()) return
        val date = monday
        epoch++; job?.cancel()
        mutable.value = old.copy(week = if (old.page == ReadingPage.Archive) date else old.week,
            reportWeek = if (old.page == ReadingPage.Report) date else old.reportWeek,
            report = null, previousReport = null, rows = emptyList(), detail = null, images = emptyMap(), busy = false, message = null)
        refresh()
    }
    fun select(id: String) { epoch++; job?.cancel(); mutable.value = state.value.copy(detail = state.value.rows.find { it.id == id }, images = emptyMap(), busy = false); refresh() }
    fun refresh(vote: Boolean? = null) {
        if (!visible || state.value.owner == null || state.value.page == null || state.value.busy) return
        val generation = ++epoch
        mutable.value = state.value.copy(busy = true, message = null)
        job = scope.launch {
            try {
                do {
                    val old = state.value
                    if (old.page == ReadingPage.Report) {
                        val week = old.reportWeek
                        val current = week == monday()
                        val result = readWeek(week)
                        if (generation != epoch || !visible) return@launch
                        mutable.value = state.value.copy(report = result, busy = current)
                        val previous = if (current) readWeek(week.minusWeeks(1)) else null
                        if (generation != epoch || !visible) return@launch
                        mutable.value = state.value.copy(previousReport = previous, busy = false)
                        if ((previous ?: result).status != "Generating") return@launch
                    } else {
                        if (vote != null && old.page == ReadingPage.Inbox && old.detail?.canDecide == true) {
                            // Revalidate before every decision; races are still resolved by the server.
                            val latest = detail(old.detail.id)
                            if (generation != epoch) return@launch
                            if (latest.canDecide && latest.status == "Pending") decide(latest.id, vote)
                            if (generation != epoch) return@launch
                            mutable.value = state.value.copy(detail = null, images = emptyMap())
                        }
                        val rows = list(if (old.page == ReadingPage.Inbox) null else old.week.toString())
                        if (generation != epoch) return@launch
                        val selectedId = state.value.detail?.id ?: resumeDetailId
                        resumeDetailId = null
                        val selected = rows.firstOrNull { it.id == selectedId }
                        mutable.value = if (selected == null)
                            state.value.copy(rows = rows, detail = null, images = emptyMap())
                        else state.value.copy(rows = rows)
                        if (selected != null) {
                            val latest = detail(selected.id)
                            if (generation != epoch) return@launch
                            if (old.page == ReadingPage.Inbox && (!latest.canDecide || latest.status != "Pending")) {
                                mutable.value = state.value.copy(detail = null, images = emptyMap(), message = "请求已处理或已失效")
                            } else {
                                val bytes = linkedMapOf<String, ByteArray>()
                                // Only reuse bytes still referenced by a freshly authorized submission.
                                val cached = if (old.detail?.id == latest.id) old.images else emptyMap()
                                for (id in latest.images) {
                                    bytes[id] = cached[id] ?: image(id)
                                    if (generation != epoch) return@launch
                                }
                                mutable.value = state.value.copy(detail = latest, images = bytes)
                            }
                        }
                        mutable.value = state.value.copy(busy = false)
                        if (old.page != ReadingPage.Inbox) return@launch
                    }
                    delay(3000)
                } while (visible && generation == epoch)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (generation != epoch) return@launch
                if (error is ApiFailure && error.status == 401) { attach(null); unauthorized(); return@launch }
                resumeDetailId = null
                val lost = error is ApiFailure && error.status in setOf(403,404,409)
                val inbox = state.value.page == ReadingPage.Inbox
                val clearPrivate = lost || inbox
                mutable.value = state.value.copy(
                    busy = false, rows = if (clearPrivate) emptyList() else state.value.rows,
                    detail = if (clearPrivate) null else state.value.detail, images = emptyMap(),
                    message = when {
                        error is ApiFailure && error.errorCode == "agent_settings_required" -> AGENT_SETUP_HINT
                        state.value.page == ReadingPage.Report -> "周报加载失败，请重试"
                        lost -> "请求已处理或无权查看，请刷新"
                        inbox -> "暂时无法确认审核权限，请刷新"
                        else -> "暂时无法加载，请重试；已有统计保留"
                    })
            }
        }
    }
}
