package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RaidConnectionStatus { Idle, Connecting, Live, Recovering, Paused, Unavailable }
data class RaidBattleState(val target: BattleTarget? = null, val snapshot: RaidBattleSnapshot? = null,
    val connection: RaidConnectionStatus = RaidConnectionStatus.Idle, val refreshing: Boolean = false,
    val message: String? = null, val serverNowMillis: Long? = null)

/** One session owns all requests, callbacks and timers; invalidation happens before disconnect. */
class RaidBattleMonitor(private val scope: CoroutineScope,
    private val read: suspend (BattleTarget) -> RaidBattleSnapshot,
    private val token: suspend () -> String, private val transport: RaidLiveTransport,
    private val unauthorized: () -> Unit,
    private val pollMillis: Long = 5_000, private val retryMillis: Long = 3_000,
    private val elapsedMillis: () -> Long = { System.nanoTime() / 1_000_000 }, private val tickMillis: Long = 1_000) {
    private val mutableState = MutableStateFlow(RaidBattleState())
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var job: Job? = null
    private var requests: Channel<Unit>? = null
    private var foreground = true

    fun open(target: BattleTarget?) {
        if (target == null) { close(); return }
        if (mutableState.value.target == target && job?.isActive == true) return
        val previous = mutableState.value.takeIf { it.target?.runId == target.runId && it.target.squadId == target.squadId }
        val id = ++generation
        job?.cancel(); requests?.close()
        mutableState.value = RaidBattleState(target, previous?.snapshot,
            if (foreground) RaidConnectionStatus.Connecting else RaidConnectionStatus.Paused)
        if (!foreground) return
        val queue = Channel<Unit>(Channel.CONFLATED)
        requests = queue
        fun current() = generation == id
        job = scope.launch {
            coroutineScope {
                val sessionScope = this
                val initial = CompletableDeferred<Unit>()
                var requiredVersion = previous?.snapshot?.version ?: -1
                var queriedVersion = -1
                var serverAnchor: Long? = null
                var elapsedAnchor = elapsedMillis()
                var lastBoundaryQuery: Long? = null
                val fetcher = launch {
                    for (ignored in queue) {
                        if (!current()) break
                        mutableState.value = mutableState.value.copy(refreshing = true)
                        try {
                            val snapshot = withTimeout(15_000) { read(target) }
                            if (!current()) break
                            require(snapshot.runId == target.runId && snapshot.version >= 0) { "Wrong battle identity" }
                            queriedVersion = snapshot.version
                            val old = mutableState.value.snapshot
                            if (old == null || snapshot.version >= old.version) {
                                serverAnchor = raidInstant(snapshot.serverTime)
                                elapsedAnchor = elapsedMillis()
                                mutableState.value = mutableState.value.copy(snapshot = snapshot, message = null,
                                    serverNowMillis = serverAnchor)
                            }
                        } catch (error: Exception) {
                            if (error is CancellationException && error !is TimeoutCancellationException) throw error
                            if (!current()) break
                            if (error is ApiFailure && error.status in setOf(401, 403, 404)) {
                                mutableState.value = mutableState.value.copy(snapshot = null,
                                    connection = RaidConnectionStatus.Unavailable, message = "场次已无法访问，请返回重新登录或选择场次")
                                if (error.status == 401) unauthorized()
                                this@coroutineScope.cancel()
                                break
                            }
                            mutableState.value = mutableState.value.copy(message = "战况未更新，正在重试；当前为上次读取的数据")
                        } finally {
                            if (current()) mutableState.value = mutableState.value.copy(refreshing = false)
                            initial.complete(Unit)
                        }
                    }
                }
                queue.trySend(Unit)
                launch {
                    while (isActive) {
                        delay(tickMillis)
                        if (!current()) break
                        val anchor = serverAnchor ?: continue
                        val now = anchor + (elapsedMillis() - elapsedAnchor).coerceAtLeast(0)
                        val snapshot = mutableState.value.snapshot ?: continue
                        if (snapshot.phase != "active") continue
                        mutableState.value = mutableState.value.copy(serverNowMillis = now)
                        val due = listOfNotNull(raidInstant(snapshot.endsAt), raidInstant(snapshot.nextMidnight)).any { it <= now }
                        if (due && (lastBoundaryQuery == null || elapsedMillis() - lastBoundaryQuery!! >= pollMillis)) {
                            lastBoundaryQuery = elapsedMillis()
                            queue.trySend(Unit) // Never change HP here. Only the server may settle a night.
                        }
                    }
                }
                // Poll whenever push is unavailable, or a hint is ahead of the queried snapshot.
                launch {
                    while (isActive) {
                        delay(pollMillis)
                        if (current() && (mutableState.value.connection != RaidConnectionStatus.Live ||
                                mutableState.value.message != null || requiredVersion > queriedVersion)) queue.trySend(Unit)
                    }
                }
                launch {
                    initial.await() // HTTP first, then subscribe; query again to cover the subscription gap.
                    while (isActive && current()) {
                        val disconnected = CompletableDeferred<Unit>()
                        var connection: RaidLiveConnection? = null
                        try {
                            connection = withTimeout(15_000) {
                                transport.connect(token(), target.runId, changed = { hint ->
                                    sessionScope.launch {
                                        if (current() && hint.runId == target.runId && hint.version >
                                                (mutableState.value.snapshot?.version ?: -1)) {
                                            requiredVersion = maxOf(requiredVersion, hint.version)
                                            queue.trySend(Unit)
                                        }
                                    }
                                }, closed = { disconnected.complete(Unit) })
                            }
                            if (!current()) break
                            mutableState.value = mutableState.value.copy(connection = RaidConnectionStatus.Live)
                            queue.trySend(Unit)
                            disconnected.await()
                        } catch (error: Exception) {
                            if (error is CancellationException && error !is TimeoutCancellationException) throw error
                        } finally {
                            connection?.close()
                        }
                        if (current()) mutableState.value = mutableState.value.copy(connection = RaidConnectionStatus.Recovering)
                        queue.trySend(Unit)
                        delay(retryMillis)
                    }
                }
                fetcher.join()
            }
        }
    }

    fun refresh() {
        if (job?.isActive != true && foreground) open(mutableState.value.target)
        else requests?.trySend(Unit)
    }
    fun reconnect() {
        val target = mutableState.value.target ?: return
        job?.cancel(); job = null
        open(target)
    }
    fun pause() {
        foreground = false; generation++; job?.cancel(); job = null; requests?.close(); requests = null
        if (mutableState.value.target != null) mutableState.value = mutableState.value.copy(
            connection = RaidConnectionStatus.Paused, refreshing = false, message = "已暂停实时连接，返回前台后更新")
    }
    fun resume() { foreground = true; mutableState.value.target?.let { open(it) } }
    fun close() {
        generation++; job?.cancel(); job = null; requests?.close(); requests = null
        mutableState.value = RaidBattleState()
    }
}
