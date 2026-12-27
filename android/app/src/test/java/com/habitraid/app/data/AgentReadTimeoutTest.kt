package com.habitraid.app.data

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit

class AgentReadTimeoutTest {
    @Test fun onlyPreviewAndGenerationGetExtendedReadTimeout() = runBlocking {
        val timeouts = ConcurrentLinkedQueue<List<Int>>()
        val client = habitApiClient()
            .readTimeout(7, TimeUnit.SECONDS)
            .connectTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                timeouts.add(listOf(chain.readTimeoutMillis(), chain.connectTimeoutMillis(), chain.writeTimeoutMillis()))
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body("{}".toResponseBody()).build()
            }.build()
        try {
            val api = Retrofit.Builder().baseUrl("https://example.invalid/").client(client)
                .build().create(HabitRaidApi::class.java)
            val input = "{}".toRequestBody()
            api.previewAgentPlan("test", input).body()?.close()
            api.generateAgentDraft("test", "habit", input).body()?.close()
            api.readingGet("test", "api/v1/weekly-reports/2026-12-21").body()?.close()
            api.readingPost("test", "api/v1/review-submissions/id/decisions", input).body()?.close()
            api.pendingAgentDraft("test", "habit").body()?.close()
            api.confirmAgentDraft("test", "draft", input).body()?.close()
            api.rejectAgentDraft("test", "draft", input).body()?.close()
            api.currentAccount("test").body()?.close()
            api.currentTimer("test", "habit").body()?.close()
            val inference = listOf(65000, 3000, 5000)
            val normal = listOf(7000, 3000, 5000)
            assertEquals(List(2) { inference } + List(7) { normal }, timeouts.toList())
        } finally {
            client.dispatcher.executorService.shutdown()
        }
    }
}
