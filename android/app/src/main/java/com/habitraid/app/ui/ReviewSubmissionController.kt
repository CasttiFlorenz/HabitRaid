package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Serializable
import java.time.Instant
import java.util.UUID

internal object ReviewNoteRules {
    private val graphemes = Regex("\\X")
    fun length(value: String) = graphemes.findAll(value).count()
    fun valid(value: String) = !value.contains('\u0000') && length(value) <= 200
}

internal data class ReviewImageDraft(val uri: String, val uploaded: UploadedEvidence? = null, val error: String? = null)
internal data class ReviewDraftTicket(val owner: String, val habitId: String, val generation: Int) : Serializable
internal data class ReviewSubmissionState(
    val owner: String? = null, val habitId: String? = null, val habitName: String = "",
    val images: List<ReviewImageDraft> = emptyList(), val note: String = "",
    val squads: List<SquadInfo> = emptyList(), val squadId: String? = null,
    val members: List<SquadMember> = emptyList(), val reviewers: Set<String> = emptySet(),
    val loadingSquads: Boolean = false, val loadingMembers: Boolean = false,
    val working: Boolean = false, val uploadingUri: String? = null,
    val pending: ReviewSubmissionInput? = null, val receipt: ReviewSubmissionReceipt? = null,
    val message: String? = null
) {
    val locked get() = working || pending != null || receipt != null
    val valid get() = habitId != null && images.size in 1..5 && ReviewNoteRules.valid(note) &&
        squadId != null && !loadingSquads && !loadingMembers && reviewers.isNotEmpty() &&
        reviewers.all { id -> members.any { !it.isMe && it.membershipId == id } }
    val canSubmit get() = !working && receipt == null && (pending != null || valid)
}

