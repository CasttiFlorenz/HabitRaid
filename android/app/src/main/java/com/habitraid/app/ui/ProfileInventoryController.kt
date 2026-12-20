package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ProfileInventorySnapshot(val profile: ProfileShowcase, val items: List<OwnedProfileItem>)
data class ProfileInventoryState(val snapshot: ProfileInventorySnapshot?=null, val loading: Boolean=false,
    val message: String?=null)
class ProfileInventoryController(private val scope: CoroutineScope,
    private val read: suspend () -> ProfileInventorySnapshot,private val updated: (ProfileShowcase) -> Unit,
    private val unauthorized: () -> Unit) {
    private val mutableState=MutableStateFlow(ProfileInventoryState())
    val state=mutableState.asStateFlow()
    private var owner: String?=null
    private var generation=0
    private var job: Job?=null
    fun attach(account: String?) {
        if(owner==account)return
        generation++;job?.cancel();job=null;owner=account;mutableState.value=ProfileInventoryState()
    }
    fun close(){generation++;job?.cancel();job=null}
    fun refresh() {
        val account=owner ?: return
        // A newer refresh cancels older reads, including a read begun before settlement.
        val epoch=++generation;job?.cancel()
        mutableState.value=mutableState.value.copy(loading=true,message=null)
        job=scope.launch {
            try {
                val data=withTimeout(20_000){read()}
                if(epoch!=generation)return@launch
                require(data.profile.email==account)
                mutableState.value=ProfileInventoryState(data)
                updated(data.profile)
            }catch(e:Exception) {
                if(e is CancellationException && e !is TimeoutCancellationException)throw e
                if(epoch!=generation)return@launch
                if(e is ApiFailure && e.status==401){attach(null);unauthorized()}
                else {
                    val previous = mutableState.value
                    val message = if (previous.snapshot == null) "资料与物品加载失败，报告仍可查看"
                        else "刷新失败，显示上次结果。报告仍可查看"
                    mutableState.value = previous.copy(loading = false, message = message)
                }
            }
        }
    }
}
