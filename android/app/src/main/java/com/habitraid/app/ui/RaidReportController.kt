package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RaidReportStage { Closed, Loading, Settling, Completed, Failed, Denied, NotEnded }
data class RaidReportState(val runId: String? = null, val stage: RaidReportStage = RaidReportStage.Closed,
    val report: RaidReport? = null, val loading: Boolean = false, val message: String? = null)
class RaidReportController(private val scope: CoroutineScope, private val read: suspend (String) -> RaidReport,
    private val unauthorized: () -> Unit, private val pollMillis: Long = 5_000) {
    private val mutableState=MutableStateFlow(RaidReportState())
    val state=mutableState.asStateFlow()
    private var owner: String?=null
    private var generation=0
    private var job: Job?=null
    private var foreground=true
    fun attach(account: String?) {if(owner!=account){close();owner=account}}
    fun open(runId: String) {
        if(owner==null || runId.isBlank() || mutableState.value.runId==runId)return
        close();mutableState.value=RaidReportState(runId,RaidReportStage.Loading)
        refresh()
    }
    fun close(){generation++;job?.cancel();job=null;mutableState.value=RaidReportState()}
    fun pause(){foreground=false;generation++;job?.cancel();job=null;mutableState.value=mutableState.value.copy(loading=false)}
    fun resume(){foreground=true;if(mutableState.value.runId!=null && mutableState.value.stage !in setOf(RaidReportStage.Completed,RaidReportStage.Denied,RaidReportStage.NotEnded))refresh()}
    fun refresh() {
        val run=mutableState.value.runId ?: return
        if(owner==null || !foreground)return
        val epoch=++generation;job?.cancel()
        job=scope.launch {
            while(isActive && epoch==generation) {
                mutableState.value=mutableState.value.copy(loading=true,message=null)
                try {
                    val report=withTimeout(15_000){read(run)}
                    if(epoch!=generation)return@launch
                    require(report.runId==run && report.phase in setOf("settling","completed"))
                    require(report.phase!="completed" || report.reward!=null)
                    val done=report.phase=="completed"
                    mutableState.value=RaidReportState(run,if(done)RaidReportStage.Completed else RaidReportStage.Settling,
                        report.copy(reward=report.reward.takeIf{done}))
                    if(done)return@launch
                }catch(e:Exception) {
                    if(e is CancellationException && e !is TimeoutCancellationException)throw e
                    if(epoch!=generation)return@launch
                    if(e is ApiFailure && e.status==401){close();unauthorized();return@launch}
                    val stage=when {
                        e is ApiFailure && e.status in setOf(403,404) -> RaidReportStage.Denied
                        e is ApiFailure && e.errorCode=="raid_not_ended" -> RaidReportStage.NotEnded
                        else -> RaidReportStage.Failed
                    }
                    mutableState.value=RaidReportState(run,stage,message=when(stage){
                        RaidReportStage.Denied -> "无权查看或场次不存在，已停止刷新"
                        RaidReportStage.NotEnded -> "本场尚未结束，请返回副本入口查看战况"
                        else -> "报告读取失败，请检查网络后重试；不能据此判断奖励结果"
                    });return@launch
                }
                delay(pollMillis)
            }
        }
    }
}

data class RaidReportInboxState(val notices: List<RaidReportNotice> = emptyList(),val loading: Boolean=false,val message: String?=null)
class RaidReportInboxController(private val scope: CoroutineScope,private val store: RaidReportNoticeStore,
    private val read: suspend () -> List<RaidReportNotice>,private val ack: suspend (String) -> Unit,private val unauthorized: () -> Unit) {
    private val mutableState=MutableStateFlow(RaidReportInboxState())
    val state=mutableState.asStateFlow()
    private var owner: String?=null
    private var generation=0
    private var job: Job?=null
    fun attach(account: String?) {
        if(owner==account)return
        pause();owner=account;mutableState.value=RaidReportInboxState()
        if(account!=null) {
            try{mutableState.value=RaidReportInboxState(store.read(account))}
            catch(_:Exception){mutableState.value=RaidReportInboxState(message="本机通知读取失败，请重试")}
            refresh()
        }
    }
    fun pause(){generation++;job?.cancel();job=null;mutableState.value=mutableState.value.copy(loading=false)}
    fun refresh() {
        val account=owner ?: return
        if(job?.isActive==true)return
        val epoch=generation
        job=scope.launch {
            mutableState.value=mutableState.value.copy(loading=true,message=null)
            try {
                val local=store.read(account)
                val incoming=withTimeout(15_000){read()}
                if(epoch!=generation)return@launch
                val merged=local.associateBy{it.notificationId}.toMutableMap()
                incoming.forEach{n->
                    require(n.target=="raid-report" && n.runId.isNotBlank() && n.notificationId.isNotBlank())
                    require(merged[n.notificationId]?.runId in setOf(null,n.runId))
                    merged[n.notificationId]=n
                }
                val all=merged.values.toList();store.write(account,all)
                mutableState.value=RaidReportInboxState(all,loading=true)
                var failed=false
                for(n in incoming.distinctBy{it.notificationId}) {
                    if(epoch!=generation)return@launch
                    try{withTimeout(15_000){ack(n.notificationId)}}catch(e:Exception){
                        if(e is CancellationException && e !is TimeoutCancellationException)throw e
                        if(e is ApiFailure && e.status==401)throw e
                        failed=true
                    }
                }
                if(epoch==generation)mutableState.value=RaidReportInboxState(all,message=if(failed)"通知已保存在本机，确认失败；刷新时重试" else null)
            }catch(e:Exception) {
                if(e is CancellationException && e !is TimeoutCancellationException)throw e
                if(epoch!=generation)return@launch
                if(e is ApiFailure && e.status==401){attach(null);unauthorized()}
                else mutableState.value=mutableState.value.copy(loading=false,message="结算通知未更新，请重试；已保存的入口仍可打开")
            }
        }
    }
}

fun raidReportReason(reason: String)=when(reason){"Victory"->"胜利";"Wipe"->"全队倒地";"Timeout"->"时间耗尽";else->"未知结束原因（$reason）"}
fun raidNoRewardReason(reason: String)=when(reason){"raid_wipe"->"全队倒地，本场无奖励";"raid_timeout"->"时间耗尽，本场无奖励";"no_contribution"->"本人无贡献，本场无奖励";"no_recorded_grant"->"历史记录没有发放凭据";else->"无奖励：$reason"}
