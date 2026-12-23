package com.habitraid.app.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit

class ChallengeReviewContractsTest {
    private fun fixture(reply: (okhttp3.Request) -> String, test: suspend (ServerRepository) -> Unit) = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(reply(chain.request()).toResponseBody()).build()
        }.build()
        try {
            test(ServerRepository(Retrofit.Builder().baseUrl("https://example.invalid/")
                .client(client).build().create(HabitRaidApi::class.java)))
        } finally { client.dispatcher.executorService.shutdown() }
    }

    @Test fun reviewRoundTripAndSwitchToTimerClearInactiveFields() {
        var saved = JSONObject("""{"habitId":"h","version":1,"method":"count"}""")
        fixture({ request ->
            if (request.method == "PUT") {
                val buffer = Buffer(); request.body!!.writeTo(buffer)
                val body = JSONObject(buffer.readUtf8())
                if (body.getString("method") == "review") {
                    assertEquals(10, body.getInt("weeklyTargetCount"))
                    assertTrue(body.isNull("weeklyTargetDays"))
                    assertTrue(body.isNull("targetCount"))
                    assertTrue(body.isNull("targetDurationSeconds"))
                } else {
                    assertEquals("timed", body.getString("method"))
                    assertTrue(body.isNull("weeklyTargetCount"))
                    assertTrue(body.isNull("targetCount"))
                    assertEquals(1200, body.getInt("targetDurationSeconds"))
                }
                saved = body.put("habitId", "h").put("version", body.getInt("expectedVersion") + 1)
            }
            saved.toString()
        }) { repository ->
            // Deliberately supply stale inactive values: the repository must sanitize them.
            repository.savePlan("token", "h", CheckInPlan("h", 1, "review", 7, 3, 600, "页", 10))
            val reopened = repository.getPlan("token", "h")
            assertEquals(10, reopened.weeklyTargetCount)
            assertEquals("review", reopened.method)
            assertTrue(reopened.configured)
            repository.savePlan("token", "h", reopened.copy(method = "timed", weeklyTargetDays = 4,
                targetDurationSeconds = 1200))
            assertNull(repository.getPlan("token", "h").weeklyTargetCount)
        }
    }

    @Test fun weeklyCountsAndLegacyDaysUseServerUnit() {
        var review = true
        fixture({ """{"achievedDays":3,"targetDays":4,"targetMet":false,"todayAchieved":true,
            "start":"2026-12-21","endExclusive":"2026-12-28","planVersion":2
            ${if (review) ",\"targetCount\":10,\"achievedCount\":8,\"unit\":\"次\"" else ""}}""" }) { repository ->
            val count = repository.weeklyProgress("token", "h")
            assertEquals(10, count.target); assertEquals(8, count.achieved); assertEquals("次", count.displayUnit)
            review = false
            val days = repository.weeklyProgress("token", "h")
            assertEquals(4, days.target); assertEquals(3, days.achieved); assertEquals("天", days.displayUnit)
        }
    }

    @Test fun optionsAndPreparationReadServerChallengeSnapshot() {
        fixture({ request ->
            if (request.url.encodedPath.endsWith("raid-options")) """[{
                "templateId":"t","templateVersion":1,"name":"守护者","minimumPlayers":2,"minimumLevel":1,
                "costs":{"attack":1,"defense":1,"support":1,"rescue":1,"unit":"action_points"},
                "selectable":true,"disabledReasons":[],"objectives":["defeat-boss","timed-contribution"],
                "duration":{"minimum":30,"maximum":120,"step":30},
                "difficulties":[{"code":"normal"},{"code":"hard"}],
                "challenges":[{"version":1,"difficulty":"normal","nightDamage":3,"experiencePercent":100},
                {"version":1,"difficulty":"hard","nightDamage":8,"experiencePercent":200}]}]"""
            else """{"preparationId":"p","version":2,"templateId":"t","templateVersion":1,
                "objective":"timed-contribution","durationMinutes":60,"difficulty":"hard","readyCount":1,
                "members":[{"membershipId":"m","participating":true}],
                "challenge":{"version":1,"difficulty":"hard","nightDamage":9,"experiencePercent":250}}"""
        }) { repository ->
            val option = repository.raidOptions("token", "s").single()
            assertEquals(listOf(3, 8), option.challenges.map { it.nightDamage })
            assertEquals(listOf(100, 200), option.challenges.map { it.experiencePercent })
            val prep = repository.raidPreparation("token", "s")!!
            assertEquals(60, prep.durationMinutes)
            // The saved snapshot wins even if the current catalog changes.
            assertEquals(9, prep.challenge!!.nightDamage)
            assertEquals(250, prep.challenge.experiencePercent)
        }
    }
}
