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
import java.util.UUID

class Issue354ReviewContractsTest {
    @Test fun uploadsMultipartAndSubmitsRosterMembershipIdsWithStableRequestKey() = runBlocking {
        val posts = mutableListOf<JSONObject>()
        var uploaded = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("Bearer test-token", request.header("Authorization"))
            val buffer = Buffer(); request.body!!.writeTo(buffer)
            val reply = if (request.url.encodedPath.endsWith("evidence-images")) {
                assertTrue(request.body!!.contentType().toString().startsWith("multipart/form-data; boundary="))
                val multipart = buffer.readUtf8()
                assertTrue(multipart.contains("name=\"file\"; filename=\"evidence.png\""))
                assertTrue(multipart.contains("Content-Type: image/png"))
                uploaded = true
                """{"imageId":"image-id","expiresAt":"2099-01-01T00:00:00Z"}"""
            } else {
                assertEquals("/api/v1/habits/h/review-submissions", request.url.encodedPath)
                posts += JSONObject(buffer.readUtf8())
                """{"id":"submission","status":"Pending","pointsAwarded":0}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(reply.toResponseBody()).build()
        }.build()
        try {
            val repository = ServerRepository(Retrofit.Builder().baseUrl("https://example.invalid/").client(client)
                .build().create(HabitRaidApi::class.java))
            val image = repository.uploadEvidence("test-token", EvidenceImage(byteArrayOf(1, 2, 3), "image/png"))
            assertTrue(uploaded); assertEquals("image-id", image.imageId)
            val input = ReviewSubmissionInput(UUID.randomUUID(), "squad", listOf("membership-1", "membership-2"),
                listOf(image.imageId), "今天完成了练习")
            repeat(2) {
                val result = repository.submitReview("test-token", "h", input)
                assertEquals("Pending", result.status); assertEquals(0, result.pointsAwarded)
            }
            for (post in posts) {
                assertEquals(setOf("requestId", "squadId", "reviewerMembershipIds", "imageIds", "note"), post.keys().asSequence().toSet())
                assertEquals(input.requestId.toString(), post.getString("requestId"))
                assertEquals("membership-2", post.getJSONArray("reviewerMembershipIds").getString(1))
                assertEquals("image-id", post.getJSONArray("imageIds").getString(0))
                assertEquals(input.note, post.getString("note"))
                assertFalse(post.toString().contains("content://"))
            }
        } finally { client.dispatcher.executorService.shutdown() }
    }
}
