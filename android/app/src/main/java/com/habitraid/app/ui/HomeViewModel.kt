package com.habitraid.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.AuthRepository
import com.habitraid.app.data.AuthSession
import com.habitraid.app.data.ProfileShowcase
import com.habitraid.app.data.SquadInfo
import com.habitraid.app.data.SquadPage
import com.habitraid.app.data.SquadRepository
import com.habitraid.app.data.ServerRepository
import com.habitraid.app.data.HabitRepository
import com.habitraid.app.data.HabitSummary
import com.habitraid.app.data.AccountDeletionStatus
import com.habitraid.app.data.HabitPlanRepository
import com.habitraid.app.data.CheckInPlan
import com.habitraid.app.data.WeeklyProgress
import com.habitraid.app.data.CheckInRecord
import com.habitraid.app.data.SessionStore
import com.habitraid.app.data.EmptySessionStore
import com.habitraid.app.data.StoredSession
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException

data class SquadPanelState(
    val open: Boolean = false,
    val busy: Boolean = false,
    val page: SquadPage = SquadPage(),
    val message: String? = null,
    val confirmId: String? = null
)

data class AccountState(
    val busy: Boolean = false,
    val restoring: Boolean = false,
    val email: String? = null,
    val message: String? = null,
    val registrationSucceeded: Boolean = false,
    val codeSentTo: String? = null,
    val codeSentAtMillis: Long = 0,
    val deletionStatus: AccountDeletionStatus? = null,
    val showcase: ProfileShowcase? = null
)

data class HabitFormState(
    val name: String = "",
    val previewName: String? = null,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val message: String? = null
)

data class HabitListState(
    val items: List<HabitSummary> = emptyList(),
    val loading: Boolean = false,
    val message: String? = null
)

data class HabitDetailState(val habit: HabitSummary? = null, val plan: CheckInPlan? = null, val progress: WeeklyProgress? = null, val history: List<CheckInRecord> = emptyList(), val busy: Boolean = false, val message: String? = null)

