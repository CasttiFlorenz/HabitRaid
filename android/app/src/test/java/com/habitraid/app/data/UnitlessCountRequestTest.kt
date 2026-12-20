package com.habitraid.app.data

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import retrofit2.Retrofit
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UnitlessCountRequestTest {
    @Test fun readsTodaysBatchAndRequestsExplicitDeletion() = runBlocking {
        val urls = ConcurrentLinkedQueue<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            urls.add(request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: ""))
            val json = """[{"habitId":"h","planVersion":2,"checkInDate":"2026-12-20",
                "actualValue":1,"targetValue":2,"completed":false}]"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (request.method == "DELETE") 204 else 200).message("OK")
                .body((if (request.method == "DELETE") "" else json).toResponseBody()).build()
        }.build()
        try {
            val api = Retrofit.Builder().baseUrl("https://example.invalid/").client(client)
                .build().create(HabitRaidApi::class.java)
            val repository = ServerRepository(api)
            assertEquals(TodayProgress("h", 2, 1, 2, false, "2026-12-20"),
                repository.todayProgress("test").single())
            repository.deleteHabit("test", "h")
            assertEquals(listOf("/api/v1/check-ins/today", "/api/v1/habits/h?confirm=true"), urls.toList())
        } finally {
            client.dispatcher.executorService.shutdown()
        }
    }

    @Test fun legacyUnitsNeverLeakIntoNewRequests() = runBlocking {
        val requests = ConcurrentLinkedQueue<JSONObject>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            requireNotNull(request.body).writeTo(buffer)
            requests.add(JSONObject(buffer.readUtf8()))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(400).message("Captured").body("{}".toResponseBody()).build()
        }.build()
        try {
            val api = Retrofit.Builder().baseUrl("https://example.invalid/").client(client)
                .build().create(HabitRaidApi::class.java)
            val repository = ServerRepository(api)
            val legacy = CheckInPlan("habit", 3, "count", 4, 12, null, "页")
            suspend fun capture(block: suspend () -> Unit): JSONObject {
                try {
                    block()
                    fail("Expected the local fixture to reject this request")
                } catch (failure: ApiFailure) {
                    assertEquals(400, failure.status)
                }
                return requests.remove().also { assertFalse(it.has("unit")) }
            }
            val rename = capture { repository.updateHabit("test", "habit", " 阅读 ") }
            assertEquals(setOf("name"), rename.keys().asSequence().toSet())
            assertEquals("阅读", rename.getString("name"))
            val save = capture { repository.savePlan("test", "habit", legacy) }
            assertEquals(12, save.getInt("targetCount"))
            assertEquals(3, save.getInt("expectedVersion"))
            val submit = capture { repository.submitCheckIn("test", "habit", legacy, 1, UUID.randomUUID()) }
            assertEquals(1, submit.getInt("count"))
            assertTrue(submit.getBoolean("increment"))
            assertEquals(3, submit.getInt("planVersion"))
            capture { repository.previewAgentPlan("test", UUID.randomUUID(), "阅读", null, "count") }
            capture { repository.generateAgentDraft("test", "habit", UUID.randomUUID(), "阅读", null, "count") }
            assertTrue(requests.isEmpty())
        } finally {
            client.dispatcher.executorService.shutdown()
        }
    }
}
