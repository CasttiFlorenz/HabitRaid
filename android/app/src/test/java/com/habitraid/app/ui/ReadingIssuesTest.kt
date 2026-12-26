package com.habitraid.app.ui
import com.habitraid.app.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
class ReadingIssuesTest {
 private fun row(id: String = "r", status: String = "Pending") = ReviewReading(id,"习惯","队友",status,"说明",listOf("i"),true,monday().toString(),"2026-12-20T00:00:00Z")
 private val ready = WeeklyReading("Completed",false,listOf(WeeklyMetric("h","阅读",10,2,"次")),mapOf("h" to "保持节奏"))
 private fun controller(scope: CoroutineScope, report: suspend (String,Boolean)->WeeklyReading = {_,_->ready},
  list: suspend (String?)->List<ReviewReading> = {listOf(row())}, detail: suspend (String)->ReviewReading = {row(it)},
  image: suspend (String)->ByteArray = {byteArrayOf(1)}, decide: suspend (String,Boolean)->Unit = {_,_->}) =
  ReadingController(scope,report,list,detail,image,decide,{}).also { it.attach("a") }
 @Test fun reportDefaultsToCurrentWeekOnEveryEntry() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined); val c=controller(scope)
  c.open(ReadingPage.Report);assertEquals(monday(),c.state.value.reportWeek)
  c.week(-1);assertEquals(monday().minusWeeks(1),c.state.value.reportWeek);c.close();c.open(ReadingPage.Report)
  assertEquals(monday(),c.state.value.reportWeek);c.week(20);assertEquals(monday(),c.state.value.reportWeek);scope.cancel()
 }
 @Test fun currentWeekUsesFreshReadsOnlyAndRejectsFutureSelections() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
  val calls=mutableListOf<Pair<String,Boolean>>()
  val c=controller(scope, report={week,post->calls.add(week to post);ready.copy(status="Live")})
  c.open(ReadingPage.Report);c.refresh(true)
  c.selectWeek(monday().plusWeeks(1));c.selectWeek(monday().minusDays(1))
  assertEquals(List(2){monday().toString() to false},calls)
  c.selectWeek(monday().minusWeeks(2));assertEquals(monday().minusWeeks(2),c.state.value.reportWeek)
  c.selectWeek(monday());assertEquals(monday(),c.state.value.reportWeek)
  scope.cancel()
 }
 @Test fun frequencyDistinguishesGoalAndProposal() {
  val photo = WeeklyMetric("photo","随拍",3,1,"次")
  assertEquals("本周目标：3 次", photo.frequencyLabel(true))
  assertEquals("建议调整为：每周 1 次", photo.frequencyLabel(false))
  assertEquals("建议维持：每周 3 天", WeeklyMetric("read","阅读",3,4,"天").frequencyLabel(false))
 }
 @Test fun expiryIsSeparateFromBothFinalVotes() {
  assertEquals("已过期", reviewStatus("Expired"))
  assertEquals("已通过", reviewStatus("Approved"))
  assertEquals("已拒绝", reviewStatus("Rejected"))
 }
 @Test fun slowOldWeekCannotOverwriteNewWeek() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val gate=CompletableDeferred<Unit>();var calls=0
  val c=controller(scope, report={_,_->if(calls++==0){withContext(NonCancellable){gate.await()};ready.copy(status="Failed")}else ready})
  c.open(ReadingPage.Report);c.week(-1);gate.complete(Unit)
  assertEquals("Completed",c.state.value.report!!.status);scope.cancel()
 }
 @Test fun failedRefreshKeepsStatisticsAndRetryUsesPost() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var fail=false;var post=false
  val c=controller(scope,report={_,request->post=request;if(fail)throw IOException();ready.copy(status="Failed",canRetry=true)})
  c.open(ReadingPage.Report);c.week(-1);fail=true;c.refresh();assertEquals(2,c.state.value.report!!.metrics.single().completed)
  fail=false;c.refresh(true);assertTrue(post);scope.cancel()
 }
 @Test fun hidingCancelsPollAndAccountChangeClearsContent() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var calls=0
  val c=controller(scope,report={_,_->calls++;ready.copy(status="Generating")})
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
 @Test fun expiredOrLostAccessOnResumeClearsImagesAndDetail() {
  val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);var lost=false
  val c=controller(scope,detail={if(lost)throw ApiFailure(404) else row(it)})
  c.open(ReadingPage.Inbox);c.select("r");c.visible(false);assertTrue(c.state.value.images.isEmpty())
  lost=true;c.visible(true);assertNull(c.state.value.detail);scope.cancel()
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