class HomeViewModel(
    private val repository: AuthRepository = ServerRepository(),
    private val testScope: CoroutineScope? = null,
    private val habits: HabitRepository = ServerRepository(),
    private val sessionStore: SessionStore = EmptySessionStore,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val squadRepository: SquadRepository = repository as? SquadRepository ?: ServerRepository(),
    private val planRepository: HabitPlanRepository = repository as? HabitPlanRepository ?: ServerRepository()
) : ViewModel() {
    private val mutableState = MutableStateFlow(AccountState())
    val state = mutableState.asStateFlow()
    private val mutableHabitForm = MutableStateFlow(HabitFormState())
    val habitForm = mutableHabitForm.asStateFlow()
    private val mutableHabitList = MutableStateFlow(HabitListState())
    val habitList = mutableHabitList.asStateFlow()
    private val mutableHabitDetail = MutableStateFlow(HabitDetailState())
    val habitDetail = mutableHabitDetail.asStateFlow()
    private val mutableSquadPanel = MutableStateFlow(SquadPanelState())
    val squadPanel = mutableSquadPanel.asStateFlow()
    private var listRequestVersion = 0
    private var habitRequestId: UUID? = null
    private var sessionToken: String? = null
    private var activeSession: AuthSession? = null
    private var sessionEpoch = 0L
    private var logoutInProgress = false
    private val refreshMutex = Mutex()

    fun restoreSession() {
        if (mutableState.value.busy || mutableState.value.restoring || sessionToken != null) return
        mutableState.value = AccountState(restoring = true)
        (testScope ?: viewModelScope).launch {
            val saved = runCatching { sessionStore.read() }.getOrNull()
            if (saved == null) {
                mutableState.value = AccountState()
                return@launch
            }
            if (saved.session.sessionExpiresAtMillis <= nowMillis()) {
                sessionStore.clear()
                mutableState.value = AccountState()
                return@launch
            }
            try {
                var active = saved.session
                if (active.accessExpiresAtMillis <= nowMillis() + 30_000) {
                    active = refreshSaved(saved)
                } else {
                    try {
                        repository.currentAccount(active.accessToken)
                    } catch (error: ApiFailure) {
                        if (error.status != 401) throw error
                        active = refreshSaved(saved)
                    }
                }
                setActiveSession(active, newEpoch = true)
                listRequestVersion++
                mutableHabitList.value = HabitListState()
                mutableState.value = AccountState(email = active.email)
            } catch (error: ApiFailure) {
                if (error.status == 401) {
                    sessionStore.clear()
                    mutableState.value = AccountState()
                } else mutableState.value = AccountState(message = "恢复登录失败，请重试")
            } catch (_: IOException) {
                mutableState.value = AccountState(message = "网络不可用，请重试恢复登录")
            } catch (_: JSONException) {
                sessionStore.clear()
                mutableState.value = AccountState()
            } catch (_: IllegalArgumentException) {
                sessionStore.clear()
                mutableState.value = AccountState()
            } catch (_: IllegalStateException) {
                mutableState.value = AccountState(message = "恢复登录失败，请重试")
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                runCatching { sessionStore.clear() }
                mutableState.value = AccountState()
            }
        }
    }

    private suspend fun refreshSaved(saved: StoredSession): AuthSession {
        val requestId = saved.pendingRefreshId?.let(UUID::fromString) ?: UUID.randomUUID()
        sessionStore.write(saved.copy(pendingRefreshId = requestId.toString()))
        val refreshed = repository.refresh(saved.session.email, saved.session.refreshToken, requestId)
        sessionStore.write(StoredSession(refreshed))
        return refreshed
    }

    /**
     * Runs a protected request through one refresh gate. Every caller that
     * observes the same expired token waits for the same refresh and then
     * retries its original request exactly once with the rotated token.
     */
    private suspend fun <T> authenticated(
        retryOnUnauthorized: Boolean = true,
        operation: suspend (String) -> T
    ): T {
        val epoch = sessionEpoch
        val initial = ensureFreshSession()
        if (epoch != sessionEpoch) throw ApiFailure(401)
        return try {
            operation(initial.accessToken)
        } catch (error: ApiFailure) {
            if (error.status != 401 || !retryOnUnauthorized || epoch != sessionEpoch) throw error
            val refreshed = refreshAfterUnauthorized(initial.accessToken)
            if (epoch != sessionEpoch) throw error
            operation(refreshed.accessToken)
        }
    }

    private suspend fun ensureFreshSession(): AuthSession {
        if (logoutInProgress) throw ApiFailure(401)
        val current = activeSession ?: throw ApiFailure(401)
        if (current.accessExpiresAtMillis > nowMillis() + 30_000) return current
        return refreshAfterUnauthorized(current.accessToken)
    }

    private suspend fun refreshAfterUnauthorized(failedAccessToken: String): AuthSession =
        refreshMutex.withLock {
            if (logoutInProgress) throw ApiFailure(401)
            val current = activeSession ?: throw ApiFailure(401)
            // Another request may have completed the rotation while we waited.
            if (current.accessToken != failedAccessToken &&
                current.accessExpiresAtMillis > nowMillis() + 30_000) return@withLock current

            val saved = sessionStore.read() ?: StoredSession(current)
            val requestId = saved.pendingRefreshId?.let(UUID::fromString) ?: UUID.randomUUID()
            sessionStore.write(saved.copy(pendingRefreshId = requestId.toString()))
            val refreshEpoch = sessionEpoch
            val refreshed = try {
                repository.refresh(current.email, current.refreshToken, requestId)
            } catch (_: UnsupportedOperationException) {
                throw ApiFailure(401)
            }
            // Logout invalidates the request while the refresh was in flight.
            if (logoutInProgress || refreshEpoch != sessionEpoch) throw ApiFailure(401)
            sessionStore.write(StoredSession(refreshed))
            setActiveSession(refreshed)
            refreshed
        }

    private fun setActiveSession(session: AuthSession, newEpoch: Boolean = false) {
        if (newEpoch) {
            sessionEpoch++
            mutableSquadPanel.value = SquadPanelState()
        }
        activeSession = session
        sessionToken = session.accessToken
    }

    fun refreshHabits() {
        if (sessionToken == null) return
        val epoch = sessionEpoch
        val version = ++listRequestVersion
        mutableHabitList.value = mutableHabitList.value.copy(loading = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val items = authenticated { refreshedToken -> habits.listHabits(refreshedToken) }
                if (sessionEpoch == epoch && sessionToken != null && listRequestVersion == version)
                    mutableHabitList.value = HabitListState(items = items)
            } catch (error: ApiFailure) {
                if (sessionEpoch == epoch && sessionToken != null && listRequestVersion == version) {
                    if (error.status == 401) clearSession("登录已失效，请重新登录")
                    else mutableHabitList.value = mutableHabitList.value.copy(
                        loading = false, message = "习惯加载失败，请重试"
                    )
                }
            } catch (_: IOException) {
                if (sessionEpoch == epoch && sessionToken != null && listRequestVersion == version)
                    mutableHabitList.value = mutableHabitList.value.copy(loading = false, message = "无法连接服务，请重试")
            } catch (_: JSONException) {
                if (sessionEpoch == epoch && sessionToken != null && listRequestVersion == version)
                    mutableHabitList.value = mutableHabitList.value.copy(loading = false, message = "习惯数据无效")
            }
        }
    }

    fun updateHabitName(name: String) {
        if (mutableHabitForm.value.saving) return
        habitRequestId = null
        mutableHabitForm.value = HabitFormState(name = name)
    }

    fun previewHabit() {
        val current = mutableHabitForm.value
        if (!current.saving && HabitNameRules.isValid(current.name))
            mutableHabitForm.value = current.copy(previewName = HabitNameRules.normalize(current.name), message = null)
    }

    fun clearHabitForm() {
        habitRequestId = null
        mutableHabitForm.value = HabitFormState()
    }

    fun openHabit(habit: HabitSummary) {
        if (sessionToken == null || mutableHabitDetail.value.busy) return
        mutableHabitDetail.value = HabitDetailState(habit = habit, busy = true)
        (testScope ?: viewModelScope).launch {
            try {
                val plan = authenticated { planRepository.getPlan(it, habit.id) }
                val progress = authenticated { planRepository.weeklyProgress(it, habit.id) }
                mutableHabitDetail.value = HabitDetailState(habit, plan, progress)
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableHabitDetail.value = HabitDetailState(habit = habit, message = "读取习惯方案失败，请重试")
            } catch (_: IOException) { mutableHabitDetail.value = HabitDetailState(habit = habit, message = "无法连接服务，请重试") }
        }
    }

    fun closeHabit() { if (!mutableHabitDetail.value.busy) mutableHabitDetail.value = HabitDetailState() }

    fun savePlan(method: String, weeklyDays: Int?, count: Int?, durationSeconds: Int?, unit: String?) {
        val detail = mutableHabitDetail.value; val plan = detail.plan ?: return
        if (detail.busy || sessionToken == null) return
        mutableHabitDetail.value = detail.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val saved = authenticated { planRepository.savePlan(it, plan.habitId, plan.copy(method = method, weeklyTargetDays = weeklyDays, targetCount = count, targetDurationSeconds = durationSeconds, unit = unit)) }
                mutableHabitDetail.value = detail.copy(plan = saved, busy = false, message = "方案已保存")
            } catch (_: Exception) { mutableHabitDetail.value = detail.copy(busy = false, message = "方案保存失败，请检查输入") }
        }
    }

    fun submitCheckIn(count: Int) {
        val detail = mutableHabitDetail.value; val plan = detail.plan ?: return
        if (detail.busy || sessionToken == null || count < 1) return
        mutableHabitDetail.value = detail.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val result = authenticated { planRepository.submitCheckIn(it, plan.habitId, plan, count) }
                val progress = authenticated { planRepository.weeklyProgress(it, plan.habitId) }
                mutableHabitDetail.value = detail.copy(progress = progress, history = listOf(result) + detail.history, busy = false, message = "打卡成功，获得 ${result.pointsAwarded} 点")
            } catch (_: Exception) { mutableHabitDetail.value = detail.copy(busy = false, message = "打卡失败，请重试") }
        }
    }

    fun loadHistory() {
        if (sessionToken == null || mutableHabitDetail.value.busy) return
        val detail = mutableHabitDetail.value
        mutableHabitDetail.value = detail.copy(busy = true)
        (testScope ?: viewModelScope).launch {
            try { mutableHabitDetail.value = mutableHabitDetail.value.copy(history = authenticated { planRepository.listCheckIns(it) }, busy = false) }
            catch (_: Exception) { mutableHabitDetail.value = mutableHabitDetail.value.copy(busy = false, message = "历史加载失败，请重试") }
        }
    }

    fun withdrawCheckIn(record: CheckInRecord) {
        if (sessionToken == null || mutableHabitDetail.value.busy) return
        mutableHabitDetail.value = mutableHabitDetail.value.copy(busy = true)
        (testScope ?: viewModelScope).launch {
            try { val updated = authenticated { planRepository.withdrawCheckIn(it, record.id) }; mutableHabitDetail.value = mutableHabitDetail.value.copy(history = mutableHabitDetail.value.history.map { if (it.id == updated.id) updated else it }, busy = false, message = "已撤回打卡") }
            catch (_: Exception) { mutableHabitDetail.value = mutableHabitDetail.value.copy(busy = false, message = "撤回失败，请重试") }
        }
    }

    fun saveHabit() {
        val current = mutableHabitForm.value
        if (sessionToken == null) return
        val epoch = sessionEpoch
        val name = current.previewName ?: return
        if (current.saving || current.saved || !HabitNameRules.isValid(name)) return
        val requestId = habitRequestId ?: UUID.randomUUID().also { habitRequestId = it }
        mutableHabitForm.value = current.copy(saving = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                authenticated { refreshedToken -> habits.createHabit(refreshedToken, name, requestId) }
                if (habitRequestId == requestId && sessionEpoch == epoch && sessionToken != null) {
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, saved = true)
                    mutableState.value = mutableState.value.copy(message = "习惯已保存")
                }
            } catch (error: ApiFailure) {
                if (habitRequestId == requestId && sessionEpoch == epoch && sessionToken != null) {
                    if (error.status == 401) clearSession("登录已失效，请重新登录")
                    else mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, message = when (error.status) {
                        400 -> "习惯名称无效，请修改后重试"
                        409 -> "保存请求冲突，请修改名称后重试"
                        else -> "保存失败，请重试"
                    })
                }
            } catch (_: IOException) {
                if (habitRequestId == requestId && sessionEpoch == epoch && sessionToken != null)
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, message = "无法连接服务，请重试")
            }
        }
    }

    fun sendRegistrationCode(email: String) = runRequest {
        repository.sendRegistrationCode(email)
        AccountState(
            message = "验证码已发送",
            codeSentTo = email.trim(),
            codeSentAtMillis = System.nanoTime() / 1_000_000
        )
    }

    fun register(email: String, password: String, code: String) = runRequest {
        repository.register(email, password, code)
        AccountState(message = "注册成功，请登录", registrationSucceeded = true)
    }

    fun requestPasswordReset(email: String) = runRequest {
        repository.requestPasswordReset(email)
        AccountState(message = "如果邮箱已注册，重置链接已发送，请查收邮件")
    }

    fun resetPassword(token: String, newPassword: String) = runRequest {
        repository.resetPassword(token.trim(), newPassword)
        AccountState(message = "密码已重置，请使用新密码登录", registrationSucceeded = true)
    }

    fun loadDeletionStatus() {
        if (sessionToken == null || mutableState.value.busy) return
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val status = authenticated { token -> repository.accountDeletionStatus(token) }
                mutableState.value = mutableState.value.copy(busy = false, deletionStatus = status)
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableState.value = mutableState.value.copy(busy = false, message = deletionMessage(error))
            } catch (_: IOException) {
                mutableState.value = mutableState.value.copy(busy = false, message = "无法连接服务，请重试")
            }
        }
    }

    fun requestAccountDeletion(password: String) = updateDeletion { token ->
        repository.requestAccountDeletion(token, password)
    }

    fun cancelAccountDeletion(password: String) = updateDeletion { token ->
        repository.cancelAccountDeletion(token, password)
    }

    private fun updateDeletion(action: suspend (String) -> AccountDeletionStatus) {
        if (sessionToken == null || mutableState.value.busy) return
        val epoch = sessionEpoch
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val status = authenticated(retryOnUnauthorized = false, operation = action)
                if (epoch == sessionEpoch && sessionToken != null)
                    mutableState.value = mutableState.value.copy(busy = false, deletionStatus = status)
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableState.value = mutableState.value.copy(busy = false, message = deletionMessage(error))
            } catch (_: IOException) {
                mutableState.value = mutableState.value.copy(busy = false, message = "无法连接服务，请重试")
            }
        }
    }

    private fun deletionMessage(error: ApiFailure): String = when (error.status) {
        401 -> "密码错误或登录已失效"
        409 -> "当前账号状态不允许此操作"
        429 -> "操作过于频繁，请稍后重试"
        else -> "账号操作失败，请重试"
    }

    fun login(email: String, password: String) = runRequest {
        val session = repository.login(email, password)
        val stored = runCatching { sessionStore.write(StoredSession(session)) }.isSuccess
        listRequestVersion++
        mutableHabitList.value = HabitListState()
        setActiveSession(session, newEpoch = true)
        AccountState(email = session.email,
            message = if (stored) null else "登录成功，但本机无法保存登录状态")
    }

    private fun runRequest(action: suspend () -> AccountState) {
        if (mutableState.value.busy) return
        val previous = mutableState.value
        mutableState.value = previous.copy(busy = true, registrationSucceeded = false, message = null)
        (testScope ?: viewModelScope).launch {
            mutableState.value = try {
                action()
            } catch (error: ApiFailure) {
                previous.copy(busy = false, registrationSucceeded = false, message = when (error.status) {
                    400 -> when (error.errorCode) {
                        "invalid_registration_code" -> "验证码无效或已过期"
                        "invalid_email" -> "请输入有效邮箱"
                        else -> "请输入有效邮箱和 8 至 128 位含字母与数字的密码"
                    }
                    401 -> "邮箱或密码错误，请修改后重试"
                    409 -> "该邮箱已注册"
                    429 -> "尝试过于频繁，请稍后重试"
                    503 -> "服务暂时不可用，请稍后重试"
                    else -> "服务暂时不可用"
                })
            } catch (_: IOException) {
                previous.copy(busy = false, registrationSucceeded = false, message = "无法连接服务，请检查本机容器")
            } catch (_: JSONException) {
                previous.copy(busy = false, registrationSucceeded = false, message = "服务返回了无效数据")
            }
        }
    }

    fun signOut() {
        val token = sessionToken ?: return
        if (mutableState.value.busy) return
        logoutInProgress = true
        sessionEpoch++
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                repository.logout(token)
                if (sessionToken != null) clearSession("已退出登录")
            } catch (error: ApiFailure) {
                if (sessionToken != null) {
                    if (error.status == 401) clearSession("已退出登录")
                    else {
                        logoutInProgress = false
                        sessionEpoch++
                        mutableState.value = mutableState.value.copy(busy = false, message = "退出未完成，请重试")
                    }
                }
            } catch (_: IOException) {
                if (sessionToken != null) {
                    logoutInProgress = false
                    sessionEpoch++
                    mutableState.value = mutableState.value.copy(busy = false, message = "无法确认退出，请检查网络后重试")
                }
            }
        }
    }

    private fun clearSession(message: String? = null) {
        mutableSquadPanel.value = SquadPanelState()
        sessionToken = null
        activeSession = null
        logoutInProgress = false
        sessionEpoch++
        runCatching { sessionStore.clear() }
        listRequestVersion++
        mutableHabitList.value = HabitListState()
        clearHabitForm()
        mutableState.value = AccountState(message = message)
    }

    fun closeSquads() {
        if (!mutableSquadPanel.value.busy) mutableSquadPanel.value = SquadPanelState()
    }

    fun loadSquads(page: Int = 1) = squadAction {
        SquadPanelState(open = true, page = authenticated { squadRepository.squads(it, page) })
    }

    fun saveSquad(changes: SquadInfo) {
        val current = mutableSquadPanel.value.page
        val original = current.items.find { it.id == changes.id } ?: return
        if (!original.canEdit || original.version != changes.version || !changes.validSettings()) return
        val epoch = sessionEpoch
        squadAction {
            authenticated { squadRepository.updateSquad(it, changes) }
            if (sessionEpoch != epoch) throw ApiFailure(401)
            val saved = authenticated { squadRepository.squad(it, changes.id) }
            val items = current.items.map { if (it.id == saved.id) saved else it }
            SquadPanelState(open = true, page = current.copy(items = items), message = "已保存并刷新小队资料")
        }
    }

    fun askDisband(id: String?) {
        val panel = mutableSquadPanel.value
        if (!panel.busy && (id == null || panel.page.items.any { it.id == id && it.canDisband }))
            mutableSquadPanel.value = panel.copy(confirmId = id)
    }

    fun confirmDisband() {
        val panel = mutableSquadPanel.value
        val team = panel.page.items.find { it.id == panel.confirmId && it.canDisband } ?: return
        val epoch = sessionEpoch
        squadAction {
            authenticated { squadRepository.disbandSquad(it, team.id, team.version) }
            if (epoch != sessionEpoch) return@squadAction SquadPanelState()

            // Removing a row shifts the next page. Retry only the read if the token expires.
            val updated = try {
                authenticated { token ->
                    val page = squadRepository.squads(token, panel.page.page)
                    if (page.items.isEmpty() && page.page > 1 && epoch == sessionEpoch)
                        squadRepository.squads(token, page.page - 1)
                    else page
                }
            } catch (error: ApiFailure) {
                if (error.status == 401) throw error
                null
            } catch (_: IOException) {
                null
            } catch (_: JSONException) {
                null
            }
            val message = "已解散「${team.name}」"
            if (updated == null)
                SquadPanelState(open = true, message = "$message，列表加载失败，请刷新")
            else SquadPanelState(open = true, page = updated, message = message)
        }
    }

    private fun squadAction(action: suspend () -> SquadPanelState) {
        val previous = mutableSquadPanel.value
        if (previous.busy || sessionToken == null || logoutInProgress) return
        val epoch = sessionEpoch
        val panel = previous.copy(open = true, confirmId = null, message = null)
        mutableSquadPanel.value = panel.copy(busy = true)
        (testScope ?: viewModelScope).launch {
            val next = try {
                action()
            } catch (error: ApiFailure) {
                if (epoch != sessionEpoch) return@launch
                if (error.status == 401) {
                    clearSession("登录已失效，请重新登录")
                    return@launch
                }
                when {
                    error.status == 403 || error.status == 404 ->
                        SquadPanelState(open = true, message = "权限或小队状态已变化，请刷新")
                    error.errorCode == "below_member_count" -> panel.copy(message = "上限低于现有人数，请刷新后调整")
                    error.status == 409 -> panel.copy(message = "资料已变更，请刷新后重新核对")
                    else -> panel.copy(message = "小队操作失败，请刷新后重试")
                }
            } catch (_: IOException) {
                panel.copy(message = "网络异常，请刷新核对小队状态")
            } catch (_: JSONException) {
                panel.copy(message = "小队资料格式异常，请刷新")
            }
            if (sessionEpoch == epoch && sessionToken != null) mutableSquadPanel.value = next
        }
    }

    fun refreshProfile() {
        if (sessionToken == null) return
        val epoch = sessionEpoch
        if (mutableState.value.busy) return
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val profile = authenticated { refreshedToken -> repository.profileShowcase(refreshedToken) }
                if (sessionEpoch == epoch && sessionToken != null)
                    mutableState.value = mutableState.value.copy(busy = false, email = profile.email, showcase = profile)
            } catch (error: ApiFailure) {
                if (sessionEpoch == epoch && sessionToken != null) {
                    if (error.status == 401) {
                        clearSession("登录已失效，请重新登录")
                    } else mutableState.value = mutableState.value.copy(busy = false, message = "读取资料失败，请重试")
                }
            } catch (_: IOException) {
                if (sessionEpoch == epoch && sessionToken != null)
                    mutableState.value = mutableState.value.copy(busy = false, message = "无法连接服务，请重试")
            } catch (_: JSONException) {
                if (sessionEpoch == epoch && sessionToken != null)
                    mutableState.value = mutableState.value.copy(busy = false, message = "服务返回了无效数据")
            }
        }
    }

    fun updateProfile(nickname: String, avatar: String, timeZone: String) {
        if (sessionToken == null || mutableState.value.busy) return
        val epoch = sessionEpoch
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                authenticated { token -> repository.updateProfile(token, nickname.trim().ifBlank { null }, avatar.trim().ifBlank { null }, timeZone.trim()) }
                val profile = authenticated { token -> repository.profileShowcase(token) }
                if (epoch == sessionEpoch && sessionToken != null)
                    mutableState.value = mutableState.value.copy(busy = false, showcase = profile, message = "资料已保存")
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableState.value = mutableState.value.copy(busy = false, message = when (error.errorCode) {
                    "nickname_taken" -> "昵称已被使用"
                    "invalid_nickname" -> "昵称须为 2–20 个字符"
                    "invalid_avatar" -> "头像资源格式无效"
                    "invalid_time_zone" -> "时区格式无效"
                    else -> "资料保存失败，请重试"
                })
            } catch (_: IOException) {
                mutableState.value = mutableState.value.copy(busy = false, message = "无法连接服务，请重试")
            }
        }
    }

    fun clearMessage() {
        if (!mutableState.value.busy) {
            mutableState.value = mutableState.value.copy(message = null, registrationSucceeded = false)
        }
    }
}
