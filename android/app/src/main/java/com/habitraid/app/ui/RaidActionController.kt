package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RaidActionStage { Idle, Selecting, Waiting, Success, Insufficient, Ended, Unknown, Stale, Failed }
data class RaidActionDraft(val target: BattleTarget, val version: Int, val kind: String, val membershipId: String? = null)
data class RaidActionState(val stage: RaidActionStage = RaidActionStage.Idle, val draft: RaidActionDraft? = null,
    val pending: PendingRaidAction? = null, val receipt: RaidActionReceipt? = null, val message: String? = null,
    val submissionBlocked: Boolean = false)

class RaidActionController(private val scope: CoroutineScope, private val battle: () -> RaidBattleState,
    private val submit: suspend (PendingRaidAction) -> RaidActionReceipt,
    private val refresh: () -> Unit, private val unauthorized: () -> Unit,
    private val store: RaidActionStore = EmptyRaidActionStore) {
    private val mutableState = MutableStateFlow(RaidActionState())
    val state = mutableState.asStateFlow()
    private var account: String? = null
    private var target: BattleTarget? = null
    private var generation = 0
    private var job: Job? = null
    private var storageBlocked = false

    fun attach(owner: String?, next: BattleTarget?) {
        if (owner == account && next?.runId == target?.runId && next?.squadId == target?.squadId) return
        clear(); account = owner; target = next
        if (owner == null || next == null) return
        try {
            val pending = store.read(owner, next.runId)
            if (pending != null) {
                require(pending.runId == next.runId && pending.squadId == next.squadId)
                mutableState.value = RaidActionState(RaidActionStage.Unknown, pending = pending,
                    message = "存在结果待确认的行动，请用原请求查询结果")
            }
        } catch (_: Exception) {
            storageBlocked = true
            mutableState.value = RaidActionState(RaidActionStage.Failed, message = "待确认请求读取失败，不能安全提交新行动", submissionBlocked = true)
        }
    }
    fun clear() { generation++; job?.cancel(); job = null; account = null; target = null; storageBlocked = false; mutableState.value = RaidActionState() }
    fun dismiss() {
        if (storageBlocked || mutableState.value.pending != null || mutableState.value.stage == RaidActionStage.Waiting) return
        mutableState.value = RaidActionState()
    }
    fun select(kind: String, displayedVersion: Int? = null, displayedRunId: String? = null) {
        if (storageBlocked || account == null || target == null || mutableState.value.pending != null ||
            mutableState.value.stage == RaidActionStage.Waiting) return
        val state = battle()
        if ((displayedVersion != null && displayedVersion != state.snapshot?.version) ||
            (displayedRunId != null && displayedRunId != state.snapshot?.runId)) {
            mutableState.value = RaidActionState(RaidActionStage.Stale, message = "页面战况已变化，请刷新后重新选择；尚未扣费")
            return
        }
        val reason = raidActionDisabled(state, kind)
        if (reason != null) { mutableState.value = RaidActionState(RaidActionStage.Failed, message = reason); return }
        val snapshot = state.snapshot ?: return
        mutableState.value = RaidActionState(RaidActionStage.Selecting,
            RaidActionDraft(target!!, snapshot.version, kind))
    }
    fun chooseTarget(id: String) {
        val old = mutableState.value
        val draft = old.draft ?: return
        if (old.stage != RaidActionStage.Selecting || battle().snapshot?.version != draft.version) return
        if (battle().snapshot?.let { raidActionTargets(it, draft.kind).any { m -> m.membershipId == id } } == true)
            mutableState.value = old.copy(draft = draft.copy(membershipId = id))
    }
    // An old target tap must never cast the newly selected skill.
    fun cast(draft: RaidActionDraft, membershipId: String?) {
        val selection = mutableState.value
        if (selection.stage != RaidActionStage.Selecting || selection.draft !== draft) return
        if ((draft.kind == "attack") != (membershipId == null)) return
        if (membershipId != null) chooseTarget(membershipId)
        if (mutableState.value.draft?.membershipId == membershipId) confirm()
    }
    fun confirm() {
        val old = mutableState.value; val draft = old.draft ?: return
        if (old.stage != RaidActionStage.Selecting) return
        val state = battle(); val snapshot = state.snapshot ?: return
        if (state.target?.runId != draft.target.runId || state.target.squadId != draft.target.squadId || snapshot.version != draft.version) {
            mutableState.value = RaidActionState(RaidActionStage.Stale, message = "战况已变化，请重新选择行动和目标；尚未扣费")
            refresh(); return
        }
        raidActionDisabled(state, draft.kind)?.let {
            mutableState.value = RaidActionState(RaidActionStage.Failed, message = it); return
        }
        if (draft.kind != "attack" && raidActionTargets(snapshot, draft.kind).none { it.membershipId == draft.membershipId }) return
        val pending = PendingRaidAction(draft.target.squadId, draft.target.runId,
            RaidActionInput(UUID.randomUUID().toString(), draft.kind, draft.version, draft.membershipId))
        try { store.write(account!!, pending) } catch (_: Exception) {
            mutableState.value = RaidActionState(RaidActionStage.Failed, message = "请求保存失败，未提交行动，请重试")
            return
        }
        send(pending)
    }
    fun retry() {
        if (mutableState.value.stage == RaidActionStage.Waiting) return
        mutableState.value.pending?.let { send(it) }
    }
    private fun send(pending: PendingRaidAction) {
        val owner = account ?: return
        if (target?.runId != pending.runId) return
        val epoch = generation
        mutableState.value = RaidActionState(RaidActionStage.Waiting, pending = pending, message = "正在确认服务端结果，请勿重复提交")
        job = scope.launch {
            try {
                val receipt = withTimeout(15_000) { submit(pending) }
                if (epoch != generation) return@launch
                require(receipt.runId == pending.runId && receipt.requestId == pending.input.requestId &&
                    receipt.kind == pending.input.kind && receipt.targetMembershipId == pending.input.targetMembershipId &&
                    receipt.version > pending.input.expectedVersion && receipt.balance >= 0 && receipt.charged >= 0)
                val cleared = runCatching { store.clear(owner, pending.runId) }.isSuccess
                val effect = when (receipt.kind) { "attack" -> "造成 ${receipt.damage} 点伤害"
                    "defense" -> "增加 ${receipt.shield ?: 0} 点护盾"
                    "rescue" -> "救援成功，队友恢复 ${receipt.healed ?: 0} 点生命，可继续行动"
                    else -> "恢复 ${receipt.healed ?: 0} 点生命" }
                mutableState.value = RaidActionState(RaidActionStage.Success, receipt = receipt,
                    pending = pending.takeUnless { cleared }, message = "$effect，消耗 ${receipt.charged} 行动点。" +
                        if (cleared) "" else "请求清理未完成，请再次查询原请求")
                runCatching { refresh() }
            } catch (error: Exception) {
                if (error is CancellationException && error !is TimeoutCancellationException) throw error
                if (epoch != generation) return@launch
                if (error is ApiFailure && error.status == 401) { unauthorized(); return@launch }
                if (error is ApiFailure && error.status in 400..499 && error.status !in setOf(408, 429)) {
                    if (error.errorCode == "raid_request_conflict") {
                        mutableState.value = RaidActionState(RaidActionStage.Unknown, pending = pending,
                            message = "原请求参数冲突，结果仍待核实；请保留请求并联系维护人员")
                        return@launch
                    }
                    val cleared = runCatching { store.clear(owner, pending.runId) }.isSuccess
                    val stage = when (error.errorCode) {
                        "insufficient_action_points" -> RaidActionStage.Insufficient
                        "raid_ended" -> RaidActionStage.Ended
                        "raid_version_stale", "raid_target_full", "raid_target_down", "raid_target_invalid", "raid_target_alive", "raid_rescue_exhausted" -> RaidActionStage.Stale
                        else -> RaidActionStage.Failed
                    }
                    val message = when (stage) {
                        RaidActionStage.Insufficient -> "行动点不足，本次未扣费，打卡后可重选"
                        RaidActionStage.Ended -> "本场已结束，本次未扣费"
                        RaidActionStage.Stale -> if(error.errorCode=="raid_rescue_exhausted") "该队友救援次数已耗尽，本次未扣费；请刷新战况" else "战况或目标已变化，本次未扣费；请重新选择"
                        else -> "行动未被接受，请刷新后重选"
                    }
                    mutableState.value = RaidActionState(stage, pending = pending.takeUnless { cleared }, message = message)
                    runCatching { refresh() }
                } else mutableState.value = RaidActionState(RaidActionStage.Unknown, pending = pending,
                    message = "结果未知，不能判断是否扣费；请查询原请求，禁止另发新行动")
            }
        }
    }
}
