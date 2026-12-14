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
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.UUID

interface HabitRaidApi {
    @GET("api/v1/squads")
    suspend fun squads(@Header("Authorization") token: String, @Query("page") page: Int): Response<ResponseBody>

    @GET("api/v1/squads/{id}")
    suspend fun squad(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @PUT("api/v1/squads/{id}")
    suspend fun updateSquad(@Header("Authorization") token: String, @Path("id") id: String,
                            @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/squads/{id}/disband")
    suspend fun disbandSquad(@Header("Authorization") token: String, @Path("id") id: String,
                             @Body request: RequestBody): Response<ResponseBody>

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

    @PUT("api/v1/auth/me")
    suspend fun updateProfile(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/auth/logout")
    suspend fun logout(@Header("Authorization") token: String): Response<ResponseBody>

    @POST("api/v1/auth/password-reset-requests")
    suspend fun requestPasswordReset(@Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/auth/password-resets")
    suspend fun resetPassword(@Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/auth/account-deletion")
    suspend fun accountDeletionStatus(@Header("Authorization") token: String): Response<ResponseBody>

    @POST("api/v1/auth/account-deletion")
    suspend fun requestAccountDeletion(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/auth/account-deletion/cancel")
    suspend fun cancelAccountDeletion(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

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

data class AccountDeletionStatus(val status: String, val deadlineUtc: String?, val canCancel: Boolean)

data class DisplayItem(val name: String, val resource: String)
data class ProfileShowcase(
    val email: String,
    val nickname: String? = null,
    val avatar: String? = null,
    val timeZone: String = "UTC",
    val level: Int = 1,
    val frame: DisplayItem = DisplayItem("基础头像框", "frame_default"),
    val medals: List<DisplayItem> = emptyList()
)

interface AuthRepository {
    suspend fun sendRegistrationCode(email: String)
    suspend fun register(email: String, password: String, code: String)
    suspend fun login(email: String, password: String): AuthSession
    suspend fun refresh(email: String, refreshToken: String, requestId: UUID): AuthSession =
        throw UnsupportedOperationException("Refresh is unavailable")
    suspend fun currentAccount(accessToken: String): String
    suspend fun profileShowcase(accessToken: String): ProfileShowcase =
        ProfileShowcase(currentAccount(accessToken))
    suspend fun updateProfile(accessToken: String, nickname: String?, avatar: String?, timeZone: String) {
        throw UnsupportedOperationException("Profile editing is unavailable")
    }
    suspend fun logout(accessToken: String)
    suspend fun requestPasswordReset(email: String) { throw UnsupportedOperationException("Password recovery is unavailable") }
    suspend fun resetPassword(token: String, newPassword: String) { throw UnsupportedOperationException("Password recovery is unavailable") }
    suspend fun accountDeletionStatus(accessToken: String): AccountDeletionStatus =
        throw UnsupportedOperationException("Account deletion is unavailable")
    suspend fun requestAccountDeletion(accessToken: String, password: String): AccountDeletionStatus =
        throw UnsupportedOperationException("Account deletion is unavailable")
    suspend fun cancelAccountDeletion(accessToken: String, password: String): AccountDeletionStatus =
        throw UnsupportedOperationException("Account deletion is unavailable")
}

interface HabitRepository {
    suspend fun createHabit(accessToken: String, name: String, requestId: UUID)
    suspend fun listHabits(accessToken: String): List<HabitSummary>
}

data class HabitSummary(val id: String, val name: String)

class ServerRepository : AuthRepository, HabitRepository, SquadRepository {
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

    override suspend fun profileShowcase(accessToken: String): ProfileShowcase {
        val account = JSONObject(read(api.currentAccount("Bearer $accessToken")))
        fun item(json: JSONObject) = DisplayItem(json.getString("name"), json.getString("resource"))
        val medals = account.optJSONArray("medals")
        return ProfileShowcase(
            email = account.getString("email"),
            nickname = if (account.isNull("nickname")) null else account.getString("nickname"),
            avatar = if (account.isNull("avatar")) null else account.getString("avatar"),
            timeZone = account.optString("timeZone", "UTC"),
            level = account.optInt("level", 1),
            frame = account.optJSONObject("avatarFrame")?.let(::item) ?: DisplayItem("基础头像框", "frame_default"),
            medals = medals?.let { array -> List(array.length()) { item(array.getJSONObject(it)) } }.orEmpty()
        )
    }

    override suspend fun updateProfile(accessToken: String, nickname: String?, avatar: String?, timeZone: String) {
        read(api.updateProfile("Bearer $accessToken", body(JSONObject()
            .put("nickname", nickname ?: JSONObject.NULL)
            .put("avatar", avatar ?: JSONObject.NULL)
            .put("timeZone", timeZone))))
    }

    override suspend fun logout(accessToken: String) {
        read(api.logout("Bearer $accessToken"))
    }

    override suspend fun requestPasswordReset(email: String) {
        read(api.requestPasswordReset(body(JSONObject().put("email", email.trim()))))
    }

    override suspend fun resetPassword(token: String, newPassword: String) {
        read(api.resetPassword(body(JSONObject().put("token", token).put("newPassword", newPassword))))
    }

    override suspend fun accountDeletionStatus(accessToken: String): AccountDeletionStatus =
        deletionStatus(read(api.accountDeletionStatus("Bearer $accessToken")))

    override suspend fun requestAccountDeletion(accessToken: String, password: String): AccountDeletionStatus =
        deletionStatus(read(api.requestAccountDeletion("Bearer $accessToken", body(JSONObject().put("password", password)))))

    override suspend fun cancelAccountDeletion(accessToken: String, password: String): AccountDeletionStatus =
        deletionStatus(read(api.cancelAccountDeletion("Bearer $accessToken", body(JSONObject().put("password", password)))))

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

    override suspend fun squads(token: String, page: Int): SquadPage {
        val result = JSONObject(read(api.squads("Bearer $token", page)))
        val items = result.getJSONArray("items")
        return SquadPage(List(items.length()) { items.getJSONObject(it).squadInfo() },
            result.getInt("page"), result.getBoolean("hasMore"))
    }

    override suspend fun squad(token: String, id: String): SquadInfo =
        JSONObject(read(api.squad("Bearer $token", id))).squadInfo()

    override suspend fun updateSquad(token: String, changes: SquadInfo) {
        val update = JSONObject().put("name", changes.name.trim()).put("description", changes.description.trim())
            .put("memberLimit", changes.memberLimit).put("visibility", changes.visibility)
            .put("expectedVersion", changes.version)
        read(api.updateSquad("Bearer $token", changes.id, body(update)))
    }

    override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) {
        val decision = JSONObject().put("confirmed", true).put("expectedVersion", expectedVersion)
        read(api.disbandSquad("Bearer $token", id, body(decision)))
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

    private fun deletionStatus(text: String): AccountDeletionStatus {
        val json = JSONObject(text)
        return AccountDeletionStatus(
            json.optString("status", "none"),
            json.optString("deadlineUtc").takeIf { it.isNotBlank() && it != "null" },
            json.optBoolean("canCancel", false)
        )
    }

    private fun read(response: Response<ResponseBody>): String {
        if (!response.isSuccessful) {
            val text = response.errorBody()?.use { it.string() }
            val code = text?.let { runCatching { JSONObject(it).optString("errorCode") }.getOrNull() }
            throw ApiFailure(response.code(), code)
        }
        return response.body()?.use { it.string() }.orEmpty()
    }
}
