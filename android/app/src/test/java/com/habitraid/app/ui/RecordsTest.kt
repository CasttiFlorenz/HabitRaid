package com.habitraid.app.ui

import com.habitraid.app.data.*
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RecordsTest {
    @Test fun historyRangeIncludesBothEndpointsAndAllowsOpenBounds() {
        assertTrue(inHistoryRange("2026-12-21", "2026-12-21", null))
        assertTrue(inHistoryRange("2026-12-27", null, "2026-12-27"))
        assertTrue(inHistoryRange("2026-12-27", "2026-12-27", "2026-12-27"))
        assertFalse(inHistoryRange("2026-12-28", "2026-12-21", "2026-12-27"))
        assertFalse(inHistoryRange("2026-12-20", "2026-12-21", null))
    }

    @Test fun teammateEvidenceExpiresAtMondayWhileOwnEvidenceRemains() {
        val json = """[{"id":"approval","habitName":"散步","status":"Approved","method":"Review",
            "actualValue":0,"targetValue":0,"pointsAwarded":0,"date":"2026-12-21",
            "submittedAtUtc":"2026-12-21T09:00:00Z","approvedAt":"2026-12-21T10:00:00Z",
            "submitterName":"小林","note":"公园","imageIds":["photo"],"reviewedByMe":true}]"""
        val row = parseCheckInHistory(json).items.single() as AccountRecord.CheckIn
        val monday = java.time.LocalDate.parse("2026-12-21")
        val current = row.visibleForWeek(monday)
        assertEquals("小林", current.submitterName)
        assertEquals("公园", current.note)
        assertEquals(listOf("photo"), current.imageIds)
        val expired = row.visibleForWeek(monday.plusWeeks(1))
        assertEquals("图文审核", expired.habitName)
        assertNull(expired.submitterName)
        assertNull(expired.note)
        assertTrue(expired.imageIds.isEmpty())
        assertEquals(row.approvedAt, expired.submittedAtUtc)
        val own = row.copy(reviewedByMe = false, submitterName = null)
        assertEquals(own, own.visibleForWeek(monday.plusWeeks(1)))
    }

    @Test fun mergedHistoryRetainsOwnEvidenceButHidesAnonymousReviewEvidence() {
        val own = """{"id":"mine","habitId":"h","habitName":"晚间散步","status":"Approved",
            "method":"Review","actualValue":0,"targetValue":0,"pointsAwarded":1,
            "date":"2026-12-21","submittedAtUtc":"2026-12-21T09:00:00Z","note":"散步",
            "imageIds":["i"],"reviewedByMe":false}"""
        val vote = own.replace("mine","vote").replace("false","true")
        val rows = parseCheckInHistory("[$own,$vote]").items.filterIsInstance<AccountRecord.CheckIn>()
        assertEquals("散步",rows.first().note)
        assertEquals(listOf("i"),rows.first().imageIds)
        assertEquals("review",rows.first().record.plan?.method)
        assertTrue(rows.last().reviewedByMe)
        assertNull(rows.last().note)
        assertTrue(rows.last().imageIds.isEmpty())
    }
    private val check = AccountRecord.CheckIn("晚间散步", CheckInRecord("c", "habit", "Valid", 1, 3, 8))
    private val action = AccountRecord.Raid("a", "r", "队名", "2026-12-19T00:00:00Z", 2,
        RaidEvent.Action("attack", 1, 4))
    private val settlement = action.copy(id = "r", contribution = 9, event = RaidEvent.Settlement("Victory", "Completed"))
    private suspend fun await(condition: () -> Boolean) = withTimeout(3000) { while (!condition()) yield() }

    @Test fun retainsSubmittedNameHistoricalPlanAndActualIncome() {
        val page = parseRecords("""{"items":[{"habitName":"晚间散步",
            "checkIn":{"id":"c","habitId":"habit","status":"Valid","checkInDate":"2026-12-19","actualValue":1,"pointsAwarded":3},
            "plan":{"version":4,"method":"count","weeklyTargetDays":4,"targetCount":1,"unit":"次"}}],
            "page":1,"hasMore":false}""", RecordCategory.CheckIns)
        val row = page.items.single() as AccountRecord.CheckIn
        assertEquals(check.habitName, row.habitName)
        assertEquals(4, row.record.plan?.version)
        assertEquals(3, row.record.pointsAwarded)
        assertEquals("2026-12-19", row.record.checkInDate)
    }

    @Test fun activityTimeCrossesTheDayBoundaryButBusinessDatesDoNotMove() {
        assertEquals("2026-12-20", recordDay(action.copy(occurredAtUtc = "2026-12-19T16:00:00Z")))
        assertEquals("2026-12-19", recordDay(check.copy(record = check.record.copy(checkInDate = "2026-12-19"))))
        val plan = CheckInPlanSnapshot(42, "count", 5, 2, null, "次")
        assertEquals("实际完成 2 次", actualCompletion(check.record.copy(actualValue = 2, plan = plan)))
        assertEquals("实际完成 1 分 20 秒",
            actualCompletion(check.record.copy(actualValue = 80, plan = plan.copy(method = "timed"))))
        assertEquals("伤害 4", actionEffect(RaidEvent.Action("attack", 1, 4)))
        assertEquals("护盾 +3", actionEffect(RaidEvent.Action("defense", 1, 3)))
        assertEquals("生命 +2", actionEffect(RaidEvent.Action("support", 1, 2)))
    }

    @Test fun actionsAndSettlementsKeepDistinctRowsForTheSameRun() {
        val page = parseRecords("""{"items":[
            {"id":"r","raidRunId":"r","squadName":"队名","occurredAtUtc":"2026-12-19T00:00:00Z",
             "kind":"settlement","contribution":9,"outcome":"Victory","phase":"Completed"},
            {"id":"a","raidRunId":"r","squadName":"队名","occurredAtUtc":"2026-12-19T00:00:00Z",
             "kind":"action","contribution":2,"actionKind":"attack","pointCost":1,"effectAmount":4}],
            "page":1,"hasMore":true}""", RecordCategory.Raids)
        assertEquals(listOf(settlement, action), page.items)
        assertEquals(listOf("攻击", "防御", "支援", "救援"),
            listOf("attack", "defense", "support", "rescue").map(::actionLabel))
    }

    @Test fun failedPageRetriesWithoutLosingLoadedRowsOrDuplicatingActions() = runBlocking {
        val pages = mutableListOf<Int>()
        val c = RecordsController(this, { _, page ->
            pages += page
            when (pages.size) {
                1 -> RecordsPage(listOf(settlement), 1, true)
                2 -> throw IOException()
                else -> RecordsPage(listOf(settlement, action), 2, false)
            }
        }, {})
        c.attach("leader")
        c.select(RecordCategory.Raids)
        await { !c.state.value.loading }
        c.more()
        await { !c.state.value.loading }
        assertEquals(2, c.state.value.failedPage)
        assertEquals(listOf(settlement), c.state.value.items)
        c.retry()
        await { !c.state.value.loading }
        c.more()
        assertEquals(listOf(1, 2, 2), pages)
        assertEquals(listOf(settlement, action), c.state.value.items)
    }

    @Test fun lateResponseCannotReplaceAnotherTabOrAccount() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val c = RecordsController(this, { category, _ ->
            if (category == RecordCategory.CheckIns) {
                withContext(NonCancellable) { gate.await() }
                RecordsPage(listOf(check), 1, false)
            } else RecordsPage(listOf(action), 1, false)
        }, {})
        c.attach("leader")
        c.select(RecordCategory.CheckIns)
        yield()
        c.select(RecordCategory.Raids)
        await { !c.state.value.loading }
        assertEquals(listOf(action), c.state.value.items)
        c.attach("member")
        gate.complete(Unit)
        yield()
        assertEquals(RecordsState("member"), c.state.value)
    }

    @Test fun revisitingCheckInsKeepsServerHistoryReadOnly() = runBlocking {
        val historical = check.copy(record = check.record.copy(id = "old", status = "Withdrawn"))
        val rows = listOf(check, historical)
        val controller = RecordsController(this, { category, _ ->
            RecordsPage(if (category == RecordCategory.CheckIns) rows else emptyList(), 1, false)
        }, {})
        controller.attach("leader")
        for (category in listOf(RecordCategory.CheckIns, RecordCategory.Raids, RecordCategory.CheckIns)) {
            controller.select(category)
            await { !controller.state.value.busy }
        }
        assertEquals(rows, controller.state.value.items)
    }
}
