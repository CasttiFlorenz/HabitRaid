package com.habitraid.app.ui
import com.habitraid.app.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
class ReadingIssuesTest {
 private fun row(id: String = "r", status: String = "Pending") = ReviewReading(id,"习惯","队友",status,"说明",listOf("i"),true,monday().toString(),"2026-12-20T00:00:00Z")
 private val ready = WeeklyReading("Completed",false,listOf(WeeklyMetric("h","阅读",10,2,"次")),mapOf("h" to "保持节奏"))
 private fun controller(scope: CoroutineScope, report: suspend (String)->WeeklyReading = {ready},
  list: suspend (String?)->List<ReviewReading> = {listOf(row())}, detail: suspend (String)->ReviewReading = {row(it)},
  image: suspend (String)->ByteArray = {byteArrayOf(1)}, decide: suspend (String,Boolean)->Unit = {_,_->}) =
  ReadingController(scope,report,list,detail,image,decide,{}).also { it.attach("a") }
 @Test fun reportDefaultsToCurrentWeekOnEveryEntry() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined); val c=controller(scope)
  c.open(ReadingPage.Report);assertEquals(monday(),c.state.value.reportWeek)
  c.week(-1);assertEquals(monday().minusWeeks(1),c.state.value.reportWeek);c.close();c.open(ReadingPage.Report)
  assertEquals(monday(),c.state.value.reportWeek);c.week(20);assertEquals(monday(),c.state.value.reportWeek);scope.cancel()
 }
 @Test fun currentProgressAndLastCompletedWeekAdviceAreSeparateReads() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  val calls=mutableListOf<String>()
  val now=monday()
  val live=ready.copy(status="Live",metrics=listOf(WeeklyMetric("h","阅读",7,1,"天")),advice=emptyMap())
  val c=controller(scope,report={week->calls+=week;if(week==now.toString())live else ready})
  c.open(ReadingPage.Report)
  c.selectWeek(now.plusWeeks(1));c.selectWeek(now.minusDays(1))
  assertEquals(listOf(now.toString(),now.minusWeeks(1).toString()),calls)
  assertEquals(live,c.state.value.report);assertEquals(ready,c.state.value.previousReport)
  c.week(-2)
  assertEquals(ready,c.state.value.report);assertNull(c.state.value.previousReport)
  assertEquals(now.minusWeeks(2).toString(),calls.last())
  c.attach("other");assertNull(c.state.value.report);assertNull(c.state.value.previousReport)
  scope.cancel()
 }
 @Test fun noPreviousReportDoesNotHideLiveProgressOrTriggerMoreRequests() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  var count=0
  val live=ready.copy(status="Live",advice=emptyMap())
  val c=controller(scope,report={week->count++;if(week==monday().toString())live else throw ApiFailure(404)})
  c.open(ReadingPage.Report)
  assertEquals(2,count)
  assertEquals(live,c.state.value.report)
  assertEquals("Unavailable",c.state.value.previousReport!!.status)
  assertNull(c.state.value.message)
  c.week(-1);assertEquals(3,count);assertEquals("Unavailable",c.state.value.report!!.status)
  scope.cancel()
 }
 @Test fun frequencyUsesOriginalTargetIfMetAndBoundsLegacyValues() {
  val photo=WeeklyMetric("photo","随拍",3,1,"次")
  assertEquals("建议保持：每周 3 次",photo.frequencyLabel(3))
  assertEquals("建议保持：每周 3 次",photo.frequencyLabel(null,"下周保持当前目标"))
  assertEquals("建议调整为：每周 2 次",photo.frequencyLabel(2,"保持当前目标"))
  assertEquals("建议调整为：每周 2 次",photo.frequencyLabel(2))
  assertEquals("建议调整为：每周 1 次",photo.copy(completed=0).frequencyLabel())
  val read=WeeklyMetric("read","阅读",3,4,"天")
  assertEquals("建议保持：每周 3 天",read.frequencyLabel())
  assertEquals("建议保持：每周 3 天",read.frequencyLabel(5))
  assertEquals("建议调整为：每周 2 天",read.copy(completed=2).frequencyLabel(8))
 }
 @Test fun latePreviousReportCannotOverrideASelectedHistoricalWeek() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  val gate=CompletableDeferred<Unit>()
  val c=controller(scope,report={week->
   if(week==monday().minusWeeks(1).toString())withContext(NonCancellable){gate.await()}
   ready
  })
  c.open(ReadingPage.Report);c.week(-2);gate.complete(Unit)
  assertEquals(monday().minusWeeks(2),c.state.value.reportWeek)
  assertNull(c.state.value.previousReport);assertEquals(ready,c.state.value.report)
  scope.cancel()
 }
 @Test fun expiryIsSeparateFromBothFinalVotes() {
  assertEquals("已过期", reviewStatus("Expired"))
  assertEquals("已通过", reviewStatus("Approved"))
  assertEquals("已拒绝", reviewStatus("Rejected"))
 }
 @Test fun slowOldWeekCannotOverwriteNewWeek() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val gate=CompletableDeferred<Unit>();var calls=0
  val c=controller(scope, report={if(calls++==0){withContext(NonCancellable){gate.await()};ready.copy(status="Failed")}else ready})
  c.open(ReadingPage.Report);c.week(-1);gate.complete(Unit)
  assertEquals("Completed",c.state.value.report!!.status);scope.cancel()
 }
 @Test fun failedRefreshKeepsStatisticsAndCanReadAgain() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var fail=false
  val c=controller(scope,report={if(fail)throw IOException();ready})
  c.open(ReadingPage.Report);c.week(-1);fail=true;c.refresh()
  assertEquals(2,c.state.value.report!!.metrics.single().completed)
  fail=false;c.refresh();assertNull(c.state.value.message);assertEquals(ready,c.state.value.report)
  scope.cancel()
 }
 @Test fun hidingCancelsPollAndAccountChangeClearsContent() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var calls=0
  val c=controller(scope,report={calls++;ready.copy(status="Generating")})
  c.open(ReadingPage.Report);c.visible(false);val before=calls;c.refresh();assertEquals(before,calls)
  c.attach("b");assertNull(c.state.value.report);assertNull(c.state.value.page);scope.cancel()
 }
 @Test fun archivePreservesTwoSameDaySubmissionsAndNeverDecides() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var votes=0
  val c=controller(scope,list={listOf(row("one"),row("two"))},decide={_,_->votes++})
  c.open(ReadingPage.Archive);assertEquals(2,c.state.value.rows.size);c.week(-1);c.select("one");c.refresh(vote=true)
  assertEquals(0,votes);assertNotNull(c.state.value.detail);scope.cancel()
 }
 @Test fun anotherReviewerFinishingClosesDetailWithoutVote() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var finished=false;var votes=0
  val c=controller(scope,detail={row(it,if(finished)"Approved" else "Pending")},decide={_,_->votes++})
  c.open(ReadingPage.Inbox);c.select("r");assertTrue(c.state.value.images.isNotEmpty())
  finished=true;c.refresh(vote=true);assertEquals(0,votes);assertNull(c.state.value.detail);assertTrue(c.state.value.images.isEmpty());scope.cancel()
 }
 @Test fun hiddenInboxKeepsNoPrivateContentUntilFreshAuthorization() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  var gate: CompletableDeferred<Unit>?=null
  val c=controller(scope, list={gate?.await();listOf(row())})
  c.open(ReadingPage.Inbox);c.select("r")
  assertEquals("说明",c.state.value.detail?.note)
  c.visible(false)
  assertTrue(c.state.value.rows.isEmpty());assertNull(c.state.value.detail)
  assertTrue(c.state.value.images.isEmpty())
  gate=CompletableDeferred();c.visible(true)
  assertTrue(c.state.value.rows.isEmpty());assertNull(c.state.value.detail)
  gate.complete(Unit)
  assertEquals("说明",c.state.value.detail?.note)
  assertTrue(c.state.value.images.isNotEmpty())
  scope.cancel()
 }
 @Test fun removedSubmissionIsNotReopenedAfterResume() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  var rows=listOf(row());var detailCalls=0
  val c=controller(scope,list={rows},detail={detailCalls++;row(it)})
  c.open(ReadingPage.Inbox);c.select("r");c.visible(false)
  rows=emptyList();c.visible(true)
  assertEquals(1,detailCalls);assertNull(c.state.value.detail)
  assertTrue(c.state.value.images.isEmpty())
  scope.cancel()
 }
 @Test fun expiredOrLostAccessOnResumeClearsImagesAndDetail() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var lost=false
  val c=controller(scope,detail={if(lost)throw ApiFailure(404) else row(it)})
  c.open(ReadingPage.Inbox);c.select("r");c.visible(false);assertTrue(c.state.value.images.isEmpty())
  lost=true;c.visible(true);assertNull(c.state.value.detail);scope.cancel()
 }
 @Test fun backFromReviewClearsImagesAndReturnsToInboxBeforeLeaving() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  val c=controller(scope, list={listOf(row("one"),row("two"))})
  c.open(ReadingPage.Inbox);c.select("two")
  assertEquals("two",c.state.value.detail?.id)
  assertTrue(c.state.value.images.isNotEmpty())
  assertFalse(c.close())
  assertEquals(ReadingPage.Inbox,c.state.value.page)
  assertNull(c.state.value.detail)
  assertTrue(c.state.value.images.isEmpty())
  assertEquals(listOf("one","two"),c.state.value.rows.map{it.id})
  assertTrue(c.close());assertNull(c.state.value.page)
  scope.cancel()
 }
 @Test fun offlineInboxRefreshClearsPrivateContentAndPreventsVote() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var offline=false;var votes=0
  val c=controller(scope,list={if(offline)throw IOException() else listOf(row())},decide={_,_->votes++})
  c.open(ReadingPage.Inbox);c.select("r");assertEquals("说明",c.state.value.detail?.note)
  c.visible(false);offline=true;c.visible(true)
  assertTrue(c.state.value.rows.isEmpty());assertNull(c.state.value.detail);assertTrue(c.state.value.images.isEmpty())
  offline=false;c.refresh(vote=true);assertEquals(0,votes);assertEquals(1,c.state.value.rows.size);scope.cancel()
 }
 @Test fun inboxRefreshReauthorizesBeforeReusingOnlyUnchangedImages() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  val downloads=mutableListOf<String>();var checks=0;var ids=listOf("a","b");var offline=false
  val c=controller(scope,detail={
   checks++;if(offline)throw IOException()
   row(it).copy(images=ids)
  },image={downloads.add(it);byteArrayOf(1)})
  c.open(ReadingPage.Inbox);c.select("r");c.refresh()
  assertEquals(2,checks);assertEquals(listOf("a","b"),downloads)
  ids=listOf("b","c");c.refresh()
  assertEquals(listOf("a","b","c"),downloads);assertEquals(setOf("b","c"),c.state.value.images.keys)
  offline=true;c.refresh()
  assertNull(c.state.value.detail);assertTrue(c.state.value.rows.isEmpty());assertTrue(c.state.value.images.isEmpty())
  scope.cancel()
 }
 @Test fun lateImageCannotLeakAcrossAccounts() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val gate=CompletableDeferred<Unit>()
  val c=controller(scope,image={withContext(NonCancellable){gate.await()};byteArrayOf(1)})
  c.open(ReadingPage.Inbox);c.select("r");c.attach("b");gate.complete(Unit)
  assertTrue(c.state.value.images.isEmpty());assertNull(c.state.value.detail);scope.cancel()
 }
}
