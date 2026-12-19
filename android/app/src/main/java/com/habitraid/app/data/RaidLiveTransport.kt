package com.habitraid.app.data

import com.microsoft.signalr.HubConnectionBuilder
import io.reactivex.rxjava3.core.Completable
import io.reactivex.rxjava3.core.Single
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class RaidChanged(val runId: String = "", val version: Int = 0)
fun interface RaidLiveConnection { fun close() }
interface RaidLiveTransport {
    fun onReportReady(listener: () -> Unit) {}
    suspend fun connect(token: String, runId: String, changed: (RaidChanged) -> Unit,
        closed: () -> Unit): RaidLiveConnection
}

/** Pushes are invalidation hints. Only an authenticated HTTP snapshot updates battle data. */
class SignalRRaidTransport(private val baseUrl: String = com.habitraid.app.BuildConfig.API_BASE_URL) : RaidLiveTransport {
    private var reportReady: () -> Unit = {}
    override fun onReportReady(listener: () -> Unit){reportReady=listener}
    override suspend fun connect(token: String, runId: String, changed: (RaidChanged) -> Unit,
        closed: () -> Unit): RaidLiveConnection {
        val hub = HubConnectionBuilder.create(baseUrl.trimEnd('/') + "/hubs/raid")
            .withAccessTokenProvider(Single.just(token)).build()
        hub.on("RaidChanged", changed, RaidChanged::class.java)
        hub.on("RaidReportReady", { notice: RaidReportNotice -> if(notice.runId==runId && notice.target=="raid-report")reportReady() }, RaidReportNotice::class.java)
        hub.onClosed { closed() }
        fun stop() { hub.stop().subscribe({}, { /* Recovery is owned by the monitor. */ }) }
        try {
            hub.start().awaitCompletion()
            hub.invoke("Subscribe", runId).awaitCompletion()
            return RaidLiveConnection { stop() }
        } catch (error: Throwable) {
            stop()
            throw error
        }
    }
}

private suspend fun Completable.awaitCompletion(): Unit = suspendCancellableCoroutine { continuation ->
    val disposable = subscribe({ if (continuation.isActive) continuation.resume(Unit) },
        { if (continuation.isActive) continuation.resumeWithException(it) })
    continuation.invokeOnCancellation { disposable.dispose() }
}
