package com.habitraid.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.MultipartBody
import retrofit2.http.Multipart
import retrofit2.http.Part
import okhttp3.OkHttpClient
import retrofit2.Invocation
import java.util.concurrent.TimeUnit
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
import retrofit2.http.PATCH
import retrofit2.http.PUT
import retrofit2.http.DELETE
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.UUID

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
private annotation class ModelInference

// Only model inference may outlive the normal read deadline. Keep authentication,
// draft reads, confirmation and all other calls on the caller's original timeouts.
internal fun habitApiClient() = OkHttpClient.Builder().addInterceptor { chain ->
    val request = chain.request()
    val method = request.tag(Invocation::class.java)?.method()
    val next = if (method?.isAnnotationPresent(ModelInference::class.java) == true)
        chain.withReadTimeout(65, TimeUnit.SECONDS) else chain
    next.proceed(request)
}

interface HabitRaidApi {
    @GET("api/v1/agent-settings")
    suspend fun agentSettings(@Header("Authorization") token: String): Response<ResponseBody>

    @PUT("api/v1/agent-settings")
    suspend fun updateAgentSettings(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @DELETE("api/v1/agent-settings")
    suspend fun resetAgentSettings(@Header("Authorization") token: String): Response<ResponseBody>

    @GET suspend fun readingGet(@Header("Authorization") token: String, @retrofit2.http.Url path: String): Response<ResponseBody>
    @POST suspend fun readingPost(@Header("Authorization") token: String, @retrofit2.http.Url path: String, @Body request: RequestBody): Response<ResponseBody>
    @retrofit2.http.Streaming
    @GET suspend fun readingImage(@Header("Authorization") token: String, @retrofit2.http.Url path: String): Response<ResponseBody>

    @Multipart
    @POST("api/v1/evidence-images")
    suspend fun uploadEvidence(@Header("Authorization") token: String,
        @Part file: MultipartBody.Part): Response<ResponseBody>

    @POST("api/v1/habits/{id}/review-submissions")
    suspend fun submitReview(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>

    @PUT("api/v1/auth/me/avatar-frame")
    suspend fun equipAvatarFrame(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/auth/me/items")
    suspend fun ownedProfileItems(@Header("Authorization") token: String): Response<ResponseBody>
    @GET("api/v1/raid-runs/records")
    suspend fun raidRecords(@Header("Authorization") token: String, @Query("page") page: Int,
        @Query("pageSize") pageSize: Int): Response<ResponseBody>

    @GET("api/v1/raid-runs/history")
    suspend fun raidHistory(@Header("Authorization") token: String, @Query("cursor") cursor: String?,
        @Query("pageSize") pageSize: Int): Response<ResponseBody>

    @GET("api/v1/raid-runs/{runId}/report")
    suspend fun raidReport(@Header("Authorization") token: String, @Path("runId") runId: String): Response<ResponseBody>
    @GET("api/v1/raid-runs/notifications")
    suspend fun raidReportNotices(@Header("Authorization") token: String): Response<ResponseBody>
    @POST("api/v1/raid-runs/notifications/{id}/ack")
    suspend fun acknowledgeRaidReport(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>
    @POST("api/v1/squads/{id}/raid-runs/{runId}/actions")
    suspend fun raidAction(@Header("Authorization") token: String, @Path("id") id: String,
        @Path("runId") runId: String, @Body request: RequestBody): Response<ResponseBody>
    @GET("api/v1/squads/{id}/raid-lobby")
    suspend fun raidLobby(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>
    @POST("api/v1/squads/{id}/raid-preparation/cancel")
    suspend fun cancelRaidPreparation(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>
    @GET("api/v1/squads/{id}/raid-runs/{runId}")
    suspend fun raidRunOverview(@Header("Authorization") token: String, @Path("id") id: String,
        @Path("runId") runId: String): Response<ResponseBody>
    @POST("api/v1/squads/{id}/raid-preparation/start")
    suspend fun startRaid(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>
    @GET("api/v1/squads/{id}/raid-options")
    suspend fun raidOptions(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @GET("api/v1/squads/{id}/raid-preparation")
    suspend fun raidPreparation(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @PUT("api/v1/squads/{id}/raid-preparation")
    suspend fun saveRaidPreparation(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>

    @PUT("api/v1/squads/{id}/raid-preparation/participation")
    suspend fun chooseRaidParticipation(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/squads/{id}/raid-preparation/readiness")
    suspend fun raidReadiness(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @GET("api/v1/squads")
    suspend fun squads(@Header("Authorization") token: String, @Query("page") page: Int): Response<ResponseBody>

    @GET("api/v1/squads/{id}")
    suspend fun squad(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @POST("api/v1/squads")
    suspend fun createSquad(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/squads/{id}/members")
    suspend fun squadMembers(@Header("Authorization") token: String, @Path("id") id: String,
        @Query("page") page: Int): Response<ResponseBody>

    @GET("api/v1/squads/{id}/invitations/current")
    suspend fun currentInvitation(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @POST("api/v1/squads/{id}/invitations")
    suspend fun createInvitation(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/squads/{id}/invitations/{invitationId}/revoke")
    suspend fun revokeInvitation(@Header("Authorization") token: String, @Path("id") id: String,
        @Path("invitationId") invitationId: String): Response<ResponseBody>

    @POST("api/v1/squad-invitations/preview")
    suspend fun previewInvitation(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/squad-invitations/join")
    suspend fun joinSquad(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @PUT("api/v1/squads/{id}")
    suspend fun updateSquad(@Header("Authorization") token: String, @Path("id") id: String,
                            @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/squads/{id}/disband")
    suspend fun disbandSquad(@Header("Authorization") token: String, @Path("id") id: String,
                             @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/squads/{id}/leave")
    suspend fun leaveSquad(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/squads/{id}/remove")
    suspend fun removeSquadMember(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/squads/{id}/transfer-leadership")
    suspend fun transferSquadLeadership(@Header("Authorization") token: String, @Path("id") id: String,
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

    @GET("api/v1/habits/archived")
    suspend fun archivedHabits(@Header("Authorization") token: String): Response<ResponseBody>

    @GET("api/v1/habits/summary")
    suspend fun habitCapacity(@Header("Authorization") token: String): Response<ResponseBody>

    @GET("api/v1/habits/{id}/reminder")
    suspend fun habitReminder(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @PUT("api/v1/habits/{id}/reminder")
    suspend fun updateHabitReminder(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/habits/{id}")
    suspend fun habitDetail(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @PATCH("api/v1/habits/{id}")
    suspend fun updateHabit(@Header("Authorization") token: String, @Path("id") id: String,
        @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/habits/{id}/archive")
    suspend fun archiveHabit(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @POST("api/v1/habits/{id}/restore")
    suspend fun restoreHabit(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @DELETE("api/v1/habits/{id}")
    suspend fun deleteHabit(@Header("Authorization") token: String, @Path("id") id: String,
        @Query("confirm") confirm: Boolean = true): Response<ResponseBody>

    @GET("api/v1/habits/{id}/check-in-plan")
    suspend fun getPlan(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @PUT("api/v1/habits/{id}/check-in-plan")
    suspend fun savePlan(@Header("Authorization") token: String, @Path("id") id: String, @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/habits/{id}/weekly-progress")
    suspend fun weeklyProgress(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @GET("api/v1/check-ins/today")
    suspend fun todayProgress(@Header("Authorization") token: String): Response<ResponseBody>

    @POST("api/v1/habits/{id}/check-ins")
    suspend fun submitCheckIn(@Header("Authorization") token: String, @Path("id") id: String, @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/habits/{id}/check-in-timers")
    suspend fun startTimer(@Header("Authorization") token: String, @Path("id") id: String, @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/habits/{id}/check-in-timers")
    suspend fun currentTimer(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @PATCH("api/v1/habits/{id}/check-in-timers/{timerId}")
    suspend fun changeTimer(@Header("Authorization") token: String, @Path("id") id: String, @Path("timerId") timerId: String, @Body request: RequestBody): Response<ResponseBody>

    @ModelInference
    @POST("api/v1/habits/{id}/agent-drafts")
    suspend fun generateAgentDraft(@Header("Authorization") token: String, @Path("id") id: String, @Body request: RequestBody): Response<ResponseBody>

    @ModelInference
    @POST("api/v1/agent-drafts/preview")
    suspend fun previewAgentPlan(@Header("Authorization") token: String, @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/habits/{id}/agent-drafts/pending")
    suspend fun pendingAgentDraft(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @GET("api/v1/agent-drafts/{id}")
    suspend fun agentDraft(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>

    @POST("api/v1/agent-drafts/{id}/confirm")
    suspend fun confirmAgentDraft(@Header("Authorization") token: String, @Path("id") id: String, @Body request: RequestBody): Response<ResponseBody>

    @POST("api/v1/agent-drafts/{id}/reject")
    suspend fun rejectAgentDraft(@Header("Authorization") token: String, @Path("id") id: String, @Body request: RequestBody): Response<ResponseBody>

    @GET("api/v1/check-ins")
    suspend fun checkIns(@Header("Authorization") token: String, @Query("page") page: Int, @Query("pageSize") pageSize: Int, @Query("habitId") habitId: String?): Response<ResponseBody>

    @GET("api/v1/check-ins/{id}")
    suspend fun checkInDetail(@Header("Authorization") token: String, @Path("id") id: String): Response<ResponseBody>


    @GET("api/v1/action-points/balance")
    suspend fun actionPointBalance(@Header("Authorization") token: String): Response<ResponseBody>

    @GET("api/v1/action-points/ledger")
    suspend fun actionPointLedger(@Header("Authorization") token: String, @Query("page") page: Int,
        @Query("pageSize") pageSize: Int): Response<ResponseBody>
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
    val timeZone: String = BEIJING_ZONE_ID,
    val level: Int = 1,
    val frame: DisplayItem = DisplayItem("基础头像框", "frame_default"),
    val medals: List<DisplayItem> = emptyList(),
    val experience: Long = 0,
    val experienceInLevel: Long = 0,
    val experienceRequiredForLevelUp: Long? = null,
    val experienceRemainingForLevelUp: Long? = null,
    val isMaxLevel: Boolean = false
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
    suspend fun updateProfile(accessToken: String, nickname: String?, avatar: String?) {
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
    suspend fun createHabitAndReturn(accessToken: String, name: String, requestId: UUID): HabitSummary? {
        createHabit(accessToken, name, requestId)
        return null
    }
    suspend fun listHabits(accessToken: String): List<HabitSummary>
    suspend fun archivedHabits(accessToken: String): List<HabitSummary> = emptyList()
    suspend fun habitCapacity(accessToken: String): HabitCapacity? = null
    suspend fun habitReminder(accessToken: String, id: String): HabitReminder = HabitReminder()
    suspend fun updateHabitReminder(accessToken: String, id: String, reminder: HabitReminder): HabitReminder =
        throw UnsupportedOperationException()
    suspend fun habitDetail(accessToken: String, id: String): HabitSummary =
        listHabits(accessToken).first { it.id == id }
    suspend fun updateHabit(accessToken: String, id: String, name: String): HabitSummary =
        throw UnsupportedOperationException()
    suspend fun setHabitArchived(accessToken: String, id: String, archived: Boolean): HabitSummary =
        throw UnsupportedOperationException()
    suspend fun deleteHabit(accessToken: String, id: String) { throw UnsupportedOperationException() }
}

data class PlanReference(val id: String, val version: Int)
data class HabitSummary(val id: String, val name: String, val status: String = "Active", val currentPlan: PlanReference? = null)
data class HabitCapacity(val activeCount: Int, val activeLimit: Int)
data class HabitReminder(val enabled: Boolean = false, val time: String? = null) {
    fun valid(): Boolean = (!enabled || time != null) && (time == null || Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]").matches(time))
}
data class CheckInPlan(val habitId: String, val version: Int, val method: String, val weeklyTargetDays: Int?, val targetCount: Int?, val targetDurationSeconds: Int?, val unit: String?, val weeklyTargetCount: Int? = null) {
    val configured get() = weeklyTargetDays != null || weeklyTargetCount != null
}
data class TodayProgress(val habitId: String, val planVersion: Int, val actualValue: Int,
    val targetValue: Int, val completed: Boolean, val checkInDate: String)
data class WeeklyProgress(val achievedDays: Int, val targetDays: Int?, val targetMet: Boolean, val todayAchieved: Boolean,
    val start: String? = null, val endExclusive: String? = null, val planVersion: Int? = null,
    val targetCount: Int? = null, val achievedCount: Int? = null, val unit: String? = null) {
    val target get() = targetCount ?: targetDays
    val achieved get() = achievedCount ?: achievedDays
    val displayUnit get() = unit ?: if (targetCount != null) "次" else "天"
}

data class ActionPointEntry(val id: String, val checkInId: String?, val direction: String, val amount: Long,
    val reason: String, val postedAtUtc: String, val ruleVersion: Int,
    val raidRunId: String? = null, val raidActionId: String? = null)
data class ActionPointLedgerPage(val items: List<ActionPointEntry> = emptyList(), val page: Int = 1,
    val pageSize: Int = 20, val totalCount: Int = 0, val hasMore: Boolean = false)
data class CheckInPlanSnapshot(val version: Int, val method: String, val weeklyTargetDays: Int?,
    val targetCount: Int?, val targetDurationSeconds: Int?, val unit: String?)
data class CheckInRecord(val id: String, val habitId: String, val status: String, val actualValue: Int?,
    val pointsAwarded: Int, val actionPointBalance: Long, val checkInDate: String? = null,
    val plan: CheckInPlanSnapshot? = null)
data class CheckInHistoryPage(val items: List<CheckInRecord>, val page: Int, val hasMore: Boolean)
data class CheckInTimer(val id: String, val habitId: String, val planVersion: Int, val status: String, val stateVersion: Int, val elapsedSeconds: Int, val expiresAtUtc: String?)
data class AgentRecommendation(val method: String, val weeklyTargetDays: Int?, val targetCount: Int?, val targetDurationSeconds: Int?, val unit: String?, val completionCriteria: String, val evidenceRequirements: String, val reminderRecommendation: String, val riskNotice: String, val rationale: String, val weeklyTargetCount: Int? = null)
data class AgentDraft(val id: String, val habitId: String, val habitVersion: Int, val status: String, val recommendation: AgentRecommendation)

interface AgentRepository {
    suspend fun previewAgentPlan(token: String, requestId: UUID, goal: String, preferences: String?,
        preferredMethod: String?): AgentRecommendation = throw UnsupportedOperationException()
    suspend fun pendingAgentDraft(token: String, habitId: String): AgentDraft? = null
    suspend fun agentDraft(token: String, draftId: String): AgentDraft = throw UnsupportedOperationException()
    suspend fun generateAgentDraft(token: String, habitId: String, requestId: UUID, goal: String, preferences: String?, preferredMethod: String?): AgentDraft
    suspend fun decideAgentDraft(token: String, draft: AgentDraft, requestId: UUID, confirm: Boolean): String
}

interface HabitPlanRepository {
    suspend fun getPlan(token: String, habitId: String): CheckInPlan
    suspend fun savePlan(token: String, habitId: String, plan: CheckInPlan): CheckInPlan
    suspend fun todayProgress(token: String): List<TodayProgress> = emptyList()
    suspend fun weeklyProgress(token: String, habitId: String): WeeklyProgress
    suspend fun submitCheckIn(token: String, habitId: String, plan: CheckInPlan, count: Int, requestId: UUID): CheckInRecord
    suspend fun startTimer(token: String, habitId: String, plan: CheckInPlan, requestId: UUID): CheckInTimer
    suspend fun currentTimer(token: String, habitId: String): CheckInTimer
    suspend fun changeTimer(token: String, habitId: String, timer: CheckInTimer, action: String): CheckInTimer
    suspend fun submitTimedCheckIn(token: String, habitId: String, plan: CheckInPlan, timer: CheckInTimer, requestId: UUID): CheckInRecord
    suspend fun listCheckIns(token: String, habitId: String, page: Int = 1): List<CheckInRecord>
    suspend fun listCheckInsPage(token: String, habitId: String, page: Int = 1): CheckInHistoryPage =
        CheckInHistoryPage(listCheckIns(token, habitId, page), page, false)
    suspend fun actionPointBalance(token: String): Long = 0
    suspend fun actionPointLedger(token: String, page: Int = 1, pageSize: Int = 20): ActionPointLedgerPage = ActionPointLedgerPage()
    suspend fun checkInDetail(token: String, id: String): CheckInRecord = throw UnsupportedOperationException()
}

class ServerRepository internal constructor(private val api: HabitRaidApi) : AuthRepository, HabitRepository, SquadRepository, HabitPlanRepository, AgentRepository, RaidPreparationRepository, RaidContinuityRepository, RaidBattleRepository, RaidActionRepository, RaidReportRepository, ProfileInventoryRepository, RaidHistoryRepository, RecordsRepository, ReviewSubmissionRepository {
    override suspend fun records(token: String, category: RecordCategory, page: Int): RecordsPage {
        val response = when (category) {
            RecordCategory.CheckIns -> return parseCheckInHistory(read(api.readingGet("Bearer $token", "api/v1/check-ins/records")))
            RecordCategory.Raids -> api.raidRecords("Bearer $token", page, 20)
        }
        return parseRecords(read(response), category)
    }

    override suspend fun equipAvatarFrame(token: String, frameId: String?) {
        read(api.equipAvatarFrame("Bearer $token", body(JSONObject().put("frameId", frameId ?: JSONObject.NULL))))
    }

    suspend fun agentSettings(token: String): AgentSettings =
        parseAgentSettings(read(api.agentSettings("Bearer $token")))

    suspend fun saveAgentSettings(token: String, baseUrl: String, model: String, key: String): AgentSettings {
        val json = agentSettingsPayload(baseUrl, model, key)
        return parseAgentSettings(read(api.updateAgentSettings("Bearer $token", body(json))))
    }

    suspend fun resetAgentSettings(token: String): AgentSettings =
        parseAgentSettings(read(api.resetAgentSettings("Bearer $token")))

    override suspend fun weeklyReport(token: String, week: String): WeeklyReading {
        val path = "api/v1/weekly-reports/$week"
        val response = api.readingGet("Bearer $token", path)
        if (response.code() == 404) {
            val raw = response.errorBody()?.use { it.string() }.orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            val code = json?.optString("errorCode")
            if (code == "weekly_report_not_found" && json?.optJSONObject("statistics") != null)
                return parseWeeklyReading(raw)
            throw ApiFailure(404, code)
        }
        return parseWeeklyReading(read(response))
    }
    override suspend fun reviewList(token: String, week: String?): List<ReviewReading> {
        val path = if (week == null) "api/v1/reviews/inbox" else "api/v1/review-submissions/mine?weekStart=$week"
        val rows = JSONArray(read(api.readingGet("Bearer $token", path)))
        return List(rows.length()) { parseReviewReading(rows.getJSONObject(it)) }
    }
    override suspend fun reviewDetail(token: String, id: String) = parseReviewReading(JSONObject(read(api.readingGet("Bearer $token", "api/v1/review-submissions/$id"))))
    override suspend fun reviewDecision(token: String, id: String, approve: Boolean) {
        read(api.readingPost("Bearer $token", "api/v1/review-submissions/$id/decisions", body(JSONObject().put("decision", if (approve) "approve" else "reject"))))
    }
    override suspend fun reviewImage(token: String, id: String): ByteArray {
        val response = api.readingImage("Bearer $token", "api/v1/evidence-images/$id")
        if (!response.isSuccessful) { response.errorBody()?.close(); throw ApiFailure(response.code()) }
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            response.body()?.use { it.byteStream().use(EvidenceImageRules::read) } ?: throw java.io.IOException()
        }
    }
    override suspend fun ownedProfileItems(token: String)=parseOwnedProfileItems(read(api.ownedProfileItems("Bearer $token")))
    override suspend fun raidHistory(token: String, cursor: String?, pageSize: Int) =
        parseRaidHistory(read(api.raidHistory("Bearer $token", cursor, pageSize)))
    override suspend fun raidReport(token: String, runId: String)=parseRaidReport(read(api.raidReport("Bearer $token",runId)))
    override suspend fun raidReportNotices(token: String)=parseRaidReportNotices(read(api.raidReportNotices("Bearer $token")))
    override suspend fun acknowledgeRaidReport(token: String, notificationId: String){read(api.acknowledgeRaidReport("Bearer $token",notificationId))}
    constructor(baseUrl: String = com.habitraid.app.BuildConfig.API_BASE_URL) : this(
        Retrofit.Builder().baseUrl(baseUrl).client(habitApiClient().build()).build().create(HabitRaidApi::class.java)
    )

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
        return parseProfileShowcase(read(api.currentAccount("Bearer $accessToken")))
    }

    override suspend fun updateProfile(accessToken: String, nickname: String?, avatar: String?) {
        read(api.updateProfile("Bearer $accessToken", body(JSONObject()
            .put("nickname", nickname ?: JSONObject.NULL)
            .put("avatar", avatar ?: JSONObject.NULL)
            .put("timeZone", BEIJING_ZONE_ID))))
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

    override suspend fun createHabitAndReturn(accessToken: String, name: String, requestId: UUID): HabitSummary {
        val json = JSONObject(read(api.createHabit("Bearer $accessToken", body(JSONObject()
            .put("name", name).put("requestId", requestId.toString())))))
        return HabitSummary(json.getString("id"), json.getString("name"))
    }

    override suspend fun generateAgentDraft(token: String, habitId: String, requestId: UUID, goal: String, preferences: String?, preferredMethod: String?): AgentDraft {
        val json = JSONObject(read(api.generateAgentDraft("Bearer $token", habitId, body(JSONObject()
            .put("requestId", requestId.toString()).put("goal", goal)
            .put("preferences", preferences ?: JSONObject.NULL).put("preferredMethod", preferredMethod ?: JSONObject.NULL)))))
        return json.agentDraft()
    }

    override suspend fun previewAgentPlan(token: String, requestId: UUID, goal: String,
        preferences: String?, preferredMethod: String?): AgentRecommendation =
        JSONObject(read(api.previewAgentPlan("Bearer $token", body(JSONObject()
            .put("requestId", requestId.toString()).put("goal", goal)
            .put("preferences", preferences ?: JSONObject.NULL).put("preferredMethod", preferredMethod ?: JSONObject.NULL))))).getJSONObject("recommendation").agentRecommendation()

    override suspend fun pendingAgentDraft(token: String, habitId: String): AgentDraft? {
        val response = api.pendingAgentDraft("Bearer $token", habitId)
        if (response.code() == 404) { response.errorBody()?.close(); return null }
        return JSONObject(read(response)).agentDraft()
    }

    override suspend fun agentDraft(token: String, draftId: String): AgentDraft =
        JSONObject(read(api.agentDraft("Bearer $token", draftId))).agentDraft()

    override suspend fun decideAgentDraft(token: String, draft: AgentDraft, requestId: UUID, confirm: Boolean): String {
        val request = body(JSONObject().put("requestId", requestId.toString())
            .put("expectedPlanVersion", draft.habitVersion))
        val response = if (confirm) api.confirmAgentDraft("Bearer $token", draft.id, request)
        else api.rejectAgentDraft("Bearer $token", draft.id, request)
        val json = JSONObject(read(response))
        return json.optString("status", if (confirm) "Confirmed" else "Rejected")
    }

    override suspend fun listHabits(accessToken: String): List<HabitSummary> {
        val response = JSONArray(read(api.listHabits("Bearer $accessToken")))
        return (0 until response.length()).map { index ->
            val habit = response.getJSONObject(index)
            HabitSummary(habit.getString("id"), habit.getString("name"))
        }
    }

    override suspend fun archivedHabits(accessToken: String): List<HabitSummary> {
        val response = JSONArray(read(api.archivedHabits("Bearer $accessToken")))
        return (0 until response.length()).map { index ->
            val habit = response.getJSONObject(index)
            HabitSummary(habit.getString("id"), habit.getString("name"), "Archived")
        }
    }

    override suspend fun habitCapacity(accessToken: String): HabitCapacity {
        val json = JSONObject(read(api.habitCapacity("Bearer $accessToken")))
        return HabitCapacity(json.getInt("activeCount"), json.getInt("activeLimit"))
    }

    override suspend fun habitReminder(accessToken: String, id: String): HabitReminder =
        JSONObject(read(api.habitReminder("Bearer $accessToken", id))).reminder()

    override suspend fun updateHabitReminder(accessToken: String, id: String, reminder: HabitReminder): HabitReminder =
        JSONObject(read(api.updateHabitReminder("Bearer $accessToken", id, body(JSONObject()
            .put("enabled", reminder.enabled).put("time", reminder.time ?: JSONObject.NULL))))).reminder()

    override suspend fun habitDetail(accessToken: String, id: String): HabitSummary =
        JSONObject(read(api.habitDetail("Bearer $accessToken", id))).habitSummary()

    override suspend fun updateHabit(accessToken: String, id: String, name: String): HabitSummary {
        val payload = body(JSONObject().put("name", name.trim()))
        return JSONObject(read(api.updateHabit("Bearer $accessToken", id, payload))).habitSummary()
    }

    override suspend fun setHabitArchived(accessToken: String, id: String, archived: Boolean): HabitSummary =
        JSONObject(read(if (archived) api.archiveHabit("Bearer $accessToken", id)
            else api.restoreHabit("Bearer $accessToken", id))).habitSummary()

    override suspend fun deleteHabit(accessToken: String, id: String) {
        read(api.deleteHabit("Bearer $accessToken", id))
    }

    override suspend fun uploadEvidence(token: String, image: EvidenceImage): UploadedEvidence {
        require(image.bytes.isNotEmpty() && image.bytes.size <= MAX_EVIDENCE_BYTES)
        require(image.contentType in setOf("image/jpeg", "image/png"))
        val file = MultipartBody.Part.createFormData("file",
            if (image.contentType == "image/png") "evidence.png" else "evidence.jpg",
            image.bytes.toRequestBody(image.contentType.toMediaType()))
        val result = JSONObject(read(api.uploadEvidence("Bearer $token", file)))
        return UploadedEvidence(result.getString("imageId"), result.getString("expiresAt"))
    }

    override suspend fun submitReview(token: String, habitId: String, input: ReviewSubmissionInput): ReviewSubmissionReceipt {
        val request = JSONObject().put("requestId", input.requestId.toString())
            .put("reviewerMembershipIds", JSONArray(input.reviewerMembershipIds))
            .put("imageIds", JSONArray(input.imageIds)).put("note", input.note ?: JSONObject.NULL)
        val result = JSONObject(read(api.submitReview("Bearer $token", habitId, body(request))))
        return ReviewSubmissionReceipt(result.getString("id"), result.getString("status"), result.getInt("pointsAwarded"))
    }

    override suspend fun getPlan(token: String, habitId: String): CheckInPlan = JSONObject(read(api.getPlan("Bearer $token", habitId))).plan()

    override suspend fun savePlan(token: String, habitId: String, plan: CheckInPlan): CheckInPlan {
        val request = JSONObject().put("method", plan.method).put("weeklyTargetDays", if (plan.method == "review") JSONObject.NULL else plan.weeklyTargetDays ?: JSONObject.NULL)
            .put("targetCount", if (plan.method == "count") plan.targetCount ?: JSONObject.NULL else JSONObject.NULL).put("targetDurationSeconds", if (plan.method == "timed") plan.targetDurationSeconds ?: JSONObject.NULL else JSONObject.NULL)
            .put("weeklyTargetCount", if (plan.method == "review") plan.weeklyTargetCount ?: JSONObject.NULL else JSONObject.NULL)
            .put("requestId", UUID.randomUUID().toString()).put("expectedVersion", plan.version)
        return JSONObject(read(api.savePlan("Bearer $token", habitId, body(request)))).plan()
    }

    override suspend fun todayProgress(token: String): List<TodayProgress> {
        val array = JSONArray(read(api.todayProgress("Bearer $token")))
        return List(array.length()) { index ->
            val row = array.getJSONObject(index)
            TodayProgress(row.getString("habitId"), row.getInt("planVersion"), row.getInt("actualValue"),
                row.getInt("targetValue"), row.getBoolean("completed"), row.getString("checkInDate"))
        }
    }

    override suspend fun weeklyProgress(token: String, habitId: String): WeeklyProgress {
        val json = JSONObject(read(api.weeklyProgress("Bearer $token", habitId)))
        return WeeklyProgress(json.optInt("achievedDays"), if (json.isNull("targetDays")) null else json.optInt("targetDays"), json.optBoolean("targetMet"), json.optBoolean("todayAchieved"),
            json.getString("start"), json.getString("endExclusive"), if (json.isNull("planVersion")) null else json.getInt("planVersion"),
            json.nullableInt("targetCount"), json.nullableInt("achievedCount"), json.nullableString("unit"))
    }

    override suspend fun submitCheckIn(token: String, habitId: String, plan: CheckInPlan, count: Int, requestId: UUID): CheckInRecord {
        require(count == 1)
        val request = JSONObject().put("requestId", requestId.toString()).put("planVersion", plan.version)
            .put("count", 1).put("increment", true)
        return JSONObject(read(api.submitCheckIn("Bearer $token", habitId, body(request)))).checkIn()
    }

    override suspend fun startTimer(token: String, habitId: String, plan: CheckInPlan, requestId: UUID): CheckInTimer {
        val json = JSONObject(read(api.startTimer("Bearer $token", habitId, body(JSONObject()
            .put("requestId", requestId.toString()).put("planVersion", plan.version)))))
        return json.timer()
    }

    override suspend fun currentTimer(token: String, habitId: String): CheckInTimer =
        JSONObject(read(api.currentTimer("Bearer $token", habitId))).timer()

    override suspend fun changeTimer(token: String, habitId: String, timer: CheckInTimer, action: String): CheckInTimer {
        val json = JSONObject(read(api.changeTimer("Bearer $token", habitId, timer.id, body(JSONObject()
            .put("action", action).put("stateVersion", timer.stateVersion)))))
        return json.timer()
    }

    override suspend fun submitTimedCheckIn(token: String, habitId: String, plan: CheckInPlan, timer: CheckInTimer, requestId: UUID): CheckInRecord {
        val json = JSONObject(read(api.submitCheckIn("Bearer $token", habitId, body(JSONObject()
            .put("requestId", requestId.toString()).put("planVersion", plan.version).put("timerId", timer.id)))))
        return json.checkIn()
    }

    override suspend fun listCheckIns(token: String, habitId: String, page: Int): List<CheckInRecord> {
        return listCheckInsPage(token, habitId, page).items
    }

    override suspend fun listCheckInsPage(token: String, habitId: String, page: Int): CheckInHistoryPage {
        val result = JSONObject(read(api.checkIns("Bearer $token", page, 20, habitId)))
        val items = result.getJSONArray("items")
        return CheckInHistoryPage(List(items.length()) { items.getJSONObject(it).checkIn() },
            result.getInt("page"), result.getBoolean("hasMore"))
    }

    override suspend fun actionPointBalance(token: String): Long =
        JSONObject(read(api.actionPointBalance("Bearer $token"))).getLong("balance")

    override suspend fun checkInDetail(token: String, id: String): CheckInRecord =
        JSONObject(read(api.checkInDetail("Bearer $token", id))).checkIn()

    override suspend fun actionPointLedger(token: String, page: Int, pageSize: Int): ActionPointLedgerPage {
        return parseActionPointLedger(read(api.actionPointLedger("Bearer $token", page, pageSize)))
    }

    override suspend fun squads(token: String, page: Int): SquadPage {
        val result = JSONObject(read(api.squads("Bearer $token", page)))
        val items = result.getJSONArray("items")
        return SquadPage(List(items.length()) { items.getJSONObject(it).squadInfo() },
            result.getInt("page"), result.getBoolean("hasMore"))
    }

    override suspend fun raidOptions(token: String, squadId: String): List<RaidOption> {
        val result = JSONArray(read(api.raidOptions("Bearer $token", squadId)))
        return List(result.length()) { index ->
            val option = result.getJSONObject(index)
            val duration = option.getJSONObject("duration")
            val objectives = option.getJSONArray("objectives")
            val reasons = option.getJSONArray("disabledReasons")
            val difficulties = option.getJSONArray("difficulties")
            val costs = option.getJSONObject("costs")
            RaidOption(option.getString("templateId"), option.getInt("templateVersion"), option.getString("name"),
                option.getBoolean("selectable"), List(reasons.length()) { reasons.getString(it) },
                option.getInt("minimumPlayers"), List(objectives.length()) { objectives.getString(it) },
                RaidDuration(duration.getInt("minimum"), duration.getInt("maximum"), duration.getInt("step")),
                List(difficulties.length()) { difficulties.getJSONObject(it).getString("code") },
                option.getInt("minimumLevel"), RaidCosts(costs.getInt("attack"), costs.getInt("defense"),
                    costs.getInt("support"), costs.getInt("rescue"), costs.getString("unit")),
                (0 until difficulties.length()).mapNotNull { i ->
                    val d = difficulties.getJSONObject(i)
                    if (!d.has("victoryExperience")) null else d.getString("code") to RaidDifficultyStats(
                        d.getInt("bossMaxHp"), d.getInt("bossDefense"), d.getInt("hpPerExtraPlayer"),
                        d.getInt("victoryExperience"))
                }.toMap(), option.optJSONArray("challenges")?.let { values ->
                    List(values.length()) { values.getJSONObject(it).raidChallenge() }
                } ?: emptyList())
        }
    }

    override suspend fun chooseRaidParticipation(token: String, squadId: String, preparationId: String,
        version: Int, participating: Boolean) {
        read(api.chooseRaidParticipation("Bearer $token", squadId, body(JSONObject()
            .put("preparationId", preparationId).put("version", version).put("participating", participating))))
    }

    override suspend fun raidReadiness(token: String, squadId: String): RaidReadiness =
        parseRaidReadiness(read(api.raidReadiness("Bearer $token", squadId)))

    override suspend fun raidLobby(token: String, squadId: String): RaidLobby =
        parseRaidLobby(read(api.raidLobby("Bearer $token", squadId)))

    override suspend fun cancelRaidPreparation(token: String, squadId: String, preparationId: String, version: Int) {
        read(api.cancelRaidPreparation("Bearer $token", squadId, body(JSONObject()
            .put("preparationId", preparationId).put("version", version))))
    }

    override suspend fun raidRunOverview(token: String, squadId: String, runId: String): RaidRunOverview =
        parseRaidRunOverview(read(api.raidRunOverview("Bearer $token", squadId, runId)))

    override suspend fun raidBattle(token: String, squadId: String, runId: String): RaidBattleSnapshot =
        parseRaidBattle(read(api.raidRunOverview("Bearer $token", squadId, runId)))

    override suspend fun raidAction(token: String, squadId: String, runId: String, input: RaidActionInput): RaidActionReceipt =
        parseRaidAction(read(api.raidAction("Bearer $token", squadId, runId, body(JSONObject()
            .put("requestId", input.requestId).put("kind", input.kind).put("expectedVersion", input.expectedVersion)
            .put("targetMembershipId", input.targetMembershipId ?: JSONObject.NULL)))))

    override suspend fun startRaid(token: String, squadId: String, preparationId: String, version: Int): RaidStartReceipt =
        parseRaidStartReceipt(read(api.startRaid("Bearer $token", squadId, body(JSONObject()
            .put("preparationId", preparationId).put("version", version)))))

    override suspend fun raidPreparation(token: String, squadId: String): RaidPreparation? {
        return try { JSONObject(read(api.raidPreparation("Bearer $token", squadId))).raidPreparation() }
        catch (error: ApiFailure) {
            if (error.status == 404 && error.errorCode == "raid_preparation_not_found") null else throw error
        }
    }

    override suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput): RaidPreparation {
        val request = JSONObject().put("preparationId", input.preparationId ?: JSONObject.NULL)
            .put("expectedVersion", input.expectedVersion ?: JSONObject.NULL)
            .put("templateId", input.templateId).put("templateVersion", input.templateVersion)
            .put("participantMembershipIds", JSONArray(input.participantMembershipIds))
            .put("objective", input.objective).put("durationMinutes", input.durationMinutes)
            .put("difficulty", input.difficulty)
        return JSONObject(read(api.saveRaidPreparation("Bearer $token", squadId, body(request)))).raidPreparation()
    }

    override suspend fun squad(token: String, id: String): SquadInfo =
        JSONObject(read(api.squad("Bearer $token", id))).squadInfo()

    override suspend fun createSquad(token: String, name: String, description: String,
        memberLimit: Int, requestId: UUID): SquadInfo =
        JSONObject(read(api.createSquad("Bearer $token", body(JSONObject()
            .put("name", name.trim()).put("description", description.trim())
            .put("memberLimit", memberLimit)
            .put("requestId", requestId.toString()))))).squadInfo()

    override suspend fun members(token: String, id: String, page: Int): SquadMembersPage {
        val result = JSONObject(read(api.squadMembers("Bearer $token", id, page)))
        val items = result.getJSONArray("items")
        return SquadMembersPage(List(items.length()) { index ->
            val member = items.getJSONObject(index)
            SquadMember(member.getString("membershipId"), member.getString("role"),
                member.optString("nickname").takeUnless { member.isNull("nickname") },
                member.optString("avatar").takeUnless { member.isNull("avatar") },
                member.getBoolean("isMe"), member.optJSONObject("avatarFrame")?.optString("resource") ?: "frame_default",
                member.optString("reviewerRef").takeUnless { member.isNull("reviewerRef") || it.isBlank() })
        }, result.getInt("page"), result.getBoolean("hasMore"))
    }

    override suspend fun currentInvitation(token: String, id: String): SquadInvitation =
        JSONObject(read(api.currentInvitation("Bearer $token", id))).invitation()

    override suspend fun createInvitation(token: String, id: String, requestId: UUID): SquadInvitation =
        JSONObject(read(api.createInvitation("Bearer $token", id,
            body(JSONObject().put("requestId", requestId.toString()))))).invitation()

    override suspend fun revokeInvitation(token: String, id: String, invitationId: String): SquadInvitation =
        JSONObject(read(api.revokeInvitation("Bearer $token", id, invitationId))).invitation()

    override suspend fun previewInvitation(token: String, code: String): SquadInvitationPreview {
        val json = JSONObject(read(api.previewInvitation("Bearer $token", body(JSONObject().put("code", code.trim())))))
        return SquadInvitationPreview(json.getString("squadId"), json.getString("name"),
            json.getString("description"), json.getInt("memberCount"),
            json.getInt("memberLimit"), json.getString("expiresAtUtc"),
            if (json.isNull("leaderNickname")) null else json.getString("leaderNickname"))
    }

    override suspend fun joinSquad(token: String, code: String, requestId: UUID): String =
        JSONObject(read(api.joinSquad("Bearer $token", body(JSONObject()
            .put("code", code.trim()).put("requestId", requestId.toString()))))).getString("squadId")

    override suspend fun updateSquad(token: String, changes: SquadInfo) {
        val update = JSONObject().put("name", changes.name.trim()).put("description", changes.description.trim())
            .put("memberLimit", changes.memberLimit)
            .put("expectedVersion", changes.version)
        read(api.updateSquad("Bearer $token", changes.id, body(update)))
    }

    override suspend fun disbandSquad(token: String, id: String, expectedVersion: Int) {
        val decision = JSONObject().put("confirmed", true).put("expectedVersion", expectedVersion)
        read(api.disbandSquad("Bearer $token", id, body(decision)))
    }

    override suspend fun leaveSquad(token: String, id: String, membershipId: String) {
        read(api.leaveSquad("Bearer $token", id, body(JSONObject().put("membershipId", membershipId))))
    }

    override suspend fun removeSquadMember(token: String, id: String, membershipId: String) {
        read(api.removeSquadMember("Bearer $token", id, body(JSONObject().put("membershipId", membershipId))))
    }

    override suspend fun transferSquadLeadership(token: String, id: String, membershipId: String) {
        read(api.transferSquadLeadership("Bearer $token", id, body(JSONObject().put("membershipId", membershipId))))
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

private fun JSONObject.plan() = CheckInPlan(getString("habitId"), getInt("version"), getString("method"), if (isNull("weeklyTargetDays")) null else optInt("weeklyTargetDays"), if (isNull("targetCount")) null else optInt("targetCount"), if (isNull("targetDurationSeconds")) null else optInt("targetDurationSeconds"), if (isNull("unit")) null else optString("unit"), nullableInt("weeklyTargetCount"))
private fun JSONObject.habitSummary() = HabitSummary(getString("id"), getString("name"),
    optString("status", "Active"),
    optJSONObject("currentPlan")?.let { PlanReference(it.getString("id"), it.getInt("version")) })
private fun JSONObject.nullableString(key: String): String? = if (isNull(key)) null else getString(key)
private fun JSONObject.reminder() = HabitReminder(getBoolean("enabled"), if (isNull("time")) null else getString("time"))

private fun JSONObject.nullableInt(key: String): Int? = if (isNull(key)) null else getInt(key)

private fun JSONObject.raidChallenge() = RaidChallenge(getInt("version"), getString("difficulty"),
    getInt("nightDamage"), getInt("experiencePercent"))

private fun JSONObject.raidPreparation(): RaidPreparation {
    val members = getJSONArray("members")
    return RaidPreparation(getString("preparationId"), getInt("version"), getString("templateId"),
        getInt("templateVersion"), getString("objective"), getInt("durationMinutes"),
        getString("difficulty"), getInt("readyCount"), List(members.length()) { index ->
            val member = members.getJSONObject(index)
            RaidPreparationMember(member.getString("membershipId"),
                if (member.isNull("participating")) null else member.getBoolean("participating"))
        }, optJSONObject("challenge")?.raidChallenge())
}
private fun JSONObject.invitation() = SquadInvitation(getString("id"),
    if (isNull("code")) null else optString("code"), getString("status"),
    if (isNull("expiresAtUtc")) null else optString("expiresAtUtc"))
internal fun JSONObject.checkIn(): CheckInRecord {
    val value = optJSONObject("checkIn") ?: this
    val historicalPlan = optJSONObject("plan")
    return CheckInRecord(value.getString("id"), value.getString("habitId"), value.optString("status", "Valid"),
        if (value.isNull("actualValue")) null else value.optInt("actualValue"), value.optInt("pointsAwarded"),
        value.optLong("actionPointBalance"), value.optString("checkInDate").ifBlank { null },
        historicalPlan?.let { plan -> CheckInPlanSnapshot(plan.getInt("version"), plan.getString("method"),
            if (plan.isNull("weeklyTargetDays")) null else plan.optInt("weeklyTargetDays"),
            if (plan.isNull("targetCount")) null else plan.optInt("targetCount"),
            if (plan.isNull("targetDurationSeconds")) null else plan.optInt("targetDurationSeconds"),
            if (plan.isNull("unit")) null else plan.optString("unit")) })
}

private fun JSONObject.timer() = CheckInTimer(
    getString("id"), getString("habitId"), getInt("planVersion"), getString("status"),
    getInt("stateVersion"), optInt("elapsedSeconds"), if (isNull("expiresAtUtc")) null else optString("expiresAtUtc")
)

private fun JSONObject.agentDraft(): AgentDraft = AgentDraft(
        id = getString("id"), habitId = getString("habitId"), habitVersion = getInt("habitVersion"),
        status = getString("status"), recommendation = getJSONObject("recommendation").agentRecommendation())

private fun JSONObject.agentRecommendation(): AgentRecommendation =
    let { recommendation -> AgentRecommendation(
            method = recommendation.getString("method"),
            weeklyTargetDays = recommendation.nullableInt("weeklyTargetDays"),
            weeklyTargetCount = recommendation.nullableInt("weeklyTargetCount"),
            targetCount = if (recommendation.isNull("targetCount")) null else recommendation.optInt("targetCount"),
            targetDurationSeconds = if (recommendation.isNull("targetDurationSeconds")) null else recommendation.optInt("targetDurationSeconds"),
            unit = if (recommendation.isNull("unit")) null else recommendation.optString("unit"),
            completionCriteria = recommendation.getString("completionCriteria"),
            evidenceRequirements = recommendation.getString("evidenceRequirements"),
            reminderRecommendation = recommendation.getString("reminderRecommendation"),
            riskNotice = recommendation.getString("riskNotice"),
            rationale = recommendation.getString("rationale")
        ) }

internal fun parseProfileShowcase(raw: String): ProfileShowcase {
    val account = JSONObject(raw)
    fun item(json: JSONObject) = DisplayItem(json.getString("name"), json.getString("resource"))
    val medals = account.optJSONArray("medals")
    return ProfileShowcase(
        email = account.getString("email"),
        nickname = if (account.isNull("nickname")) null else account.getString("nickname"),
        avatar = if (account.isNull("avatar")) null else account.getString("avatar"),
        timeZone = BEIJING_ZONE_ID,
        level = account.getInt("level"),
        experience = account.getLong("experience"),
        experienceInLevel = account.getLong("experienceInLevel"),
        experienceRequiredForLevelUp = account.nullableLong("experienceRequiredForLevelUp"),
        experienceRemainingForLevelUp = account.nullableLong("experienceRemainingForLevelUp"),
        isMaxLevel = account.getBoolean("isMaxLevel"),
        frame = account.optJSONObject("avatarFrame")?.let(::item) ?: DisplayItem("基础头像框", "frame_default"),
        medals = medals?.let { array -> List(array.length()) { item(array.getJSONObject(it)) } }.orEmpty()
    )
}

internal fun parseActionPointLedger(raw: String): ActionPointLedgerPage {
    val json = JSONObject(raw)
    val items = json.getJSONArray("items")
    return ActionPointLedgerPage(List(items.length()) { index ->
        val row = items.getJSONObject(index)
        ActionPointEntry(row.getString("id"), row.nullableString("checkInId"), row.getString("direction"),
            row.getLong("amount"), row.getString("reason"), row.getString("postedAtUtc"), row.getInt("ruleVersion"),
            row.nullableString("raidRunId"), row.nullableString("raidActionId"))
    }, json.getInt("page"), json.getInt("pageSize"), json.getInt("totalCount"), json.getBoolean("hasMore"))
}


private fun JSONObject.nullableLong(key: String): Long? = if (isNull(key)) null else getLong(key)

internal fun parseRaidReadiness(raw: String): RaidReadiness {
    val json = JSONObject(raw)
    val blockers = json.getJSONArray("blockers")
    val preview = json.optJSONObject("preview")?.let { value ->
        val characters = value.getJSONArray("characters")
        RaidPreview(value.getInt("bossMaxHp"), value.getInt("bossDefense"),
            List(characters.length()) { index ->
                val c = characters.getJSONObject(index)
                RaidCharacter(c.getString("membershipId"), c.getInt("level"), c.getInt("maxHp"),
                    c.getInt("attack"), c.getInt("defense"))
            }, value.nullableString("nextMidnight"), value.optJSONObject("myRisk")?.let {
                RaidRisk(it.getInt("missedHabits"), it.getInt("nightDamage"), it.getInt("shield"))
            }, value.nullableString("endsAt"))
    }
    return RaidReadiness(json.getJSONObject("preparation").raidPreparation(), json.getBoolean("canStart"),
        List(blockers.length()) { blockers.getString(it) }, json.getBoolean("canConfigure"),
        json.getBoolean("canChoose"), json.nullableString("runId"), preview,
        json.optJSONObject("canAfford")?.let { RaidAffordability(it.getBoolean("attack"),
            it.getBoolean("defense"), it.getBoolean("support"), it.getBoolean("rescue")) })
}

internal fun parseRaidStartReceipt(raw: String): RaidStartReceipt {
    val json = JSONObject(raw)
    return RaidStartReceipt(json.getString("runId"), json.getString("preparationId"), json.getInt("version"))
}

internal fun parseRaidLobby(raw: String): RaidLobby {
    val json = JSONObject(raw)
    return RaidLobby(json.getString("phase"), json.nullableString("preparationId"),
        if (json.isNull("version")) null else json.getInt("version"), json.nullableString("runId"),
        json.getBoolean("canCreate"), json.getBoolean("canConfigure"), json.getBoolean("canChoose"),
        json.getBoolean("canStart"), json.getBoolean("canCancel"))
}

internal fun parseRaidRunOverview(raw: String): RaidRunOverview {
    val json = JSONObject(raw)
    val boss = json.getJSONObject("boss")
    return RaidRunOverview(json.getString("runId"), json.getString("phase"), json.getString("endsAt"),
        json.nullableString("endReason"), boss.getString("name"), boss.getInt("currentHp"), boss.getInt("maxHp"))
}
