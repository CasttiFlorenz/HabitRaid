package com.habitraid.app.data
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class ReadingMappingTest {
 @Test fun weeklyMetricsAndAdviceUseReturnedUnits() {
  val result=parseWeeklyReading("""{"status":"Failed","canRetry":true,"statistics":{"habits":[{"habitId":"h","name":"练习","target":10,"completed":2,"unit":"次"}]},"advice":[]}""")
  assertTrue(result.canRetry);assertEquals("次",result.metrics.single().unit);assertEquals(2,result.metrics.single().completed)
 }
 @Test fun optionalTargetsPreserveLegacyAdviceAndUnavailableWeekStatistics() {
  val result = parseWeeklyReading("""{"status":"Completed","canRetry":false,"statistics":{"habits":[]},
   "advice":[{"habitId":"a","text":"新建议","suggestedTarget":3},{"habitId":"b","text":"旧建议"}]}""")
  assertEquals(mapOf("a" to 3),result.suggestedTargets)
  assertEquals("旧建议",result.advice["b"])
  val missing=parseWeeklyReading("""{"errorCode":"weekly_report_not_found","statistics":{"habits":[
   {"habitId":"h","name":"练习","target":3,"completed":2,"unit":"天"}]}}""")
  assertEquals("Unavailable",missing.status);assertFalse(missing.canRetry);assertEquals(2,missing.metrics.single().completed)
  assertTrue(missing.advice.isEmpty())
 }
 @Test fun separateSubmissionIdsAndAllStatusesSurviveMapping() {
  val rows=listOf("Pending","Approved","Rejected","Invalidated","Expired").mapIndexed { i,status ->
   parseReviewReading(JSONObject("""{"id":"$i","habitName":"练习","authorName":"队友","status":"$status","note":"原说明","imageIds":["private-image"],"canDecide":false,"weekStart":"2026-12-14","submittedAt":"2026-12-20T00:00:00Z"}"""))
  }
  assertEquals(5,rows.map{it.id}.toSet().size);assertTrue(rows.all{!it.canDecide});assertEquals("原说明",rows.last().note)
 }
}
