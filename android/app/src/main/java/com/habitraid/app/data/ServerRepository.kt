package com.habitraid.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONObject
import org.json.JSONArray
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import java.util.UUID

interface HabitRaidApi {
    @POST("api/v1/auth/registration-codes")
    suspend fun sendRegistrationCode(@Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/auth/register")
    suspend fun register(@Body credentials: RequestBody): Response<ResponseBody>

    @POST("api/v1/auth/login")
    suspend fun login(@Body credentials: RequestBody): Response<ResponseBody>

    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/auth/me")
    suspend fun currentAccount(@Header("Authorization") token: String): Response<ResponseBody>

    @POST("api/v1/auth/logout")
    suspend fun logout(@Header("Authorization") token: String): Response<ResponseBody>

    @POST("api/v1/habits")
    suspend fun createHabit(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/habits")
    suspend fun listHabits(@Header("Authorization") token: String): Response<ResponseBody>
}

class ApiFailure(val status: Int, val errorCode: String? = null) : Exception()
data class AuthSession(
    val email: String, val accessToken: String, val refreshToken: String = "",
    val accessExpiresAtMillis: Long = Long.MAX_VALUE,
    val sessionExpiresAtMillis: Long = Long.MAX_VALUE
)

interface AuthRepository {
    suspend fun sendRegistrationCode(email: String)
    suspend fun register(email: String, password: String, code: String)
    suspend fun login(email: String, password: String): AuthSession
    suspend fun refresh(email: String, refreshToken: String, requestId: UUID): AuthSession =
        throw UnsupportedOperationException("Refresh is unavailable")
    suspend fun currentAccount(accessToken: String): String
    suspend fun logout(accessToken: String)
}

interface HabitRepository {
    suspend fun createHabit(accessToken: String, name: String, requestId: UUID)
    suspend fun listHabits(accessToken: String): List<HabitSummary>
}

data class HabitSummary(val id: String, val name: String)

class ServerRepository : AuthRepository, HabitRepository {
    private val api = Retrofit.Builder()
        .baseUrl("http://10.0.2.2:8080/")
        .build()
        .create(HabitRaidApi::class.java)

    override suspend fun sendRegistrationCode(email: String) {
        read(api.sendRegistrationCode(body(JSONObject().put("email", email.trim()))))
    }

    override suspend fun register(email: String, password: String, code: String) {
        val request = JSONObject().put("email", email.trim()).put("password", password).put("code", code)
        read(api.register(body(request)))
    }

    override suspend fun login(email: String, password: String): AuthSession {
        val response = JSONObject(read(api.login(credentials(email, password))))
        return session(currentAccount(response.getString("accessToken")), response)
    }

    override suspend fun refresh(email: String, refreshToken: String, requestId: UUID): AuthSession =
        session(email, JSONObject(read(api.refresh(body(JSONObject()
            .put("refreshToken", refreshToken).put("requestId", requestId.toString()))))))

    override suspend fun currentAccount(accessToken: String): String =
        JSONObject(read(api.currentAccount("Bearer $accessToken"))).getString("email")

    override suspend fun logout(accessToken: String) {
        read(api.logout("Bearer $accessToken"))
    }

    override suspend fun createHabit(accessToken: String, name: String, requestId: UUID) {
        read(api.createHabit("Bearer $accessToken", body(JSONObject()
            .put("name", name).put("requestId", requestId.toString()))))
    }

    override suspend fun listHabits(accessToken: String): List<HabitSummary> {
        val response = JSONArray(read(api.listHabits("Bearer $accessToken")))
        return (0 until response.length()).map { index ->
            val habit = response.getJSONObject(index)
            HabitSummary(habit.getString("id"), habit.getString("name"))
        }
    }

    private fun credentials(email: String, password: String): RequestBody =
        body(JSONObject().put("email", email.trim()).put("password", password))

    private fun session(email: String, json: JSONObject): AuthSession = AuthSession(
        email, json.getString("accessToken"), json.getString("refreshToken"),
        java.time.Instant.parse(json.getString("accessExpiresAt")).toEpochMilli(),
        java.time.Instant.parse(json.getString("sessionExpiresAt")).toEpochMilli()
    )

    private fun body(json: JSONObject): RequestBody =
        json.toString().toRequestBody("application/json".toMediaType())

    private fun read(response: Response<ResponseBody>): String {
        if (!response.isSuccessful) {
            val text = response.errorBody()?.use { it.string() }
            val code = text?.let { runCatching { JSONObject(it).optString("errorCode") }.getOrNull() }
            throw ApiFailure(response.code(), code)
        }
        return response.body()?.use { it.string() }.orEmpty()
    }
}
