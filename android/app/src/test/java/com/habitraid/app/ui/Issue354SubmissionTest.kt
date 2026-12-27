package com.habitraid.app.ui

import com.habitraid.app.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class Issue354SubmissionTest {
    private class Fixture {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val uploads = mutableListOf<String>()
        val requests = mutableListOf<ReviewSubmissionInput>()
        val committed = mutableMapOf<java.util.UUID, ReviewSubmissionReceipt>()
        val failedImages = mutableSetOf<String>()
        var loseReceipt = false
        var rejected = false
        var now = 1_000L
        var uploadWait: CompletableDeferred<Unit>? = null
        var submitWait: CompletableDeferred<Unit>? = null
        var sharedReviewer = false
        var hasSquads = true
        var staleRoster: CompletableDeferred<Unit>? = null
        var expired = 0
        var unauthorized = 0
        val submitted = mutableListOf<Pair<String, String>>()
        val controller = ReviewSubmissionController(scope,
            squads = { page -> if (!hasSquads) SquadPage() else if (page == 1) SquadPage(listOf(team("a")), 1, true) else SquadPage(listOf(team("b")), 2) },
            members = { squad, page ->
                if (squad == "a") staleRoster?.let { withContext(NonCancellable) { it.await() } }
                if (page == 1) SquadMembersPage(listOf(SquadMember("self", "Leader", "本人", null, true)), 1, true)
                else SquadMembersPage(listOf(SquadMember("$squad-mate", "Member", "队友", null, false, reviewerRef = if (sharedReviewer) "same" else "$squad-person")), 2)
            },
            upload = { uri ->
                uploads += uri
                uploadWait?.let { withContext(NonCancellable) { it.await() } }
                if (uri in failedImages) throw IOException("offline")
                if (uri == "content://401") throw ApiFailure(401)
                if (expired-- > 0) UploadedEvidence("expired", "1970-01-01T00:00:00Z")
                else UploadedEvidence("id-$uri-${uploads.size}", "2099-01-01T00:00:00Z")
            },
            submit = { _, input ->
                requests += input
                submitWait?.await()
                if (rejected) throw ApiFailure(403, "invalid_review_roster")
                val receipt = committed.getOrPut(input.requestId) { ReviewSubmissionReceipt("submission-${committed.size}", "Pending", 0) }
                if (loseReceipt) { loseReceipt = false; throw IOException("receipt lost") }
                receipt
            }, onSubmitted = { owner, id -> submitted += owner to id }, unauthorized = { unauthorized++ }, nowMillis = { now })
        fun team(id: String) = SquadInfo(id, "小队$id", "", 5, 2, 1, false, false, "Member")
        fun open() { controller.open("one@example.test", "habit", "练习") }
        fun add(vararg names: String) = controller.addImages(names.map { "content://$it" }, controller.ticket())
        fun ready(vararg images: String = arrayOf("one")) {
            open(); add(*images); controller.reviewer("a-mate", true); controller.note("今天的练习")
        }
    }

    @Test fun fifthImageLimitRemovalReplacementAndDuplicateSelection() {
        val f = Fixture(); f.open(); f.add("1", "2", "3", "4", "5", "6", "1")
        assertEquals(5, f.controller.state.value.images.size)
        assertTrue(f.controller.state.value.message!!.contains("最多 5"))
        f.controller.removeImage("content://3"); f.add("6")
        assertEquals(listOf("1", "2", "4", "5", "6"), f.controller.state.value.images.map { it.uri.substringAfterLast('/') })
        f.add("6"); assertEquals(5, f.controller.state.value.images.size)
    }

    @Test fun noteBoundsCountExtendedCharactersAndPreservePreviousInput() {
        val f = Fixture(); f.open()
        for (unit in listOf("字", "e\u0301", "👨‍👩‍👧‍👦", "🇨🇳")) {
            val text = unit.repeat(200)
            f.controller.note(text); assertEquals(200, ReviewNoteRules.length(f.controller.state.value.note))
            f.controller.note(text + unit); assertEquals(text, f.controller.state.value.note)
        }
        val previous = f.controller.state.value.note
        f.controller.note("bad\u0000"); assertEquals(previous, f.controller.state.value.note)
    }

    @Test fun allPagesAreLoadedAndSelfCannotBeSelected() {
        val f = Fixture(); f.ready()
        assertEquals(listOf("a", "b"), f.controller.state.value.squads.map { it.id })
        assertEquals(listOf("a-mate","b-mate"), f.controller.state.value.rosters.values.flatten().map { it.membershipId })
        f.controller.reviewer("self", true)
        assertEquals(setOf("a-mate"), f.controller.state.value.reviewers)
    }

    @Test fun reopeningAfterJoiningATeamRefreshesReviewersWithoutDiscardingEvidence() {
        val f = Fixture()
        f.hasSquads = false
        f.open()
        f.add("one")
        f.controller.note("练习记录")
        assertTrue(f.controller.state.value.rosters.isEmpty())
        f.hasSquads = true
        f.open()
        f.controller.reviewer("a-mate", true)
        val draft = f.controller.state.value
        assertTrue(draft.canSubmit)
        assertEquals("练习记录", draft.note)
        assertEquals("content://one", draft.images.single().uri)
        f.hasSquads = false
        f.open()
        assertTrue(f.controller.state.value.reviewers.isEmpty())
        assertFalse(f.controller.state.value.canSubmit)
    }

    @Test fun selectionsAcrossSquadsSurviveReloadAndSubmitOnce() {
        val f = Fixture(); f.ready()
        f.controller.reviewer("b-mate", true)
        f.controller.reloadSquads()
        assertEquals(setOf("a-mate", "b-mate"), f.controller.state.value.reviewers)
        f.controller.send()
        assertEquals(listOf("a-mate", "b-mate"), f.requests.single().reviewerMembershipIds)
    }

    @Test fun sameReviewerInTwoTeamsIsSelectedAndRemovedAsOnePerson() {
        val f = Fixture(); f.sharedReviewer = true; f.ready()
        val other = f.controller.state.value.rosters.getValue("b").single()
        assertTrue(f.controller.state.value.selected(other))
        f.controller.reviewer("b-mate", true)
        assertEquals(setOf("a-mate"), f.controller.state.value.reviewers)
        f.controller.reviewer("b-mate", false)
        assertTrue(f.controller.state.value.reviewers.isEmpty())
        assertFalse(f.controller.state.value.canSubmit)
    }

    @Test fun staleRosterDoesNotRestoreSelectionsAfterSignOut() {
        val f = Fixture(); f.ready()
        f.staleRoster = CompletableDeferred()
        f.controller.reloadSquads()
        f.controller.clear()
        f.staleRoster!!.complete(Unit)
        assertTrue(f.controller.state.value.rosters.isEmpty())
        assertTrue(f.controller.state.value.reviewers.isEmpty())
    }

    @Test fun uploadFailurePreservesDraftAndRetriesOnlyFailedImage() {
        val f = Fixture(); f.ready("one", "two"); f.failedImages += "content://two"
        f.controller.send()
        assertTrue(f.requests.isEmpty()); assertEquals(2, f.controller.state.value.images.size)
        assertNotNull(f.controller.state.value.images[0].uploaded)
        assertNotNull(f.controller.state.value.images[1].error)
        assertEquals("今天的练习", f.controller.state.value.note)
        f.failedImages.clear(); f.controller.send()
        assertEquals(listOf("content://one", "content://two", "content://two"), f.uploads)
        assertEquals(1, f.committed.size); assertEquals("Pending", f.controller.state.value.receipt!!.status)
        assertTrue(f.controller.state.value.images.isEmpty()); assertEquals("", f.controller.state.value.note)
    }

    @Test fun receiptLossLocksPayloadAndRetriesWithSameRequestAndImageIds() {
        val f = Fixture(); f.ready(); f.loseReceipt = true
        f.controller.send()
        val before = f.controller.state.value
        assertTrue(f.submitted.isEmpty())
        assertNotNull(before.pending); assertNull(before.receipt)
        f.controller.note("changed"); f.controller.removeImage("content://one"); f.controller.reviewer("b-mate", true); f.add("two")
        assertEquals(before, f.controller.state.value)
        f.now = Long.MAX_VALUE // Never reupload bound/uncertain images while replaying the original POST.
        f.controller.send()
        assertEquals(1, f.uploads.size); assertEquals(2, f.requests.size)
        assertEquals(f.requests[0], f.requests[1]); assertEquals(1, f.committed.size)
        assertNotNull(f.controller.state.value.receipt)
        f.controller.send(); assertEquals(2, f.requests.size)
        assertEquals(listOf("one@example.test" to "habit"), f.submitted)
    }

    @Test fun rapidSubmitDoesNotLaunchDuplicateRequest() {
        val f = Fixture(); f.ready(); f.submitWait = CompletableDeferred()
        f.controller.send(); f.controller.send(); f.controller.uploadImages()
        assertEquals(1, f.requests.size); assertTrue(f.controller.state.value.working)
        f.submitWait!!.complete(Unit); assertEquals(1, f.committed.size)
    }

    @Test fun explicitServerRejectionAllowsCorrectionAndNewRequest() {
        val f = Fixture(); f.ready(); f.rejected = true; f.controller.send()
        assertTrue(f.submitted.isEmpty())
        assertEquals(setOf("a-mate"), f.controller.state.value.reviewers)
        assertEquals("content://one", f.controller.state.value.images.single().uri)
        assertNull(f.controller.state.value.pending); assertEquals("今天的练习", f.controller.state.value.note)
        f.controller.note("corrected"); f.rejected = false; f.controller.send()
        assertNotEquals(f.requests[0].requestId, f.requests[1].requestId)
        assertEquals("corrected", f.requests[1].note)
    }

    @Test fun lateUploadAndPickerResultCannotLeakIntoAnotherAccount() {
        val f = Fixture(); f.ready(); val ticket = f.controller.ticket()
        f.uploadWait = CompletableDeferred(); f.controller.send()
        f.controller.clear(); f.controller.open("two@example.test", "other", "另一个习惯")
        f.controller.addImages(listOf("content://old"), ticket)
        f.uploadWait!!.complete(Unit)
        assertEquals("two@example.test", f.controller.state.value.owner)
        assertTrue(f.controller.state.value.images.isEmpty()); assertTrue(f.requests.isEmpty())
    }

    @Test fun expiredUploadIsNotSubmittedAndCanBeRetried() {
        val f = Fixture(); f.ready(); f.expired = 1
        f.controller.send(); assertTrue(f.requests.isEmpty()); assertNotNull(f.controller.state.value.images.single().error)
        f.controller.send(); assertNotNull(f.controller.state.value.receipt)
        assertEquals(2, f.uploads.size)
    }

    @Test fun unauthorizedClearsEveryTemporaryField() {
        val f = Fixture(); f.ready("401"); f.controller.send()
        assertEquals(1, f.unauthorized); assertNull(f.controller.state.value.owner)
        assertTrue(f.controller.state.value.images.isEmpty()); assertEquals("", f.controller.state.value.note)
        assertTrue(f.controller.state.value.reviewers.isEmpty())
    }

    @Test fun uploadAloneDoesNotSubmitAndNewSubmissionRequiresExplicitAction() {
        val f = Fixture(); f.ready(); f.controller.uploadImages()
        assertTrue(f.requests.isEmpty()); assertNull(f.controller.state.value.receipt)
        f.controller.send(); assertEquals(1, f.requests.size)
        assertEquals(listOf("one@example.test" to "habit"), f.submitted)
        f.open(); assertNull(f.controller.state.value.receipt)
        assertTrue(f.controller.state.value.images.isEmpty()); assertTrue(f.controller.state.value.reviewers.isEmpty())
        assertFalse(f.controller.state.value.canSubmit)
    }
}
