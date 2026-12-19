package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class RaidCheckInReturnState(val owner: String, val target: BattleTarget, val team: SquadInfo?,
    val loading: Boolean = false, val message: String? = null)
class RaidCheckInReturnController(private val scope: CoroutineScope,
    private val read: suspend (BattleTarget) -> RaidBattleSnapshot,
    private val completed: (RaidCheckInReturnState, RaidBattleSnapshot) -> Unit,
    private val unauthorized: () -> Unit) {
    private val mutableState = MutableStateFlow<RaidCheckInReturnState?>(null)
    val state = mutableState.asStateFlow()
    private var generation = 0
    private var job: Job? = null
    fun clear() { generation++; job?.cancel(); job=null; mutableState.value=null }
    fun interrupt() {
        val ticket=mutableState.value ?: return
        if(!ticket.loading)return
        generation++;job?.cancel();job=null
        mutableState.value=ticket.copy(loading=false,message="页面已切换，请重新点击返回原场次")
    }
    fun begin(owner: String, target: BattleTarget, team: SquadInfo?) {
        clear(); mutableState.value = RaidCheckInReturnState(owner,target,team)
    }
    fun resume(owner: String?) {
        val ticket=mutableState.value ?: return
        if(ticket.owner!=owner || ticket.loading) return
        val epoch=generation
        mutableState.value=ticket.copy(loading=true,message=null)
        job=scope.launch {
            try {
                val snapshot=withTimeout(15_000){read(ticket.target)}
                if(epoch!=generation)return@launch
                require(snapshot.runId==ticket.target.runId && snapshot.phase in setOf("active","settling","completed"))
                mutableState.value=null
                completed(ticket,snapshot)
            } catch(error:Exception) {
                if(error is CancellationException && error !is TimeoutCancellationException)throw error
                if(epoch!=generation)return@launch
                if(error is ApiFailure && error.status==401){clear();unauthorized()}
                else mutableState.value=ticket.copy(message="原场次尚未查回，请检查网络或权限后重试；不会创建新场次")
            }
        }
    }
}
data class RaidCheckInOptions(val habits: List<HabitSummary>, val message: String)
fun raidCheckInOptions(list: HabitListState): RaidCheckInOptions {
    val eligible=list.items.filter { habitHomeAction(it,list.cards[it.id]) in setOf(HabitHomeAction.Count,HabitHomeAction.StartTimer,HabitHomeAction.ContinueTimer) }
    val incomplete=list.loading || list.items.any { h ->
        val card=list.cards[h.id]
        card==null || !card.planLoaded || (card.plan?.weeklyTargetDays!=null && card.progress==null)
    }
    return RaidCheckInOptions(eligible,when {
        eligible.isNotEmpty() -> "选择可打卡习惯补充行动点，完成后返回原场次"
        incomplete -> "可打卡习惯尚未加载完整，请刷新习惯后重试"
        else -> "当前没有可立即打卡的习惯：可能已完成今日打卡、未设置方案或已归档。可新建或配置习惯，也可直接返回原场次。"
    })
}