internal class ReviewSubmissionController(
    private val scope: CoroutineScope,
    private val squads: suspend (Int) -> SquadPage,
    private val members: suspend (String, Int) -> SquadMembersPage,
    private val upload: suspend (String) -> UploadedEvidence,
    private val submit: suspend (String, ReviewSubmissionInput) -> ReviewSubmissionReceipt,
    private val unauthorized: () -> Unit,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    private val mutable = MutableStateFlow(ReviewSubmissionState())
    val state = mutable.asStateFlow()
    private var generation = 0
    private var rosterGeneration = 0
    private var teamsJob: Job? = null
    private var rosterJob: Job? = null
    private var workJob: Job? = null

    fun clear() {
        generation++; rosterGeneration++
        teamsJob?.cancel(); rosterJob?.cancel(); workJob?.cancel()
        mutable.value = ReviewSubmissionState()
    }

    fun open(owner: String, habitId: String, name: String) {
        if (state.value.owner == owner && state.value.habitId == habitId) return
        clear()
        mutable.value = ReviewSubmissionState(owner, habitId, name)
        reloadSquads()
    }

    fun ticket(): ReviewDraftTicket? = state.value.let {
        if (it.owner == null || it.habitId == null || it.locked) null else ReviewDraftTicket(it.owner, it.habitId, generation)
    }

    fun addImages(uris: List<String>, selection: ReviewDraftTicket?) {
        if (selection == null || selection != ticket() || state.value.locked) return
        val current = state.value
        val extra = uris.filter { it.startsWith("content://") && current.images.none { image -> image.uri == it } }.distinct()
        val remaining = 5 - current.images.size
        mutable.value = current.copy(images = current.images + extra.take(remaining).map { ReviewImageDraft(it) },
            message = if (extra.size > remaining) "每次最多 5 张图片，请移除后再补选" else null)
    }

    fun removeImage(uri: String) {
        if (!state.value.locked) mutable.value = state.value.copy(images = state.value.images.filterNot { it.uri == uri }, message = null)
    }

    fun note(value: String) {
        if (state.value.locked) return
        mutable.value = if (ReviewNoteRules.valid(value)) state.value.copy(note = value, message = null)
            else state.value.copy(message = "说明最多 200 字，不能包含无效字符")
    }

    fun reloadSquads() {
        val current = state.value
        if (current.owner == null || current.locked || current.loadingSquads) return
        val epoch = generation
        mutable.value = current.copy(loadingSquads = true, message = null)
        teamsJob = scope.launch {
            try {
                val all = mutableListOf<SquadInfo>(); var page = 1
                do {
                    val response = squads(page++)
                    if (epoch != generation) return@launch
                    require(!response.hasMore || response.items.isNotEmpty())
                    all += response.items
                } while (response.hasMore)
                if (epoch != generation) return@launch
                mutable.value = state.value.copy(squads = all.distinctBy { it.id }, loadingSquads = false)
                if (state.value.squadId !in all.map { it.id }) {
                    rosterGeneration++; rosterJob?.cancel()
                    mutable.value = state.value.copy(squadId = null, members = emptyList(), reviewers = emptySet(), loadingMembers = false)
                }
            } catch (error: Exception) { fail(epoch, error, "小队加载失败，请重试") }
        }
    }

    fun selectSquad(id: String) {
        val current = state.value
        if (current.locked || current.squads.none { it.id == id }) return
        rosterJob?.cancel()
        val epoch = generation; val request = ++rosterGeneration
        mutable.value = current.copy(squadId = id, members = emptyList(), reviewers = emptySet(),
            loadingMembers = true, message = null)
        rosterJob = scope.launch {
            try {
                val all = mutableListOf<SquadMember>(); var page = 1
                do {
                    val response = members(id, page++)
                    if (epoch != generation || request != rosterGeneration) return@launch
                    require(!response.hasMore || response.items.isNotEmpty())
                    all += response.items
                } while (response.hasMore)
                if (epoch != generation || request != rosterGeneration) return@launch
                mutable.value = state.value.copy(members = all.filterNot { it.isMe }.distinctBy { it.membershipId }, loadingMembers = false)
            } catch (error: Exception) {
                if (request == rosterGeneration) fail(epoch, error, "成员加载失败，请重新选择小队重试")
                else if (error is CancellationException) throw error
            }
        }
    }

    fun reviewer(id: String, selected: Boolean) {
        val current = state.value
        if (current.locked || current.members.none { it.membershipId == id && !it.isMe }) return
        mutable.value = current.copy(reviewers = if (selected) current.reviewers + id else current.reviewers - id, message = null)
    }

    fun uploadImages() = work(send = false)
    fun send() = work(send = true)

    private fun work(send: Boolean) {
        val current = state.value
        if (current.owner == null || current.working || current.loadingSquads || current.loadingMembers || current.receipt != null ||
            (send && !current.canSubmit) || (!send && (current.pending != null || current.images.isEmpty()))) return
        val epoch = generation
        mutable.value = current.copy(working = true, message = null)
        workJob = scope.launch {
            try {
                if (state.value.pending == null) {
                    for (image in state.value.images) {
                        val validUntil = image.uploaded?.let { runCatching { Instant.parse(it.expiresAt).toEpochMilli() }.getOrNull() }
                        if (validUntil != null && validUntil > nowMillis()) continue
                        mutable.value = state.value.copy(uploadingUri = image.uri)
                        try {
                            val uploaded = upload(image.uri)
                            if (epoch != generation) return@launch
                            require(uploaded.imageId.isNotBlank() && Instant.parse(uploaded.expiresAt).toEpochMilli() > nowMillis())
                            mutable.value = state.value.copy(images = state.value.images.map {
                                if (it.uri == image.uri) it.copy(uploaded = uploaded, error = null) else it
                            })
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            if (epoch != generation) return@launch
                            if (error is ApiFailure && error.status == 401) throw error
                            val message = imageError(error)
                            mutable.value = state.value.copy(images = state.value.images.map {
                                if (it.uri == image.uri) it.copy(uploaded = null, error = message) else it
                            })
                        }
                    }
                    if (epoch != generation) return@launch
                    mutable.value = state.value.copy(uploadingUri = null)
                    if (state.value.images.any { it.uploaded == null }) {
                        mutable.value = state.value.copy(working = false, message = "部分图片上传失败，输入已保留，可重传或移除")
                        return@launch
                    }
                    if (!send) { mutable.value = state.value.copy(working = false, message = "图片已上传，确认审核人后提交"); return@launch }
                    val draft = state.value
                    mutable.value = draft.copy(pending = ReviewSubmissionInput(UUID.randomUUID(), draft.squadId!!,
                        draft.reviewers.sorted(), draft.images.map { it.uploaded!!.imageId }, draft.note.ifBlank { null }))
                }
                val receipt = submit(state.value.habitId!!, state.value.pending!!)
                if (epoch != generation) return@launch
                require(receipt.id.isNotBlank() && receipt.status in setOf("Pending", "Approved", "Rejected", "Expired", "Invalidated"))
                mutable.value = state.value.copy(working = false, receipt = receipt, pending = null,
                    images = emptyList(), note = "", reviewers = emptySet(), message = null)
                // A submission receipt never credits points or weekly progress on the client.
            } catch (error: Exception) {
                if (error is ApiFailure && error.status in setOf(400, 403, 404, 409, 413, 415, 422) && epoch == generation)
                    mutable.value = state.value.copy(pending = null)
                fail(epoch, error, if (state.value.pending != null) "提交结果未确认，输入已保留，请重试原提交" else "提交失败，输入已保留，请检查小队、审核人和图片后重试")
            }
        }
    }

    fun another() {
        val current = state.value
        if (current.receipt == null || current.owner == null || current.habitId == null) return
        val owner = current.owner; val habit = current.habitId; val name = current.habitName
        clear(); open(owner, habit, name)
    }

    private fun fail(epoch: Int, error: Exception, message: String) {
        if (error is CancellationException) throw error
        if (epoch != generation) return
        if (error is ApiFailure && error.status == 401) { clear(); unauthorized(); return }
        mutable.value = state.value.copy(working = false, uploadingUri = null,
            loadingSquads = false, loadingMembers = false, message = message)
    }

    private fun imageError(error: Exception) = when {
        error is EvidenceImageException -> error.message ?: "图片无法读取，请更换图片"
        error is SecurityException -> "图片读取权限失效，请重新选择"
        error is ApiFailure && error.status == 413 -> "图片超过 5 MiB，请更换图片"
        error is ApiFailure && error.status in setOf(400, 415) -> "图片格式或尺寸不受支持，请更换图片"
        else -> "上传失败，请检查网络后重传"
    }
}
