package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ProfileInventorySnapshot(val profile: ProfileShowcase, val items: List<OwnedProfileItem>)
data class ProfileInventoryState(val snapshot: ProfileInventorySnapshot?=null, val loading: Boolean=false,
    val message: String?=null, val changingFrame: Boolean=false)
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
    fun equip(frameId: String?, write: suspend (String?) -> Unit) {
        val current = mutableState.value
        val inventory = current.snapshot ?: return
        if (current.loading || inventory.profile.email != owner) return
        val frames = inventory.items.filter { it.category == "avatarFrame" }
        if (frameId == null && frames.none { it.equipped }) return
        if (frameId != null && frames.none { it.id == frameId && !it.equipped }) return
        request { write(frameId) }
    }

    fun refresh() {
        if (!mutableState.value.changingFrame) request(null)
    }

    private fun request(change: (suspend () -> Unit)?) {
        val account=owner ?: return
        // A newer refresh cancels older reads, including a read begun before settlement.
        val epoch=++generation;job?.cancel()
        mutableState.value=mutableState.value.copy(loading=true, message=null, changingFrame=change != null)
        job=scope.launch {
            var changed = false
            try {
                if (change != null) {
                    withTimeout(20_000) { change() }
                    if (epoch != generation) return@launch
                    changed = true
                }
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
                    val message = when {
                        changed -> "头像框已更新，请刷新资料"
                        change != null && e is ApiFailure && e.status == 403 -> "未拥有此头像框"
                        change != null -> "头像框未同步，请刷新后重试"
                        previous.snapshot == null -> "资料与物品加载失败，报告仍可查看"
                        else -> "刷新失败，显示上次结果。报告仍可查看"
                    }
                    mutableState.value = previous.copy(loading = false, changingFrame = false, message = message)
                }
            }
        }
    }
}
