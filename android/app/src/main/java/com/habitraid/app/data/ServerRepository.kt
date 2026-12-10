package com.habitraid.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.json.JSONObject
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST

interface HabitRaidApi {
    @POST("api/v1/auth/registration-codes")
    suspend fun sendRegistrationCode(@Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/auth/register")
    suspend fun register(@Body credentials: RequestBody): Response<ResponseBody>

    @POST("api/v1/auth/login")
    suspend fun login(@Body credentials: RequestBody): Response<ResponseBody>

    @GET("api/v1/auth/me")
    suspend fun currentAccount(@Header("Authorization") token: String): Response<ResponseBody>
}

class ApiFailure(val status: Int, val errorCode: String? = null) : Exception()
data class AuthSession(val email: String, val accessToken: String)

interface AuthRepository {
    suspend fun sendRegistrationCode(email: String)
    suspend fun register(email: String, password: String, code: String)
    suspend fun login(email: String, password: String): AuthSession
    suspend fun currentAccount(accessToken: String): String
}

class ServerRepository : AuthRepository {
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
        val token = JSONObject(read(api.login(credentials(email, password))))
            .getString("accessToken")
        return AuthSession(currentAccount(token), token)
    }

    override suspend fun currentAccount(accessToken: String): String =
        JSONObject(read(api.currentAccount("Bearer $accessToken"))).getString("email")

    private fun credentials(email: String, password: String): RequestBody =
        body(JSONObject().put("email", email.trim()).put("password", password))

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
