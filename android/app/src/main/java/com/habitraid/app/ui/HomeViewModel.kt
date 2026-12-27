package com.habitraid.app.ui

import com.habitraid.app.data.RecordsRepository
import com.habitraid.app.data.RecordCategory
import com.habitraid.app.data.AccountRecord
import com.habitraid.app.data.RaidEvent
import com.habitraid.app.data.TodayProgress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.AgentSettings
import com.habitraid.app.data.AGENT_SETUP_HINT
import com.habitraid.app.data.AuthRepository
import com.habitraid.app.data.AuthSession
import com.habitraid.app.data.ProfileShowcase
import com.habitraid.app.data.ActionPointListItem
import com.habitraid.app.data.toListItem
import com.habitraid.app.data.RaidReadiness
import com.habitraid.app.data.RaidBattleRepository
import com.habitraid.app.data.RaidLiveTransport
import com.habitraid.app.data.SignalRRaidTransport
import com.habitraid.app.data.RaidActionRepository
import com.habitraid.app.data.RaidActionStore
import com.habitraid.app.data.EmptyRaidActionStore
import com.habitraid.app.data.RaidReportRepository
import com.habitraid.app.data.RaidReportNoticeStore
import com.habitraid.app.data.MemoryRaidReportNoticeStore
import com.habitraid.app.data.ProfileInventoryRepository
import com.habitraid.app.data.RaidLobby
import com.habitraid.app.data.RaidRunOverview
import com.habitraid.app.data.RaidContinuityRepository
import com.habitraid.app.data.RaidSelectionStore
import com.habitraid.app.data.EmptyRaidSelectionStore
import com.habitraid.app.data.SquadInfo
import com.habitraid.app.data.SquadPage
import com.habitraid.app.data.SquadMembersPage
import com.habitraid.app.data.SquadMember
import com.habitraid.app.data.SquadInvitation
import com.habitraid.app.data.SquadInvitationPreview
import com.habitraid.app.data.SquadRepository
import com.habitraid.app.data.RaidPreparationRepository
import com.habitraid.app.data.RaidPreparationInput
import com.habitraid.app.data.RaidPreparation
import com.habitraid.app.data.RaidOption
import com.habitraid.app.data.ServerRepository
import com.habitraid.app.data.HabitRepository
import com.habitraid.app.data.HabitSummary
import com.habitraid.app.data.HabitCapacity
import com.habitraid.app.data.HabitReminder
import com.habitraid.app.data.HabitReminderScheduler
import com.habitraid.app.data.NoopHabitReminderScheduler
import com.habitraid.app.data.ScheduledHabitReminder
import com.habitraid.app.data.AccountDeletionStatus
import com.habitraid.app.data.HabitPlanRepository
import com.habitraid.app.data.CheckInPlan
import com.habitraid.app.data.WeeklyProgress
import com.habitraid.app.data.CheckInRecord
import com.habitraid.app.data.CheckInTimer
import com.habitraid.app.data.AgentDraft
import com.habitraid.app.data.AgentRecommendation
import com.habitraid.app.data.AgentRepository
import com.habitraid.app.data.SessionStore
import com.habitraid.app.data.EmptySessionStore
import com.habitraid.app.data.StoredSession
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException

data class SquadPanelState(
    val open: Boolean = false,
    val busy: Boolean = false,
    val page: SquadPage = SquadPage(),
    val message: String? = null,
    val confirmId: String? = null,
    val selected: SquadInfo? = null,
    val members: SquadMembersPage = SquadMembersPage(),
    val invitation: SquadInvitation? = null,
    val preview: SquadInvitationPreview? = null,
    val joinCode: String = "",
    val pendingCreateRequestId: UUID? = null,
    val pendingCreateInput: SquadCreationInput? = null,
    val pendingInvitationRequestId: UUID? = null,
    val pendingJoinRequestId: UUID? = null,
    val memberAction: SquadMemberAction? = null,
    val raid: RaidPreparationState = RaidPreparationState(),
    val leaderNames: Map<String, String> = emptyMap(),
    val lobby: RaidLobby? = null, val cancelPreparation: RaidLobby? = null,
    val runOverview: RaidRunOverview? = null
)

data class RaidPreparationState(
    val squadId: String? = null, val open: Boolean = false, val busy: Boolean = false,
    val options: List<RaidOption> = emptyList(), val roster: List<SquadMember> = emptyList(),
    val saved: RaidPreparation? = null, val templateId: String? = null,
    val participantIds: Set<String> = emptySet(), val objective: String? = null,
    val durationMinutes: Int? = null, val difficulty: String? = null,
    val conflict: Boolean = false, val message: String? = null,
    val readiness: RaidReadiness? = null,
    val startUncertain: Boolean = false, val starting: Boolean = false,
    val battleTarget: BattleTarget? = null, val battleEntryDismissed: Boolean = false,
    val operation: RaidPreparationOperation? = null,
    val requiresReconfirmation: Boolean = false,
    val configuring: Boolean = false
) {
    fun canEdit(role: String?): Boolean = role == "Leader" && open && !busy && !startUncertain && !conflict &&
        battleTarget == null && readiness?.runId == null && "already_started" !in readiness?.blockers.orEmpty() && readiness?.canConfigure != false

    fun hasChanges(option: RaidOption?): Boolean = option != null && (saved == null ||
        saved.templateId != option.templateId || saved.templateVersion != option.templateVersion ||
        saved.members.map { it.membershipId }.toSet() != participantIds ||
        saved.objective != objective || saved.durationMinutes != durationMinutes || saved.difficulty != difficulty)

    fun canSave(role: String?): Boolean {
        val option = options.find { it.templateId == templateId } ?: return false
        val duration = durationMinutes ?: return false
        return canEdit(role) && !conflict && option.selectable && hasChanges(option) &&
            objective in option.objectives && difficulty in option.difficulties &&
            option.duration.step > 0 && duration in option.duration.minimum..option.duration.maximum &&
            (duration - option.duration.minimum) % option.duration.step == 0 &&
            participantIds.size >= option.minimumPlayers &&
            participantIds.all { id -> roster.any { it.membershipId == id } }
    }
}

enum class RaidPreparationOperation { Loading, Saving, Confirming, Cancelling, Refreshing, Starting, RecoveringStart, CancellingPreparation }

data class BattleTarget(val squadId: String, val runId: String, val phase: String = "active")

internal fun SquadPanelState.disbandTarget(id: String?): SquadInfo? {
    if (id == null) return null
    val team = selected?.takeIf { it.id == id } ?: page.items.find { it.id == id }
    return team?.takeIf { it.canDisband }
}

data class SquadMemberAction(val type: String, val membershipId: String, val label: String)

data class ActionPointLedgerState(val items: List<ActionPointListItem> = emptyList(),
    val loading: Boolean = false, val loaded: Boolean = false, val page: Int = 0,
    val hasMore: Boolean = false, val message: String? = null, val retryLoadMore: Boolean = false) {
    val isEmpty: Boolean get() = loaded && !loading && message == null && items.isEmpty()
}

data class SquadCreationInput(val name: String, val description: String, val memberLimit: Int) {
    fun valid(): Boolean = name.trim().let { it.codePointCount(0, it.length) in 2..30 } &&
        description.codePointCount(0, description.length) <= 300 &&
        memberLimit in 2..50
}

data class AccountState(
    val busy: Boolean = false,
    val restoring: Boolean = false,
    val email: String? = null,
    val message: String? = null,
    val registrationSucceeded: Boolean = false,
    val codeSentTo: String? = null,
    val codeSentAtMillis: Long = 0,
    val deletionStatus: AccountDeletionStatus? = null,
    val showcase: ProfileShowcase? = null,
    val cleanupRequired: Boolean = false,
    val profileSaveVersion: Int = 0
)

private const val PROFILE_SAVED_PENDING_READ = "资料已保存，请刷新后核对"

data class AgentPreviewInput(val goal: String, val preferences: String?, val method: String?)

data class HabitFormState(
    val name: String = "",
    val previewName: String? = null,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val createdHabit: HabitSummary? = null,
    val manualMode: Boolean = false,
    val agentSuggestion: AgentRecommendation? = null,
    val suggestionKey: String? = null,
    val agentRequestId: UUID? = null,
    val previewInput: AgentPreviewInput? = null,
    val message: String? = null
)

data class HabitListState(
    val items: List<HabitSummary> = emptyList(),
    val archived: List<HabitSummary> = emptyList(),
    val loading: Boolean = false,
    val message: String? = null,
    val capacity: HabitCapacity? = null,
    val cards: Map<String, HabitHomeCard> = emptyMap(),
    val recentAwards: Map<String, Int> = emptyMap(),
    val actionPointBalance: Long? = null,
    val balancePending: Boolean = false
)

data class HabitHomeCard(val plan: CheckInPlan? = null, val progress: WeeklyProgress? = null,
    val timer: CheckInTimer? = null, val timerLookup: TimerLookup = TimerLookup.Unknown,
    val planLoaded: Boolean = plan != null, val todayCount: Int? = null)

enum class HabitHomeAction { Configure, Count, StartTimer, ContinueTimer, Completed, Review }

fun habitHomeAction(habit: HabitSummary, card: HabitHomeCard?): HabitHomeAction {
    if (habit.status == "Archived" || card == null || !card.planLoaded) return HabitHomeAction.Review
    val plan = card.plan
    if (plan?.configured != true) return HabitHomeAction.Configure
    if (plan.method == "review") return HabitHomeAction.Review
    return when {
        card.progress?.todayAchieved == true -> HabitHomeAction.Completed
        card.progress == null -> HabitHomeAction.Review
        plan.method == "count" -> HabitHomeAction.Count
        plan.method == "timed" && card.timerLookup != TimerLookup.Ready -> HabitHomeAction.Review
        plan.method == "timed" && card.timer == null -> HabitHomeAction.StartTimer
        plan.method == "timed" -> HabitHomeAction.ContinueTimer
        else -> HabitHomeAction.Review
    }
}

data class HabitDetailState(val habit: HabitSummary? = null, val plan: CheckInPlan? = null, val progress: WeeklyProgress? = null, val history: List<CheckInRecord> = emptyList(), val timer: CheckInTimer? = null, val pendingCheckInRequestId: UUID? = null, val pendingCheckInCount: Int? = null, val pendingTimerRequestId: UUID? = null, val busy: Boolean = false, val message: String? = null, val actionPointBalance: Long? = null, val historyLoaded: Boolean = false, val historyPage: Int = 0, val historyHasMore: Boolean = false, val agentDraft: AgentDraft? = null, val agentRequestId: UUID? = null, val agentDecisionRequestId: UUID? = null, val showArchiveSuggestion: Boolean = false, val reminder: HabitReminder = HabitReminder(), val ledger: com.habitraid.app.data.ActionPointLedgerPage? = null, val timerLookup: TimerLookup = TimerLookup.Unknown, val balancePending: Boolean = false, val successfulCheckIn: CheckInRecord? = null,
    val draftInput: AgentPreviewInput? = null, val pendingDecision: Boolean? = null,
    val todayCount: Int? = null)

enum class TimerLookup { Unknown, Ready, Failed }

class HomeViewModel(
    private val repository: AuthRepository = ServerRepository(),
    private val testScope: CoroutineScope? = null,
    private val habits: HabitRepository = ServerRepository(),
    private val sessionStore: SessionStore = EmptySessionStore,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val squadRepository: SquadRepository = repository as? SquadRepository ?: ServerRepository(),
    private val planRepository: HabitPlanRepository = repository as? HabitPlanRepository ?: ServerRepository(),
    private val reminderScheduler: HabitReminderScheduler = NoopHabitReminderScheduler,
    private val raidRepository: RaidPreparationRepository = repository as? RaidPreparationRepository ?: ServerRepository(),
    private val continuityRepository: RaidContinuityRepository? = repository as? RaidContinuityRepository,
    private val raidSelectionStore: RaidSelectionStore = EmptyRaidSelectionStore,
    private val battleRepository: RaidBattleRepository? = repository as? RaidBattleRepository,
    private val raidTransport: RaidLiveTransport = SignalRRaidTransport(),
    private val actionRepository: RaidActionRepository? = repository as? RaidActionRepository,
    private val raidActionStore: RaidActionStore = EmptyRaidActionStore,
    private val reportRepository: RaidReportRepository? = repository as? RaidReportRepository,
    private val reportNoticeStore: RaidReportNoticeStore = MemoryRaidReportNoticeStore(),
    private val inventoryRepository: ProfileInventoryRepository? = repository as? ProfileInventoryRepository,
    private val recordsRepository: RecordsRepository? = repository as? RecordsRepository,
    private val reviewRepository: com.habitraid.app.data.ReviewSubmissionRepository = repository as? com.habitraid.app.data.ReviewSubmissionRepository ?: ServerRepository(),
    private val evidenceImages: com.habitraid.app.data.EvidenceImageSource = com.habitraid.app.data.UnavailableEvidenceImages
) : ViewModel() {
    private val agentRepository: AgentRepository = repository as? AgentRepository ?: ServerRepository()
    private val settingsApi by lazy { repository as? ServerRepository ?: ServerRepository() }

    internal suspend fun loadAgentSettings() = settingsRequest { settingsApi.agentSettings(it) }
    internal suspend fun saveAgentSettings(baseUrl: String, model: String, key: String) =
        settingsRequest { settingsApi.saveAgentSettings(it, baseUrl, model, key) }
    internal suspend fun resetAgentSettings() = settingsRequest { settingsApi.resetAgentSettings(it) }

    private suspend fun settingsRequest(call: suspend (String) -> AgentSettings): AgentSettings =
        try {
            authenticated(operation = call)
        } catch (failure: ApiFailure) {
            if (failure.status == 401) clearSession("登录已失效，请重新登录")
            throw failure
        }

    internal val reading = ReadingController(testScope ?: viewModelScope,
        report = { week -> authenticated { (recordsRepository ?: ServerRepository()).weeklyReport(it, week) } },
        list = { week -> authenticated { (recordsRepository ?: ServerRepository()).reviewList(it, week) } },
        detail = { id -> authenticated { (recordsRepository ?: ServerRepository()).reviewDetail(it, id) } },
        image = { id -> authenticated { (recordsRepository ?: ServerRepository()).reviewImage(it, id) } },
        decide = { id, approve -> authenticated { (recordsRepository ?: ServerRepository()).reviewDecision(it, id, approve) } },
        unauthorized = { clearSession("登录已失效，请重新登录") })
    internal val reviews = ReviewSubmissionController(testScope ?: viewModelScope,
        squads = { page -> authenticated { squadRepository.squads(it, page) } },
        members = { id, page -> authenticated { squadRepository.members(it, id, page) } },
        upload = { uri ->
            val epoch = sessionEpoch
            val image = evidenceImages.read(uri)
            if (epoch != sessionEpoch || logoutInProgress) throw kotlinx.coroutines.CancellationException("Session changed")
            authenticated { reviewRepository.uploadEvidence(it, image) }
        },
        submit = { habit, input -> authenticated { reviewRepository.submitReview(it, habit, input) } },
        onSubmitted = { owner, id ->
            if (activeSession?.email == owner && mutableHabitDetail.value.habit?.id == id) closeHabit()
        },
        unauthorized = { clearSession("登录已失效，请重新登录") }, nowMillis = nowMillis)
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
    private val mutableRaidHome = MutableStateFlow(RaidHomeState())
    val raidHome = mutableRaidHome.asStateFlow()
    private var raidHomeRequest = 0
    private var raidNavigationRequest = 0
    private val mutableActionPointLedger = MutableStateFlow(ActionPointLedgerState())
    val actionPointLedger = mutableActionPointLedger.asStateFlow()
    private val mutableLedgerRecord = MutableStateFlow(LedgerRecordState())
    val ledgerRecord = mutableLedgerRecord.asStateFlow()
    private var ledgerRecordRequestVersion = 0
    private var ledgerRequestVersion = 0
    private var readinessRequestVersion = 0
    private var listRequestVersion = 0
    private var habitRequestId: UUID? = null
    private var sessionToken: String? = null
    private var activeSession: AuthSession? = null
    private var sessionEpoch = 0L
    private var logoutInProgress = false
    private var logoutSession: AuthSession? = null
    private val refreshMutex = Mutex()

    private val battleMonitor = RaidBattleMonitor(testScope ?: viewModelScope,
        read = { target -> authenticated { battleRepository!!.raidBattle(it, target.squadId, target.runId) } },
        token = { ensureFreshSession().accessToken }, transport = raidTransport,
        unauthorized = { clearSession("登录已失效，请重新登录") })
    val battle = battleMonitor.state
    private val actionController = RaidActionController(testScope ?: viewModelScope, { battle.value },
        submit = { pending -> authenticated { actionRepository!!.raidAction(it, pending.squadId, pending.runId, pending.input) } },
        refresh = { battleMonitor.refresh(); refreshHomeBalance(sessionEpoch, listRequestVersion) },
        unauthorized = { clearSession("登录已失效，请重新登录") }, store = raidActionStore)
    val raidAction = actionController.state
    private val checkInReturnController = RaidCheckInReturnController(testScope ?: viewModelScope,
        read={ target -> authenticated { battleRepository!!.raidBattle(it,target.squadId,target.runId) } },
        completed={ ticket,snapshot ->
            raidNavigationRequest++;readinessRequestVersion++
            mutableHabitDetail.value=HabitDetailState()
            mutableSquadPanel.value=SquadPanelState(open=true,selected=ticket.team,
                raid=RaidPreparationState(squadId=ticket.target.squadId,open=true,
                    battleTarget=ticket.target.copy(phase=snapshot.phase)))
            refreshHomeBalance(sessionEpoch,listRequestVersion)
        },unauthorized={clearSession("登录已失效，请重新登录")})
    val raidCheckInReturn = checkInReturnController.state
    fun resumeRaidAfterCheckIn() {
        if(mutableHabitDetail.value.busy || mutableHabitForm.value.saving || logoutInProgress)return
        checkInReturnController.resume(activeSession?.email)
    }
    fun dismissRaidCheckInReturn() = checkInReturnController.clear()
    fun interruptRaidReturnLookup() = checkInReturnController.interrupt()

    private val recordsController = RecordsController(testScope ?: viewModelScope,
        read = { category, page -> authenticated { recordsRepository!!.records(it, category, page) } },
        unauthorized = { clearSession("登录已失效，请重新登录") })
    val records = recordsController.state
    fun selectRecords(category: RecordCategory) {
        if (recordsRepository != null && activeSession != null && !logoutInProgress)
            recordsController.select(category)
    }
    fun refreshRecords() = recordsController.refresh()
    internal suspend fun historyImage(id: String): ByteArray =
        authenticated { (recordsRepository ?: ServerRepository()).reviewImage(it, id) }
    fun retryRecords() = recordsController.retry()
    fun moreRecords() = recordsController.more()
    fun openHistoricalRaidReport(runId: String) {
        if (records.value.items.any {
                it is AccountRecord.Raid && it.runId == runId && it.event is RaidEvent.Settlement
            }) openRaidReport(runId)
    }
    private val reportController=RaidReportController(testScope ?: viewModelScope,
        {run->authenticated{reportRepository!!.raidReport(it,run)}},{clearSession("登录已失效，请重新登录")})
    val raidReport=reportController.state
    private val reportInboxController=RaidReportInboxController(testScope ?: viewModelScope,reportNoticeStore,
        {authenticated{reportRepository!!.raidReportNotices(it)}},
        {id->authenticated{reportRepository!!.acknowledgeRaidReport(it,id)}},{clearSession("登录已失效，请重新登录")})
    val raidReportInbox=reportInboxController.state
    private val profileInventoryController=ProfileInventoryController(testScope ?: viewModelScope,
        {ProfileInventorySnapshot(authenticated{repository.profileShowcase(it)},authenticated{inventoryRepository!!.ownedProfileItems(it)})},
        { profile ->
            val previous = mutableState.value
            mutableState.value = previous.copy(showcase = profile,
                message = if (previous.message == PROFILE_SAVED_PENDING_READ) null else previous.message)
        },
        {clearSession("登录已失效，请重新登录")})
    val profileInventory=profileInventoryController.state
    fun equipAvatarFrame(frameId: String?) {
        val inventory = inventoryRepository ?: return
        if (sessionToken == null || logoutInProgress || mutableState.value.busy) return
        profileInventoryController.equip(frameId) { id ->
            authenticated { inventory.equipAvatarFrame(it, id) }
        }
    }
    fun refreshProfileInventory(){if(inventoryRepository!=null && !logoutInProgress)profileInventoryController.refresh()}
    fun refreshRaidReport()=reportController.refresh()
    fun refreshRaidReportNotices(){if(reportRepository!=null && !logoutInProgress)reportInboxController.refresh()}
    private var finishingTeam: String? = null
    fun openRaidReport(runId:String) {
        if(reportRepository==null || activeSession==null || logoutInProgress)return
        if(raidReport.value.runId==runId)return
        raidNavigationRequest++;readinessRequestVersion++
        checkInReturnController.clear();battleMonitor.close();actionController.clear()
        mutableHabitDetail.value=HabitDetailState()
        mutableSquadPanel.value=SquadPanelState()
        reportController.open(runId)
    }
    fun closeRaidReport(){finishingTeam = null;reportController.close();refreshRaidHome();refreshRaidReportNotices()}
    fun leaveRaidReportForProfile() {
        closeRaidReport();raidNavigationRequest++;readinessRequestVersion++
        battleMonitor.close();actionController.clear();checkInReturnController.clear()
        mutableSquadPanel.value=SquadPanelState();refreshProfile()
    }
    fun leaveRaidReportForHall() {
        closeRaidReport();raidNavigationRequest++;readinessRequestVersion++
        battleMonitor.close();actionController.clear();checkInReturnController.clear()
        mutableSquadPanel.value=SquadPanelState();loadSquads()
    }
    fun openRaidHall(id:String) {
        if(continuityRepository!=null)openRaidFromLobby(id,lobbyOnly=true)else openSquadRaid(id)
    }

    // A refresh must not turn an already due timer into an unbounded submission loop.
    private val attemptedTimers = mutableMapOf<String, String>()
    private fun clearTimerJobs() {
        timerFinishes.values.forEach { it.cancel() }
        timerFinishes.clear()
        attemptedTimers.clear()
    }

    private val timerFinishes = mutableMapOf<String, kotlinx.coroutines.Job>()

    init {
        if(reportRepository!=null) {
            raidTransport.onReportReady { (testScope ?: viewModelScope).launch{refreshRaidReportNotices()} }
            (testScope ?: viewModelScope).launch {
                raidReport.collect { report ->
                    if (report.stage == RaidReportStage.Completed) {
                        refreshRaidReportNotices()
                        refreshProfileInventory()
                        finishingTeam?.let { id ->
                            closeRaidReport()
                            openRaidFromLobby(id)
                        }
                    } else if (report.stage == RaidReportStage.Closed) finishingTeam = null
                }
            }
            (testScope ?: viewModelScope).launch {
                battle.collect {state->
                    state.snapshot?.takeIf{it.phase in setOf("settling","completed")}?.let { ended ->
                        val target = mutableSquadPanel.value.raid.battleTarget
                        if (target?.runId == ended.runId) {
                            finishingTeam = target.squadId
                            openRaidReport(ended.runId)
                        }
                    }
                }
            }
            (testScope ?: viewModelScope).launch {
                battle.map{it.connection}.distinctUntilChanged().collect{if(it==RaidConnectionStatus.Live)refreshRaidReportNotices()}
            }
        }
        if (battleRepository != null) (testScope ?: viewModelScope).launch {
            squadPanel.map { it.raid.battleTarget }.distinctUntilChanged().collect {
                battleMonitor.open(it)
                if (actionRepository != null) actionController.attach(activeSession?.email, it)
            }
        }
    }

    fun refreshBattle() = battleMonitor.refresh()
    fun reconnectBattle() = battleMonitor.reconnect()
    fun selectRaidAction(kind: String, displayedRunId: String, displayedVersion: Int) =
        actionController.select(kind, displayedVersion, displayedRunId)
    fun castRaidAction(draft: RaidActionDraft, membershipId: String? = null) = actionController.cast(draft, membershipId)
    fun selectRaidActionTarget(id: String) = actionController.chooseTarget(id)
    fun confirmRaidAction() = actionController.confirm()
    fun retryRaidAction() = actionController.retry()
    fun dismissRaidAction() = actionController.dismiss()
    fun onBackground() {battleMonitor.pause();reportController.pause();reportInboxController.pause()}
    override fun onCleared() { recordsController.attach(null);battleMonitor.close(); actionController.clear(); checkInReturnController.clear();reportController.close();reportInboxController.pause();profileInventoryController.close();raidTransport.onReportReady{}; super.onCleared() }

    fun restoreSession() {
        if (mutableState.value.busy || mutableState.value.restoring ||
            mutableState.value.cleanupRequired || sessionToken != null) return
        mutableState.value = AccountState(restoring = true)
        (testScope ?: viewModelScope).launch {
            val saved = try {
                sessionStore.read()
            } catch (_: Exception) {
                clearSession()
                return@launch
            }
            if (saved == null) {
                mutableState.value = AccountState()
                return@launch
            }
            if (saved.session.sessionExpiresAtMillis <= nowMillis()) {
                clearSession()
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
                    clearSession()
                } else mutableState.value = AccountState(message = "恢复登录失败，请重试")
            } catch (_: IOException) {
                mutableState.value = AccountState(message = "网络不可用，请重试恢复登录")
            } catch (_: JSONException) {
                clearSession()
            } catch (_: IllegalArgumentException) {
                clearSession()
            } catch (_: IllegalStateException) {
                mutableState.value = AccountState(message = "恢复登录失败，请重试")
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                clearSession()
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
        // A late 401 belongs to the session that sent the request. Never
        // surface it as a failure of the newly signed-in account.
        fun requireOwner() {
            if (epoch != sessionEpoch) throw kotlinx.coroutines.CancellationException("Session changed")
        }
        try {
            val initial = ensureFreshSession()
            requireOwner()
            val result = try {
                operation(initial.accessToken)
            } catch (error: ApiFailure) {
                requireOwner()
                if (error.status != 401 || !retryOnUnauthorized) throw error
                val refreshed = refreshAfterUnauthorized(initial.accessToken)
                requireOwner()
                operation(refreshed.accessToken)
            }
            requireOwner()
            return result
        } catch (error: ApiFailure) {
            requireOwner()
            throw error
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
            if (logoutInProgress || refreshEpoch != sessionEpoch) {
                // Logout waits on this mutex and needs the rotated credential to revoke
                // this device. Never publish a late response as a signed-in session.
                if (logoutInProgress) logoutSession = refreshed
                throw kotlinx.coroutines.CancellationException("Session changed")
            }
            sessionStore.write(StoredSession(refreshed))
            setActiveSession(refreshed)
            refreshed
        }

    private fun setActiveSession(session: AuthSession, newEpoch: Boolean = false) {
        if (newEpoch) {
            reviews.clear()
            reading.attach(session.email)
            battleMonitor.close()
            actionController.clear()
            checkInReturnController.clear()
            sessionEpoch++
            mutableSquadPanel.value = SquadPanelState()
            mutableRaidHome.value = RaidHomeState(selectedSquadId = runCatching { raidSelectionStore.read(session.email) }.getOrNull())
            mutableActionPointLedger.value = ActionPointLedgerState()
            mutableLedgerRecord.value = LedgerRecordState()
        }
        activeSession = session
        sessionToken = session.accessToken
        if(newEpoch){recordsController.attach(session.email);profileInventoryController.attach(null);profileInventoryController.attach(session.email)}
        if(newEpoch && reportRepository!=null){reportController.attach(session.email);reportInboxController.attach(session.email)}
    }

    fun refreshHabits() {
        if (sessionToken == null) return
        val epoch = sessionEpoch
        val version = ++listRequestVersion
        mutableHabitList.value = mutableHabitList.value.copy(loading = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val items = authenticated { refreshedToken -> habits.listHabits(refreshedToken) }
                val archived = authenticated { refreshedToken -> habits.archivedHabits(refreshedToken) }
                val capacity = authenticated { refreshedToken -> habits.habitCapacity(refreshedToken) }
                    ?: HabitCapacity(items.size, 20)
                val scheduled = mutableListOf<ScheduledHabitReminder>()
                var reminderReadFailed = false
                for (habit in items) {
                    try {
                        val reminder = authenticated { refreshedToken -> habits.habitReminder(refreshedToken, habit.id) }
                        if (reminder.enabled && reminder.time != null)
                            scheduled += ScheduledHabitReminder(habit.id, habit.name, reminder.time)
                    } catch (error: ApiFailure) {
                        if (error.status == 401) throw error
                        reminderReadFailed = true
                    } catch (_: IOException) { reminderReadFailed = true }
                }
                if (sessionEpoch == epoch && sessionToken != null && listRequestVersion == version) {
                    if (!reminderReadFailed) runCatching { reminderScheduler.reconcile(scheduled) }
                    val previousCards = mutableHabitList.value.cards.filterKeys { id -> items.any { it.id == id } }
                    mutableHabitList.value = HabitListState(items = items, archived = archived, capacity = capacity,
                        cards = previousCards, balancePending = true,
                        recentAwards = mutableHabitList.value.recentAwards.filterKeys { id ->
                            items.any { it.id == id } },
                        message = if (reminderReadFailed) "部分提醒读取失败，请刷新重试" else null)
                    refreshHomeBalance(epoch, version)
                    val today = if (items.isEmpty()) emptyMap() else readToday()
                    if (sessionEpoch == epoch && listRequestVersion == version)
                        items.forEach { loadHomeCard(it, epoch, version, today[it.id]) }
                }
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

    // One batch per home refresh. Failure leaves the count unknown, never an invented zero.
    private suspend fun readToday(): Map<String, TodayProgress> = try {
        authenticated { planRepository.todayProgress(it) }.associateBy { it.habitId }
    } catch (failure: ApiFailure) {
        if (failure.status == 401) throw failure
        emptyMap()
    } catch (_: IOException) { emptyMap() }
      catch (_: JSONException) { emptyMap() }

    private fun loadHomeCard(habit: HabitSummary, epoch: Long, version: Int, today: TodayProgress?) {
        (testScope ?: viewModelScope).launch {
            val card = try {
                val plan = authenticated { planRepository.getPlan(it, habit.id) }
                if (!plan.configured) HabitHomeCard(plan = plan)
                else {
                    val progress = authenticated { planRepository.weeklyProgress(it, habit.id) }
                    if (plan.method == "timed" && !progress.todayAchieved) {
                        try {
                            HabitHomeCard(plan, progress,
                                authenticated { planRepository.currentTimer(it, habit.id) }, TimerLookup.Ready)
                        } catch (error: ApiFailure) {
                            if (error.status == 401) throw error
                            if (error.status == 404 && error.errorCode == "timer_not_found")
                                HabitHomeCard(plan, progress, timerLookup = TimerLookup.Ready)
                            else HabitHomeCard(plan, progress, timerLookup = TimerLookup.Failed)
                        } catch (_: IOException) { HabitHomeCard(plan, progress, timerLookup = TimerLookup.Failed) }
                    } else HabitHomeCard(plan, progress, timerLookup = TimerLookup.Ready,
                        todayCount = today?.takeIf { it.planVersion == plan.version }?.actualValue)
                }
            } catch (error: ApiFailure) {
                if (error.status == 401) {
                    if (sessionEpoch == epoch) clearSession("登录已失效，请重新登录")
                    return@launch
                }
                if (error.status == 404 && error.errorCode == "plan_not_found") HabitHomeCard(planLoaded = true)
                else HabitHomeCard()
            } catch (_: IOException) { HabitHomeCard() }
            catch (_: JSONException) { HabitHomeCard() }
            catch (_: UnsupportedOperationException) { HabitHomeCard() }
            catch (_: JSONException) { HabitHomeCard() }
            if (sessionEpoch == epoch && sessionToken != null && listRequestVersion == version &&
                mutableHabitList.value.items.any { it.id == habit.id }) {
                if (mutableHabitDetail.value.habit?.id != habit.id && card.timerLookup == TimerLookup.Ready)
                    scheduleTimerFinish(card.plan, card.timer)
                val list = mutableHabitList.value
                mutableHabitList.value = list.copy(cards = list.cards + (habit.id to card),
                    recentAwards = if (card.progress?.todayAchieved == false) list.recentAwards - habit.id
                        else list.recentAwards)
            }
        }
    }

    private fun refreshHomeBalance(epoch: Long, version: Int) {
        (testScope ?: viewModelScope).launch {
            val balance = try { authenticated { planRepository.actionPointBalance(it) } }
                catch (error: ApiFailure) {
                    if (error.status == 401) { if (sessionEpoch == epoch) clearSession("登录已失效，请重新登录"); return@launch }
                    null
                } catch (_: IOException) { null }
                catch (_: UnsupportedOperationException) { null }
                catch (_: JSONException) { null }
            if (sessionEpoch == epoch && sessionToken != null && listRequestVersion == version)
                mutableHabitList.value = mutableHabitList.value.copy(actionPointBalance = balance,
                    balancePending = balance == null)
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

    fun chooseManualConfiguration() {
        val current = mutableHabitForm.value
        if (current.previewName != null && !current.saving)
            mutableHabitForm.value = current.copy(manualMode = true, message = null)
    }

    fun requestAgentSuggestion(preferences: String? = null, preferredMethod: String? = null) {
        val current = mutableHabitForm.value
        val name = current.previewName ?: return
        if (sessionToken == null || current.saving || current.saved) return
        val epoch = sessionEpoch
        val input = AgentPreviewInput(name, preferences, preferredMethod)
        // Only retry the same request after an uncertain response, never a completed preview.
        val agentRequestId = current.agentRequestId?.takeIf { current.previewInput == input } ?: UUID.randomUUID()
        mutableHabitForm.value = current.copy(saving = true, agentRequestId = agentRequestId,
            previewInput = input, agentSuggestion = null, message = null)
        fun isCurrentForm() = epoch == sessionEpoch && sessionToken != null &&
            mutableHabitForm.value.agentRequestId == agentRequestId
        (testScope ?: viewModelScope).launch {
            try {
                val suggestion = authenticated { token ->
                    agentRepository.previewAgentPlan(token, agentRequestId, name, preferences, preferredMethod)
                }
                if (isCurrentForm())
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, agentSuggestion = suggestion,
                        agentRequestId = null, previewInput = null,
                        suggestionKey = agentRequestId.toString(), message = null)
            } catch (error: ApiFailure) {
                if (isCurrentForm())
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false,
                        manualMode = true, agentRequestId = null, previewInput = null, message = when (error.errorCode) {
                        "agent_settings_required" -> AGENT_SETUP_HINT
                        "model_timeout" -> "获取建议超时，请重试"
                        "model_unavailable", "model_key_invalid", "model_network_forbidden" -> "AI 建议暂不可用"
                        "model_forbidden" -> "模型平台拒绝访问（403），请检查 API Key、模型权限和所属工作空间"
                        "invalid_output" -> "建议格式无效，请重试"
                        "active_habit_limit_reached" -> "活跃习惯已达到 20 个，请先归档一个习惯"
                        else -> "获取建议失败"
                    })
            } catch (error: IOException) {
                if (isCurrentForm())
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, manualMode = true, message =
                        if (error is java.net.SocketTimeoutException) "获取建议超时，请重试" else "网络不可用，请重试")
            } catch (_: JSONException) {
                if (isCurrentForm())
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, manualMode = true, message = "建议格式无效，请重试")
            }
        }
    }

    fun decideAgentSuggestion(confirm: Boolean) {
        val current = mutableHabitForm.value
        val suggestion = current.agentSuggestion ?: return
        if (sessionToken == null || current.saving) return
        if (confirm) {
            saveCreatedHabitPlan(suggestion.method, suggestion.weeklyTargetDays, suggestion.targetCount,
                suggestion.targetDurationSeconds, suggestion.weeklyTargetCount)
        } else {
            mutableHabitForm.value = current.copy(agentSuggestion = null, manualMode = true,
                agentRequestId = null, message = null)
        }
    }

    internal fun saveNewFields(fields: PlanFields) {
        if (!fields.valid || !HabitNameRules.isValid(mutableHabitForm.value.name)) return
        previewHabit()
        saveCreatedHabitPlan(fields.method, fields.weeklyDays, fields.quantity, fields.duration, fields.weeklyTargetCount)
    }

    internal fun saveEditedFields(fields: PlanFields) {
        val detail = mutableHabitDetail.value
        if (detail.pendingDecision == true) {
            decideHabitAgentSuggestion(true)
            return
        }
        if (!fields.valid) return
        val recommendation = detail.agentDraft?.recommendation
        if (recommendation != null && fields.matches(recommendation)) {
            decideHabitAgentSuggestion(true)
        } else {
            // PUT validates the original plan version and supersedes any pending draft.
            savePlan(fields.method, fields.weeklyDays, fields.quantity, fields.duration, fields.weeklyTargetCount)
        }
    }

    fun saveCreatedHabitPlan(weeklyDays: Int?, count: Int?) =
        saveCreatedHabitPlan("count", weeklyDays, count, null)

    fun saveCreatedHabitPlan(method: String, weeklyDays: Int?, count: Int?, durationSeconds: Int?, weeklyCount: Int? = null) {
        val current = mutableHabitForm.value
        val name = current.previewName ?: return
        if (sessionToken == null || current.saving ||
            (method == "review" && (weeklyCount == null || weeklyCount <= 0)) ||
            (method != "review" && weeklyDays !in 1..7) ||
            (method == "count" && count !in 1..100000) ||
            (method == "timed" && durationSeconds !in 60..86400) || method !in setOf("count", "timed", "review")) return
        val epoch = sessionEpoch
        val requestId = habitRequestId ?: UUID.randomUUID().also { habitRequestId = it }
        mutableHabitForm.value = current.copy(saving = true, message = null)
        (testScope ?: viewModelScope).launch {
            var habit = current.createdHabit
            try {
                if (habit == null) {
                    habit = authenticated { token -> habits.createHabitAndReturn(token, name, requestId) }
                        ?: authenticated { token -> habits.listHabits(token).lastOrNull { it.name == name } }
                        ?: throw ApiFailure(500, "habit_not_found")
                    if (epoch == sessionEpoch && sessionToken != null)
                        mutableHabitForm.value = mutableHabitForm.value.copy(createdHabit = habit)
                }
                val habitId = habit?.id ?: throw ApiFailure(500, "habit_not_found")
                authenticated { token ->
                    val plan = planRepository.getPlan(token, habitId)
                    val requested = plan.copy(method = method, weeklyTargetDays = weeklyDays,
                        targetCount = if (method == "count") count else null,
                        targetDurationSeconds = if (method == "timed") durationSeconds else null,
                        unit = null, weeklyTargetCount = if (method == "review") weeklyCount else null)
                    // A previous save can have committed before the connection was lost.
                    if (plan.copy(unit = null) != requested) {
                        if (plan.configured) throw ApiFailure(409, "plan_version_conflict")
                        planRepository.savePlan(token, habitId, requested)
                    }
                }
                if (epoch == sessionEpoch && sessionToken != null)
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, saved = true,
                        agentSuggestion = null, suggestionKey = null, message = null)
            } catch (error: ApiFailure) {
                if (epoch == sessionEpoch && sessionToken != null)
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, createdHabit = habit,
                        message = when (error.errorCode) {
                            "active_habit_limit_reached" -> "活跃习惯已达到 20 个，请先归档一个习惯"
                            "plan_version_conflict" -> "该习惯已有正式方案，请从首页打开习惯核对"
                            else -> "方案保存失败，请检查输入并重试"
                        })
            } catch (_: IOException) {
                if (epoch == sessionEpoch && sessionToken != null)
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, createdHabit = habit, message = "网络不可用，请重试")
            } catch (_: JSONException) {
                if (epoch == sessionEpoch && sessionToken != null)
                    mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, createdHabit = habit, message = "方案响应无效，请重试")
            }
        }
    }

    fun openHabit(habit: HabitSummary) {
        checkInReturnController.interrupt()
        if (sessionToken == null || mutableHabitDetail.value.busy) return
        if (reviews.state.value.habitId != habit.id) reviews.clear()
        val epoch = sessionEpoch
        val known = mutableHabitDetail.value.takeIf { it.habit?.id == habit.id }
        mutableHabitDetail.value = HabitDetailState(habit = habit, timer = known?.timer, busy = true)
        (testScope ?: viewModelScope).launch {
            try {
                val latest = authenticated { habits.habitDetail(it, habit.id) }
                val reminder = authenticated { habits.habitReminder(it, habit.id) }
                if (latest.status == "Archived") {
                    publishDetail(epoch, habit.id, HabitDetailState(habit = latest, reminder = reminder))
                    return@launch
                }
                val plan = authenticated { planRepository.getPlan(it, habit.id) }
                val progress = authenticated { planRepository.weeklyProgress(it, habit.id) }
                val draft = if (plan.method == "review") null else authenticated { agentRepository.pendingAgentDraft(it, habit.id) }
                val today = if (plan.method == "count") readToday()[habit.id] else null
                val loaded = HabitDetailState(latest, plan, progress, timer = known?.timer, reminder = reminder,
                    agentDraft = draft, todayCount = today?.takeIf { it.planVersion == plan.version }?.actualValue)
                publishDetail(epoch, habit.id, if (plan.method == "timed") lookupTimer(loaded) else loaded)
                if (epoch == sessionEpoch && mutableHabitDetail.value.habit?.id == habit.id) {
                    if (plan.method == "review") activeSession?.email?.let { reviews.open(it, habit.id, latest.name) }
                    else reviews.clear()
                }
                if (sessionEpoch == epoch && mutableHabitDetail.value.habit?.id == habit.id) refreshActionPointBalance()
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else publishDetail(epoch, habit.id, HabitDetailState(habit = habit, message = "读取习惯详情失败，请重试"))
            } catch (_: IOException) { publishDetail(epoch, habit.id, HabitDetailState(habit = habit, message = "无法连接服务，请重试")) }
        }
    }

    private fun publishDetail(epoch: Long, habitId: String, detail: HabitDetailState) {
        if (sessionEpoch == epoch && sessionToken != null && mutableHabitDetail.value.habit?.id == habitId) {
            val previous = mutableHabitDetail.value
            mutableHabitDetail.value = detail
            if (previous.timer !== detail.timer || previous.timerLookup != detail.timerLookup || previous.plan != detail.plan)
                scheduleTimerFinish(detail.plan, detail.timer.takeIf { detail.timerLookup == TimerLookup.Ready })
        }
    }

    fun requestHabitAgentSuggestion(preferences: String?, preferredMethod: String? = null) {
        val detail = mutableHabitDetail.value
        val habit = detail.habit ?: return
        if (detail.busy || sessionToken == null) return
        val epoch = sessionEpoch
        if (detail.pendingDecision != null) {
            mutableHabitDetail.value = detail.copy(message = "上一操作结果未知，请重试原操作或重新打开习惯")
            return
        }
        val input = AgentPreviewInput(habit.name, preferences?.trim()?.ifBlank { null }, preferredMethod)
        val requestId = detail.agentRequestId?.takeIf { detail.draftInput == input } ?: UUID.randomUUID()
        val pending = detail.copy(busy = true, agentRequestId = requestId, draftInput = input,
            agentDraft = null, agentDecisionRequestId = null, message = null)
        mutableHabitDetail.value = pending
        (testScope ?: viewModelScope).launch {
            try {
                val draft = authenticated { token -> agentRepository.generateAgentDraft(token, habit.id,
                    requestId, input.goal, input.preferences, input.method) }
                publishDetail(epoch, habit.id, pending.copy(busy = false,
                    agentDraft = draft.takeIf { it.status == "PendingConfirmation" },
                    agentRequestId = null, draftInput = null, message = if (draft.status == "PendingConfirmation")
                        null else "建议已失效，请重新打开习惯"))
            } catch (error: ApiFailure) {
                publishDetail(epoch, habit.id, pending.copy(busy = false, agentRequestId = null, draftInput = null,
                    message = when (error.errorCode) {
                        "agent_settings_required" -> AGENT_SETUP_HINT
                        "model_forbidden" -> "模型平台拒绝访问（403），请检查模型权限和工作空间"
                        "model_timeout" -> "获取建议超时，请重试"
                        "plan_version_conflict" -> "方案已变化，请重新打开习惯"
                        else -> "获取建议失败"
                    }))
            } catch (error: IOException) {
                publishDetail(epoch, habit.id, pending.copy(busy = false, message =
                        if (error is java.net.SocketTimeoutException) "获取建议超时，请重试" else "网络不可用，请重试"))
            } catch (_: JSONException) {
                publishDetail(epoch, habit.id, pending.copy(busy = false, message = "建议格式无效，请重试"))
            }
        }
    }

    fun decideHabitAgentSuggestion(confirm: Boolean) {
        val detail = mutableHabitDetail.value
        val habit = detail.habit ?: return
        val draft = detail.agentDraft ?: return
        if (detail.busy || sessionToken == null) return
        val epoch = sessionEpoch
        if (detail.pendingDecision != null && detail.pendingDecision != confirm) {
            mutableHabitDetail.value = detail.copy(message = "上一操作结果未知，请重试原操作或重新打开习惯")
            return
        }
        val requestId = detail.agentDecisionRequestId ?: UUID.randomUUID()
        val pending = detail.copy(busy = true, agentDecisionRequestId = requestId, pendingDecision = confirm, message = null)
        mutableHabitDetail.value = pending
        (testScope ?: viewModelScope).launch {
            try {
                authenticated { token -> agentRepository.decideAgentDraft(token, draft, requestId, confirm) }
                if (confirm) {
                    val saved = authenticated { token -> planRepository.getPlan(token, habit.id) }
                    val progress = authenticated { token -> planRepository.weeklyProgress(token, habit.id) }
                    val applied = detail.copy(plan = saved, progress = progress, timer = null, todayCount = 0,
                        successfulCheckIn = detail.successfulCheckIn.takeIf { progress.todayAchieved },
                        timerLookup = TimerLookup.Unknown, agentDraft = null, agentDecisionRequestId = null,
                        pendingDecision = null, busy = false, message = null)
                    publishDetail(epoch, habit.id, if (saved.method == "timed") lookupTimer(applied) else applied)
                } else publishDetail(epoch, habit.id, detail.copy(agentDraft = null,
                    agentDecisionRequestId = null, pendingDecision = null, busy = false, message = null))
            } catch (error: ApiFailure) {
                if (error.status == 409 || error.status == 404) {
                    publishDetail(epoch, habit.id, detail.copy(agentDraft = null, pendingDecision = null,
                        agentDecisionRequestId = null, busy = false, message = "建议或方案已变化，请重新打开习惯"))
                } else publishDetail(epoch, habit.id, pending.copy(busy = false, message = "操作结果待确认，请重试原操作"))
            } catch (_: IOException) {
                publishDetail(epoch, habit.id, pending.copy(busy = false, message = "网络不可用，请重试原操作"))
            } catch (_: JSONException) {
                publishDetail(epoch, habit.id, pending.copy(busy = false, message = "操作结果无效，请重试原操作"))
            }
        }
    }

    internal fun openReviewSubmission() {
        val detail = mutableHabitDetail.value
        val habit = detail.habit ?: return
        val owner = activeSession?.email ?: return
        if (detail.plan?.method == "review" && !logoutInProgress) reviews.open(owner, habit.id, habit.name, refreshRoster = false)
    }

    fun closeHabit() {
        checkInReturnController.interrupt()
        val detail = mutableHabitDetail.value
        if (detail.busy) return
        detail.habit?.let { habit ->
            val list = mutableHabitList.value
            mutableHabitList.value = list.copy(cards = list.cards + (habit.id to HabitHomeCard(
                detail.plan, detail.progress, detail.timer, detail.timerLookup, todayCount = detail.todayCount)),
                actionPointBalance = if (detail.balancePending) null else detail.actionPointBalance ?: list.actionPointBalance,
                balancePending = detail.balancePending)
        }
        mutableHabitDetail.value = HabitDetailState()
        refreshHabits()
    }

    fun updateHabit(name: String) = changeHabit { token, habit ->
        require(HabitNameRules.isValid(name))
        habits.updateHabit(token, habit.id, name)
    }

    fun setHabitArchived(archived: Boolean) = changeHabit { token, habit ->
        habits.setHabitArchived(token, habit.id, archived)
    }

    fun saveHabitReminder(reminder: HabitReminder) {
        val detail = mutableHabitDetail.value
        val habit = detail.habit ?: return
        if (detail.busy || sessionToken == null) return
        if (!reminder.valid() || (habit.status == "Archived" && reminder.enabled)) {
            mutableHabitDetail.value = detail.copy(message = "请填写有效的提醒时间，已归档习惯不能启用提醒")
            return
        }
        val epoch = sessionEpoch
        mutableHabitDetail.value = detail.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val saved = authenticated { habits.updateHabitReminder(it, habit.id, reminder) }
                if (epoch == sessionEpoch && mutableHabitDetail.value.habit?.id == habit.id) {
                    val allowed = if (saved.enabled && saved.time != null)
                        runCatching { reminderScheduler.upsert(ScheduledHabitReminder(habit.id, habit.name, saved.time)) }.getOrDefault(false)
                    else { reminderScheduler.cancel(habit.id); true }
                    mutableHabitDetail.value = detail.copy(reminder = saved, busy = false,
                        message = if (allowed) null else "提醒设置已保存，请授予通知权限")
                }
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else publishDetail(epoch, habit.id, detail.copy(message = when (error.errorCode) {
                    "habit_inactive" -> "已归档习惯不能启用提醒"
                    "invalid_habit_reminder" -> "提醒时间无效，请使用 HH:mm"
                    else -> "提醒保存失败，请重试"
                }))
            } catch (_: IOException) { publishDetail(epoch, habit.id, detail.copy(message = "网络异常，请刷新提醒后重试")) }
        }
    }

    fun manageArchived(habit: HabitSummary, delete: Boolean) {
        val list = mutableHabitList.value
        if (sessionToken == null || list.loading || list.archived.none { it.id == habit.id }) return
        val epoch = sessionEpoch
        mutableHabitList.value = list.copy(loading = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                if (delete) authenticated { habits.deleteHabit(it, habit.id) }
                else authenticated { habits.setHabitArchived(it, habit.id, false) }
                if (sessionEpoch == epoch) refreshHabits()
            } catch (error: ApiFailure) {
                if (sessionEpoch != epoch) return@launch
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableHabitList.value = mutableHabitList.value.copy(loading = false, message =
                    if (error.errorCode == "active_habit_limit_reached") "活跃习惯已满，请先归档一个习惯"
                    else "操作失败，请刷新后重试")
            } catch (_: IOException) {
                if (sessionEpoch == epoch) mutableHabitList.value = mutableHabitList.value.copy(
                    loading = false, message = "网络异常，请刷新后重试")
            }
        }
    }

    fun deleteHabit() {
        val current = mutableHabitDetail.value
        val habit = current.habit ?: return
        if (current.busy || sessionToken == null) return
        val epoch = sessionEpoch
        mutableHabitDetail.value = current.copy(busy = true, message = null, showArchiveSuggestion = false)
        (testScope ?: viewModelScope).launch {
            try {
                authenticated { habits.deleteHabit(it, habit.id) }
                if (epoch == sessionEpoch && mutableHabitDetail.value.habit?.id == habit.id) {
                    reminderScheduler.cancel(habit.id)
                    timerFinishes.remove(habit.id)?.cancel()
                    mutableHabitDetail.value = HabitDetailState()
                    refreshHabits()
                }
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else publishDetail(epoch, habit.id, current.copy(message = when (error.errorCode) {
                    "habit_has_history" -> "该习惯已有打卡历史，不能删除；可选择归档"
                    "habit_generation_in_progress" -> "Agent 仍在生成建议，请稍后重试"
                    else -> "删除失败，请重试"
                }, showArchiveSuggestion = error.errorCode == "habit_has_history"))
            } catch (_: IOException) {
                publishDetail(epoch, habit.id, current.copy(message = "网络异常，删除结果未确认，请刷新核对"))
            }
        }
    }

    private fun changeHabit(action: suspend (String, HabitSummary) -> HabitSummary) {
        val current = mutableHabitDetail.value
        val habit = current.habit ?: return
        if (current.busy || sessionToken == null) return
        val epoch = sessionEpoch
        mutableHabitDetail.value = current.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val updated = authenticated { action(it, habit) }
                if (epoch == sessionEpoch && mutableHabitDetail.value.habit?.id == habit.id) {
                    if (updated.status == "Archived") {
                        reminderScheduler.cancel(habit.id)
                        timerFinishes.remove(habit.id)?.cancel()
                        mutableHabitDetail.value = HabitDetailState()
                    } else mutableHabitDetail.value = current.copy(habit = updated, busy = false, message = null)
                    refreshHabits()
                    if (habit.status == "Archived" && updated.status != "Archived") openHabit(updated)
                }
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else publishDetail(epoch, habit.id, current.copy(message = if (error.errorCode == "active_habit_limit_reached")
                    "活跃习惯已达到 20 个，请先归档一个习惯再恢复" else "习惯操作失败，请重试"))
            } catch (_: IOException) {
                publishDetail(epoch, habit.id, current.copy(message = "网络异常，请刷新后重试"))
            } catch (_: IllegalArgumentException) {
                publishDetail(epoch, habit.id, current.copy(message = "请检查习惯名称"))
            }
        }
    }

    fun savePlan(method: String, weeklyDays: Int?, count: Int?, durationSeconds: Int?, weeklyCount: Int? = null) {
        val detail = mutableHabitDetail.value; val plan = detail.plan ?: return
        if (detail.busy || detail.pendingDecision != null || sessionToken == null) return
        val epoch = sessionEpoch
        mutableHabitDetail.value = detail.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val saved = authenticated { planRepository.savePlan(it, plan.habitId, plan.copy(method = method, weeklyTargetDays = weeklyDays, targetCount = count, targetDurationSeconds = durationSeconds, unit = null, weeklyTargetCount = if (method == "review") weeklyCount else null)) }
                // A failed follow-up read must not restore the old plan or
                // make the editor repeat a write that already succeeded.
                val progress = try {
                    authenticated { planRepository.weeklyProgress(it, plan.habitId) }
                } catch (error: ApiFailure) {
                    if (error.status == 401) throw error
                    null
                } catch (_: IOException) { null }
                  catch (_: JSONException) { null }
                val applied = detail.copy(plan = saved, agentDraft = null, todayCount = 0,
                    successfulCheckIn = detail.successfulCheckIn.takeIf { progress?.todayAchieved == true },
                    draftInput = null, agentRequestId = null, agentDecisionRequestId = null, pendingDecision = null,
                    progress = progress, timer = null, timerLookup = TimerLookup.Unknown,
                    pendingTimerRequestId = null, pendingCheckInCount = null, pendingCheckInRequestId = null,
                    busy = false, message = if (progress == null) "方案已保存，周进度待刷新" else null)
                val updated = if (saved.method == "timed") try {
                    lookupTimer(applied)
                } catch (_: JSONException) {
                    applied.copy(timerLookup = TimerLookup.Failed, message = "方案已保存，请重试计时查询")
                } else applied
                publishDetail(epoch, plan.habitId, updated)
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else publishDetail(epoch, plan.habitId, detail.copy(busy = false, message =
                    if (error.errorCode == "plan_version_conflict") "方案已变化，请返回首页重新打开习惯后再编辑" else "方案保存失败，请检查输入"))
            } catch (_: IOException) { publishDetail(epoch, plan.habitId, detail.copy(busy = false, message = "网络不可用，请重试")) }
              catch (_: JSONException) { publishDetail(epoch, plan.habitId, detail.copy(busy = false, message = "方案响应无效，请重新打开习惯核对")) }
        }
    }

    fun submitCheckIn() {
        val count = 1
        if (mutableHabitDetail.value.balancePending && mutableHabitDetail.value.successfulCheckIn != null) {
            refreshActionPointBalance()
            return
        }
        val detail = mutableHabitDetail.value; val plan = detail.plan ?: return
        if (detail.busy || sessionToken == null || plan.method != "count" ||
            detail.successfulCheckIn != null || detail.progress?.todayAchieved == true) return
        val epoch = sessionEpoch
        val requestId = if (detail.pendingCheckInCount == count) detail.pendingCheckInRequestId ?: UUID.randomUUID() else UUID.randomUUID()
        mutableHabitDetail.value = detail.copy(pendingCheckInRequestId = requestId, pendingCheckInCount = count, busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val result = authenticated { planRepository.submitCheckIn(it, plan.habitId, plan, count, requestId) }
                if (result.status == "InProgress") {
                    publishDetail(epoch, plan.habitId, detail.copy(todayCount = result.actualValue,
                        pendingCheckInCount = null, pendingCheckInRequestId = null, busy = false, message = null))
                } else if (result.status == "Valid") {
                    completeCheckIn(epoch, detail, result, timed = false)
                } else {
                    publishDetail(epoch, plan.habitId, detail.copy(busy = false, message = "记录已变化，请重新打开习惯"))
                }
            } catch (error: ApiFailure) {
                val message = when (error.errorCode) {
                    "daily_check_in_exists" -> "今天已经打卡成功，不能重复打卡"
                    "check_in_target_not_met" -> "打卡未同步，请刷新后重试"
                    "check_in_method_conflict" -> "当前是计时方案，不能直接按次数打卡"
                    "check_in_unit_mismatch" -> "打卡单位与当前方案不一致"
                    "plan_version_conflict" -> "方案已更新，请重新打开习惯后再试"
                    "check_in_unavailable" -> "当前习惯暂不可打卡"
                    "habit_not_found" -> "习惯不存在或不属于当前账号"
                    else -> "打卡失败"
                }
                publishDetail(epoch, plan.habitId, detail.copy(pendingCheckInRequestId = requestId,
                    pendingCheckInCount = count, busy = false, message = message))
            } catch (_: java.io.IOException) {
                publishDetail(epoch, plan.habitId, detail.copy(pendingCheckInRequestId = requestId,
                    pendingCheckInCount = count, busy = false, message = "网络不可用，请检查后端服务"))
            } catch (_: Exception) {
                publishDetail(epoch, plan.habitId, detail.copy(pendingCheckInRequestId = requestId,
                    pendingCheckInCount = count, busy = false, message = "打卡失败，请重试"))
            }
        }
    }

    private suspend fun completeCheckIn(epoch: Long, detail: HabitDetailState, result: CheckInRecord, timed: Boolean) {
        val habitId = detail.habit?.id ?: return
        val accepted = detail.copy(history = listOf(result) + detail.history.filterNot { it.id == result.id },
            successfulCheckIn = result, todayCount = if (timed) null else result.actualValue,
            progress = detail.progress?.let { previous -> previous.copy(
                achievedDays = previous.achievedDays + if (previous.todayAchieved) 0 else 1,
                todayAchieved = true) },
            timer = if (timed) null else detail.timer, pendingCheckInRequestId = null,
            pendingCheckInCount = null, actionPointBalance = null, balancePending = true,
            busy = true, message = null)
        publishDetail(epoch, habitId, accepted)
        if (sessionEpoch == epoch && mutableHabitDetail.value.habit?.id == habitId)
            mutableHabitList.value = mutableHabitList.value.copy(recentAwards =
                mutableHabitList.value.recentAwards + (habitId to result.pointsAwarded),
                actionPointBalance = null, balancePending = true)
        val progress = try { authenticated { planRepository.weeklyProgress(it, habitId) } }
            catch (error: ApiFailure) { if (error.status == 401) { clearSession("登录已失效，请重新登录"); return }; null }
            catch (_: IOException) { null }
            catch (_: JSONException) { null }
        publishDetail(epoch, habitId, accepted.copy(progress = progress ?: accepted.progress, busy = false,
            message = if (progress == null) "周进度待刷新" else null))
        if (sessionEpoch == epoch && mutableHabitDetail.value.habit?.id == habitId) refreshActionPointBalance()
    }

    fun refreshActionPointBalance() {
        val detail = mutableHabitDetail.value; val habitId = detail.habit?.id ?: return
        if (detail.busy || sessionToken == null) return
        val epoch = sessionEpoch
        mutableHabitDetail.value = detail.copy(busy = true)
        (testScope ?: viewModelScope).launch {
            try {
                val balance = authenticated { planRepository.actionPointBalance(it) }
                publishDetail(epoch, habitId, detail.copy(actionPointBalance = balance, balancePending = false,
                    busy = false, message = detail.message?.substringBefore("；余额待刷新")))
                if (sessionEpoch == epoch && mutableHabitDetail.value.habit?.id == habitId)
                    mutableHabitList.value = mutableHabitList.value.copy(actionPointBalance = balance,
                        balancePending = false)
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else publishDetail(epoch, habitId, detail.copy(actionPointBalance = null, balancePending = true,
                    busy = false, message = detail.message))
            } catch (_: JSONException) {
                publishDetail(epoch, habitId, detail.copy(actionPointBalance = null, balancePending = true,
                    busy = false, message = "余额数据异常，请重试"))
            } catch (_: IOException) {
                publishDetail(epoch, habitId, detail.copy(actionPointBalance = null, balancePending = true,
                    busy = false, message = detail.message))
            }
        }
    }

    fun startTimer() {
        val detail = mutableHabitDetail.value; val plan = detail.plan ?: return
        if (detail.busy || sessionToken == null || plan.method != "timed" ||
            detail.timerLookup != TimerLookup.Ready || detail.timer != null || detail.progress?.todayAchieved == true) return
        val epoch = sessionEpoch
        val requestId = detail.pendingTimerRequestId ?: UUID.randomUUID()
        mutableHabitDetail.value = detail.copy(pendingTimerRequestId = requestId, busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val timer = authenticated { planRepository.startTimer(it, plan.habitId, plan, requestId) }
                publishDetail(epoch, plan.habitId, detail.copy(timer = timer, timerLookup = TimerLookup.Ready, pendingTimerRequestId = null, busy = false, message = null))
            } catch (error: ApiFailure) {
                publishDetail(epoch, plan.habitId, detail.copy(pendingTimerRequestId = requestId,
                    busy = false, message = "计时开始失败"))
            } catch (_: IOException) { publishDetail(epoch, plan.habitId, detail.copy(pendingTimerRequestId = requestId,
                busy = false, message = "网络不可用，请重试")) }
        }
    }

    private suspend fun lookupTimer(detail: HabitDetailState): HabitDetailState {
        val habitId = detail.habit!!.id
        return try {
            val snapshot = authenticated { planRepository.currentTimer(it, habitId) }
            val tried = attemptedTimers[habitId] == snapshot.id
            detail.copy(timer = snapshot, pendingCheckInRequestId = if (tried) timerRequestId(snapshot) else null,
                timerLookup = TimerLookup.Ready, pendingTimerRequestId = null, busy = false)
        } catch (error: ApiFailure) {
            if (error.status == 401) throw error
            if (error.status == 404 && error.errorCode == "timer_not_found") {
                val missing = detail.copy(timer = null, timerLookup = TimerLookup.Ready,
                    busy = false, pendingCheckInRequestId = null, pendingTimerRequestId = null)
                if (detail.timer == null && detail.pendingCheckInRequestId == null && detail.timerLookup != TimerLookup.Failed) missing
                else reconcileMissingTimer(missing)
            }
            else detail.copy(timerLookup = TimerLookup.Failed, busy = false, message = if (detail.timer == null) "计时查询失败，请重试查询" else "计时查询失败，请重试；已保留上次计时")
        } catch (_: IOException) {
            detail.copy(timerLookup = TimerLookup.Failed, busy = false, message = "网络不可用，请重试计时查询")
        } catch (_: JSONException) {
            detail.copy(timerLookup = TimerLookup.Failed, busy = false, message = "计时数据异常，请重试")
        }
    }

    private suspend fun reconcileMissingTimer(detail: HabitDetailState): HabitDetailState {
        val id = detail.habit!!.id
        val failed = detail.copy(timerLookup = TimerLookup.Failed, message = "请重试查询今日进度")
        return try {
            val progress = authenticated { planRepository.weeklyProgress(it, id) }
            val balance = authenticated { planRepository.actionPointBalance(it) }
            attemptedTimers.remove(id)
            mutableHabitList.value = mutableHabitList.value.copy(actionPointBalance = balance, balancePending = false)
            detail.copy(progress = progress, actionPointBalance = balance, balancePending = false, message = null)
        } catch (error: ApiFailure) {
            if (error.status == 401) throw error
            failed
        } catch (_: IOException) { failed }
          catch (_: JSONException) { failed }
    }

    fun refreshTimer() {
        val detail = mutableHabitDetail.value; val habit = detail.habit ?: return
        if (detail.busy || sessionToken == null) return
        val epoch = sessionEpoch
        mutableHabitDetail.value = detail.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try { publishDetail(epoch, habit.id, lookupTimer(detail.copy(message = null))) }
            catch (error: ApiFailure) { if (error.status == 401) clearSession("登录已失效，请重新登录") else throw error }
        }
    }

    fun changeTimer(action: String) {
        val detail = mutableHabitDetail.value; val timer = detail.timer ?: return
        if (detail.busy || sessionToken == null || detail.timerLookup != TimerLookup.Ready) return
        val epoch = sessionEpoch
        mutableHabitDetail.value = detail.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val updated = authenticated { planRepository.changeTimer(it, timer.habitId, timer, action) }
                publishDetail(epoch, timer.habitId, detail.copy(timer = updated, busy = false, message = null))
            } catch (error: ApiFailure) { publishDetail(epoch, timer.habitId, detail.copy(busy = false, message = "计时操作失败")) }
            catch (_: IOException) { publishDetail(epoch, timer.habitId, detail.copy(busy = false, message = "网络不可用，请重试")) }
        }
    }

    // Each server snapshot replaces the deadline for this habit. Navigation does not stop it.
    private fun scheduleTimerFinish(plan: CheckInPlan?, timer: CheckInTimer?) {
        if (plan == null) return
        val id = plan.habitId
        timerFinishes.remove(id)?.cancel()
        val wait = timerDelayMillis(plan, timer) ?: return
        if (timer == null || attemptedTimers[id] == timer.id) return
        val epoch = sessionEpoch
        timerFinishes[id] = (testScope ?: viewModelScope).launch {
            kotlinx.coroutines.delay(wait.coerceAtLeast(1L))
            while (sessionEpoch == epoch && mutableHabitDetail.value.habit?.id == id &&
                mutableHabitDetail.value.busy) kotlinx.coroutines.delay(200)
            if (epoch != sessionEpoch || sessionToken == null) return@launch
            timerFinishes.remove(id)
            val current = mutableHabitDetail.value
            if (current.habit?.id == id) {
                if (current.timer == timer && current.progress?.todayAchieved != true &&
                    current.plan == plan && current.timerLookup == TimerLookup.Ready)
                    submitTimedCheckIn()
                return@launch
            }
            attemptedTimers[id] = timer.id
            // The user may be on the home screen or in a raid. Never open or overwrite another detail.
            try {
                val result = authenticated {
                    planRepository.submitTimedCheckIn(it, id, plan, timer, timerRequestId(timer))
                }
                if (epoch != sessionEpoch) return@launch
                val currentDetail = mutableHabitDetail.value
                if (currentDetail.habit?.id == id && currentDetail.timer?.id == timer.id && !currentDetail.busy)
                    completeCheckIn(epoch, currentDetail, result, timed = true)
                refreshHabits()
            } catch (error: ApiFailure) {
                if (error.status != 401) timerSyncFailed(epoch)
            } catch (_: IOException) {
                timerSyncFailed(epoch)
            } catch (_: JSONException) {
                timerSyncFailed(epoch)
            }
        }
    }

    private fun timerSyncFailed(epoch: Long) {
        if (epoch == sessionEpoch) {
            mutableHabitList.value = mutableHabitList.value.copy(message = "计时同步失败，请进入计时页重试")
        }
    }

    fun submitTimedCheckIn() {
        if (mutableHabitDetail.value.balancePending && mutableHabitDetail.value.successfulCheckIn != null) {
            refreshActionPointBalance()
            return
        }
        val detail = mutableHabitDetail.value; val plan = detail.plan ?: return; val timer = detail.timer ?: return
        if (detail.busy || sessionToken == null || plan.method != "timed" || detail.timerLookup != TimerLookup.Ready ||
            detail.successfulCheckIn != null) return
        val epoch = sessionEpoch
        attemptedTimers[plan.habitId] = timer.id
        val requestId = timerRequestId(timer)
        mutableHabitDetail.value = detail.copy(pendingCheckInRequestId = requestId, busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val result = authenticated { planRepository.submitTimedCheckIn(it, plan.habitId, plan, timer, requestId) }
                completeCheckIn(epoch, detail, result, timed = true)
            } catch (error: ApiFailure) { publishDetail(epoch, plan.habitId, detail.copy(pendingCheckInRequestId = requestId,
                busy = false, message = when (error.errorCode) {
                    "check_in_target_not_met" -> "计时尚未达标，请重新同步"
                    "daily_check_in_exists" -> "今天已经打卡成功，不能重复打卡"
                    else -> "计时打卡失败"
                })) }
            catch (_: IOException) { publishDetail(epoch, plan.habitId, detail.copy(pendingCheckInRequestId = requestId,
                busy = false, message = "网络不可用，请重试")) }
            catch (_: JSONException) { publishDetail(epoch, plan.habitId, detail.copy(pendingCheckInRequestId = requestId,
                busy = false, message = "计时回执异常，请重试同步")) }
        }
    }

    fun loadHistory(page: Int = 1) {
        if (sessionToken == null || mutableHabitDetail.value.busy) return
        val detail = mutableHabitDetail.value
        val habitId = detail.habit?.id ?: return
        if (page < 1 || (page > 1 && (!detail.historyHasMore || page != detail.historyPage + 1))) return
        val epoch = sessionEpoch
        mutableHabitDetail.value = detail.copy(busy = true)
        (testScope ?: viewModelScope).launch {
            try {
                val response = authenticated { planRepository.listCheckInsPage(it, habitId, page) }
                val balance = authenticated { planRepository.actionPointBalance(it) }
                val ledger = if (page == 1) authenticated { planRepository.actionPointLedger(it) } else detail.ledger
                publishDetail(epoch, habitId, detail.copy(
                    history = if (page == 1) response.items else detail.history + response.items,
                    historyLoaded = true, historyPage = response.page, historyHasMore = response.hasMore,
                    actionPointBalance = balance, balancePending = false, ledger = ledger, busy = false, message = null))
            }
            catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else publishDetail(epoch, habitId, detail.copy(busy = false, message = "历史加载失败，请重试"))
            }
            catch (_: Exception) { publishDetail(epoch, habitId, detail.copy(busy = false, message = "历史加载失败，请重试")) }
        }
    }

    fun loadMoreLedger() {
        val detail = mutableHabitDetail.value
        val habitId = detail.habit?.id ?: return
        val ledger = detail.ledger ?: return
        if (sessionToken == null || detail.busy || !ledger.hasMore) return
        val epoch = sessionEpoch
        mutableHabitDetail.value = detail.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val next = authenticated { planRepository.actionPointLedger(it, ledger.page + 1, ledger.pageSize) }
                publishDetail(epoch, habitId, detail.copy(busy = false,
                    ledger = next.copy(items = (ledger.items + next.items).distinctBy { it.id })))
            } catch (error: ApiFailure) {
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else publishDetail(epoch, habitId, detail.copy(busy = false, message = "流水加载失败，请重试"))
            } catch (_: IOException) {
                publishDetail(epoch, habitId, detail.copy(busy = false, message = "网络不可用，请重试加载流水"))
            }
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
                    mutableState.value = mutableState.value.copy(message = null)
                }
            } catch (error: ApiFailure) {
                if (habitRequestId == requestId && sessionEpoch == epoch && sessionToken != null) {
                    if (error.status == 401) clearSession("登录已失效，请重新登录")
                    else mutableHabitForm.value = mutableHabitForm.value.copy(saving = false, message = when {
                        error.errorCode == "active_habit_limit_reached" -> "活跃习惯已达到 20 个，请先归档一个习惯"
                        error.status == 400 -> "习惯名称无效，请修改后重试"
                        error.status == 409 -> "保存请求冲突，请修改名称后重试"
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
            message = null,
            codeSentTo = email.trim(),
            codeSentAtMillis = System.nanoTime() / 1_000_000
        )
    }

    fun register(email: String, password: String, code: String) = runRequest {
        repository.register(email, password, code)
        AccountState(message = null, registrationSucceeded = true)
    }

    fun requestPasswordReset(email: String) = runRequest {
        repository.requestPasswordReset(email)
        AccountState(message = "如果邮箱已注册，重置链接已发送，请查收邮件")
    }

    fun resetPassword(token: String, newPassword: String) = runRequest {
        repository.resetPassword(token.trim(), newPassword)
        AccountState(message = null, registrationSucceeded = true)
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
        if (mutableState.value.busy || mutableState.value.cleanupRequired) return
        val previous = mutableState.value
        mutableState.value = previous.copy(busy = true, registrationSucceeded = false, message = null)
        (testScope ?: viewModelScope).launch {
            mutableState.value = try {
                action()
            } catch (error: ApiFailure) {
                previous.copy(busy = false, registrationSucceeded = false, message = when (error.status) {
                    400 -> when (error.errorCode) {
                        "invalid_password_reset" -> "重置凭证无效或已过期，请重新获取链接"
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
        val current = activeSession ?: return
        if (mutableState.value.busy) return
        reviews.clear()
        reading.attach(null)
        profileInventoryController.attach(null)
        recordsController.attach(null);reportController.attach(null);reportInboxController.attach(null)
        battleMonitor.close()
        actionController.clear()
        logoutInProgress = true
        checkInReturnController.clear()
        logoutSession = current
        clearTimerJobs()
        sessionEpoch++
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                refreshMutex.withLock {
                    var credential = logoutSession ?: current
                    try {
                        repository.logout(credential.accessToken)
                    } catch (error: ApiFailure) {
                        if (error.status != 401) throw error
                        // An expired access token says nothing about the refresh session.
                        // Reuse a pending refresh ID if a previous response was lost.
                        val saved = sessionStore.read() ?: StoredSession(credential)
                        val requestId = saved.takeIf { it.session.refreshToken == credential.refreshToken }
                            ?.pendingRefreshId?.let(UUID::fromString) ?: UUID.randomUUID()
                        sessionStore.write(StoredSession(credential, requestId.toString()))
                        val refreshed = try {
                            repository.refresh(credential.email, credential.refreshToken, requestId)
                        } catch (refreshError: ApiFailure) {
                            if (refreshError.status != 401) throw refreshError
                            null // The server also rejected the refresh session.
                        }
                        if (refreshed != null) {
                            credential = refreshed
                            logoutSession = credential
                            try {
                                repository.logout(credential.accessToken)
                            } catch (logoutError: ApiFailure) {
                                if (logoutError.status != 401) throw logoutError
                            }
                        }
                    }
                    clearSession()
                }
            } catch (error: ApiFailure) {
                logoutFailed("退出未完成，请重试")
            } catch (_: IOException) {
                logoutFailed("无法确认退出，请检查网络后重试")
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                logoutFailed("退出未完成，请重试")
            }
        }
    }

    private fun logoutFailed(message: String) {
        logoutSession?.let {
            val rotated = it.refreshToken != activeSession?.refreshToken
            setActiveSession(it)
            // Keep a received rotation usable on retry, even if revocation failed.
            if (rotated) runCatching { sessionStore.write(StoredSession(it)) }
        }
        logoutSession = null
        logoutInProgress = false
        sessionEpoch++
        mutableActionPointLedger.value = mutableActionPointLedger.value.copy(loading = false)
        if (mutableLedgerRecord.value.loading) mutableLedgerRecord.value = mutableLedgerRecord.value.copy(
            loading = false, message = "读取已中断，请重试")
        val panel = mutableSquadPanel.value
        if (panel.raid.busy) mutableSquadPanel.value = panel.copy(raid = panel.raid.copy(
            busy = false, starting = false, operation = null, startUncertain = panel.raid.startUncertain || panel.raid.starting,
            readiness = null, message = "备战状态未确认，请刷新重试"))
        mutableState.value = mutableState.value.copy(busy = false, message = message)
        if (battleRepository != null) battleMonitor.open(mutableSquadPanel.value.raid.battleTarget)
        if (actionRepository != null) actionController.attach(activeSession?.email, mutableSquadPanel.value.raid.battleTarget)
        recordsController.attach(activeSession?.email)
        reading.attach(activeSession?.email)
        if(reportRepository!=null){reportController.attach(activeSession?.email);reportInboxController.attach(activeSession?.email)}
        profileInventoryController.attach(activeSession?.email)
        if (mutableHabitDetail.value.plan?.method == "timed") {
            // A failed logout invalidated every deadline, even if the next snapshot is identical.
            mutableHabitDetail.value = mutableHabitDetail.value.copy(busy = false, timerLookup = TimerLookup.Unknown)
            refreshTimer()
        }
        refreshHabits()
    }

    fun retrySessionCleanup() {
        if (!mutableState.value.cleanupRequired || mutableState.value.busy) return
        clearSession()
    }

    private fun clearSession(message: String? = null) {
        reviews.clear()
        reading.attach(null)
        clearTimerJobs()
        profileInventoryController.attach(null)
        recordsController.attach(null);reportController.attach(null);reportInboxController.attach(null)
        checkInReturnController.clear()
        battleMonitor.close()
        actionController.clear()
        runCatching { reminderScheduler.clearAll() }
        mutableSquadPanel.value = SquadPanelState()
        mutableRaidHome.value = RaidHomeState()
        runCatching { raidSelectionStore.clear() }
        mutableHabitDetail.value = HabitDetailState()
        mutableActionPointLedger.value = ActionPointLedgerState()
        mutableLedgerRecord.value = LedgerRecordState()
        sessionToken = null
        activeSession = null
        logoutInProgress = false
        logoutSession = null
        sessionEpoch++
        val cleared = runCatching { sessionStore.clear() }.getOrDefault(false)
        listRequestVersion++
        mutableHabitList.value = HabitListState()
        clearHabitForm()
        mutableState.value = AccountState(
            cleanupRequired = !cleared,
            message = if (cleared) message else "本机登录状态清理失败，请重试清理"
        )
    }

    private fun saveRaidSelection(id: String) {
        activeSession?.email?.let { email -> runCatching { raidSelectionStore.write(email, id) } }
    }

    private fun continuityError(error: Exception): String = when (error) {
        is IOException -> "网络异常，请刷新队伍状态"
        is JSONException -> "队伍数据无效，请刷新核对"
        is ApiFailure -> if (error.status == 404) "队伍或场次已无法访问，请刷新" else "操作未确认，请刷新队伍状态"
        else -> "队伍状态读取失败，请重试"
    }

    fun refreshRaidHome() {
        val source = continuityRepository ?: return
        if (sessionToken == null || logoutInProgress) return
        val epoch = sessionEpoch
        val request = ++raidHomeRequest
        mutableRaidHome.value = mutableRaidHome.value.copy(loading = true, lobby = null, message = null)
        (testScope ?: viewModelScope).launch {
            fun current() = epoch == sessionEpoch && request == raidHomeRequest
            try {
                val teams = mutableListOf<SquadInfo>()
                var page = 1
                do {
                    val response = authenticated { squadRepository.squads(it, page) }
                    if (!current()) return@launch
                    teams += response.items
                    page++
                } while (response.hasMore)
                val unique = teams.distinctBy { it.id }
                val lobbies = mutableMapOf<String, RaidLobby>()
                for (batch in unique.chunked(4)) {
                    if (!current()) return@launch
                    // Propagate an expired session to this request's handler, not the outer UI scope.
                    val results = kotlinx.coroutines.coroutineScope {
                        batch.map { team ->
                            async {
                                try {
                                    team.id to authenticated { source.raidLobby(it, team.id) }
                                } catch (error: Exception) {
                                    if (error is kotlinx.coroutines.CancellationException ||
                                        error is ApiFailure && error.status == 401) throw error
                                    null
                                }
                            }
                        }.awaitAll()
                    }
                    lobbies.putAll(results.filterNotNull())
                }
                if (!current()) return@launch
                val last = mutableRaidHome.value.selectedSquadId?.takeIf { id -> unique.any { it.id == id } }
                    ?: unique.firstOrNull()?.id
                val message = if (unique.isNotEmpty() && lobbies.isEmpty()) "副本状态读取失败，请刷新" else null
                mutableRaidHome.value = RaidHomeState(unique, last, last?.let { lobbies[it] },
                    loaded = true, lobbies = lobbies, message = message)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (!current()) return@launch
                if (error is ApiFailure && error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableRaidHome.value = mutableRaidHome.value.copy(loading = false, lobby = null, message = continuityError(error))
            }
        }
    }

    fun selectRaidSquad(id: String) {
        val source = continuityRepository ?: return
        if (sessionToken == null || logoutInProgress || mutableRaidHome.value.squads.none { it.id == id }) return
        val epoch = sessionEpoch
        val request = ++raidHomeRequest
        saveRaidSelection(id)
        mutableRaidHome.value = mutableRaidHome.value.copy(selectedSquadId = id, lobby = null, loading = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val lobby = authenticated { source.raidLobby(it, id) }
                if (epoch == sessionEpoch && request == raidHomeRequest)
                    mutableRaidHome.value = mutableRaidHome.value.copy(lobby = lobby, loading = false,
                        lobbies = mutableRaidHome.value.lobbies + (id to lobby))
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (epoch != sessionEpoch || request != raidHomeRequest) return@launch
                if (error is ApiFailure && error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableRaidHome.value = mutableRaidHome.value.copy(loading = false, message = continuityError(error))
            }
        }
    }

    fun openRaidFromLobby(id: String, createNew: Boolean = false, lobbyOnly: Boolean = false) {
        checkInReturnController.clear()
        val source = continuityRepository ?: return
        if (sessionToken == null || logoutInProgress) return
        val epoch = sessionEpoch
        val request = ++raidNavigationRequest
        readinessRequestVersion++
        raidHomeRequest++
        mutableSquadPanel.value = SquadPanelState(open = true, busy = true)
        (testScope ?: viewModelScope).launch {
            fun current() = epoch == sessionEpoch && request == raidNavigationRequest
            try {
                val team = authenticated { squadRepository.squad(it, id) }
                val lobby = authenticated { source.raidLobby(it, id) }
                if (!current()) return@launch
                saveRaidSelection(id)
                var raid = RaidPreparationState()
                var overview: RaidRunOverview? = null
                var message: String? = null
                if(!lobbyOnly)when {
                    createNew && (!lobby.canCreate || lobby.phase !in setOf("none", "completed")) -> message = "当前阶段不能另开一场，请先处理本队原场次"
                    createNew || (lobby.phase in setOf("none", "completed") && lobby.canCreate) -> {
                        val options = authenticated { raidRepository.raidOptions(it, id) }
                        raid = raidState(id, options, raidRoster(id), null)
                    }
                    lobby.phase == "preparing" && lobby.preparationId != null -> {
                        val options = authenticated { raidRepository.raidOptions(it, id) }
                        val ready = authenticated { raidRepository.raidReadiness(it, id) }
                        raid = raidState(id, options, raidRoster(id), ready.preparation).copy(readiness = ready,
                            battleTarget = ready.runId?.let { BattleTarget(id, it) })
                    }
                    lobby.runId != null && lobby.phase in setOf("active", "settling") -> {
                        raid = RaidPreparationState(squadId = id, open = true,
                            battleTarget = BattleTarget(id, lobby.runId, lobby.phase))
                        try {
                            overview = authenticated { source.raidRunOverview(it, id, lobby.runId) }
                            if (overview.runId != lobby.runId || overview.phase !in setOf("active", "settling", "completed")) throw JSONException("Run mismatch")
                            raid = raid.copy(battleTarget = BattleTarget(id, lobby.runId, overview.phase))
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException || error is ApiFailure && error.status == 401) throw error
                            overview = null
                            message = "已找回场次，详情读取失败，请刷新"
                        }
                    }
                }
                if (!current()) return@launch
                mutableRaidHome.value = mutableRaidHome.value.copy(selectedSquadId = id, lobby = lobby, loading = false,
                    lobbies = mutableRaidHome.value.lobbies + (id to lobby))
                mutableSquadPanel.value = SquadPanelState(open = true, selected = team, lobby = lobby, raid = raid,
                    runOverview = overview, message = message)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (!current()) return@launch
                if (error is ApiFailure && error.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
                mutableSquadPanel.value = SquadPanelState(open = true, message = continuityError(error))
                mutableRaidHome.value = mutableRaidHome.value.copy(lobby = null, loading = false, message = continuityError(error))
            }
        }
    }

    fun reloadRaidConfiguration() {
        val id = mutableSquadPanel.value.selected?.id ?: return
        if (continuityRepository != null) openRaidFromLobby(id) else openRaidPreparation()
    }

    fun refreshSelectedRaidLobby() {
        val source = continuityRepository ?: return
        val previous = mutableSquadPanel.value
        val id = previous.selected?.id ?: return
        if (previous.busy || previous.raid.busy || sessionToken == null || logoutInProgress) return
        val epoch = sessionEpoch
        val request = ++raidNavigationRequest
        mutableSquadPanel.value = previous.copy(busy = true,
            raid = previous.raid.copy(busy = previous.raid.open, operation = RaidPreparationOperation.Refreshing))
        (testScope ?: viewModelScope).launch {
            try {
                val team = authenticated { squadRepository.squad(it, id) }
                val lobby = authenticated { source.raidLobby(it, id) }
                if (epoch != sessionEpoch || request != raidNavigationRequest) return@launch
                val keep = lobby.phase == "preparing" && lobby.preparationId == previous.raid.saved?.preparationId
                val target = previous.raid.battleTarget?.takeIf { lobby.runId == it.runId && lobby.phase != "completed" }?.copy(phase = lobby.phase)
                var overview: RaidRunOverview? = null
                if (target != null) {
                    try {
                        overview = authenticated { source.raidRunOverview(it, id, target.runId) }
                        if (overview.runId != target.runId || overview.phase !in setOf("active", "settling", "completed")) throw JSONException("Run mismatch")
                    } catch (error: Exception) {
                        if (error is kotlinx.coroutines.CancellationException || error is ApiFailure && error.status == 401) throw error
                        overview = null
                    }
                }
                if (epoch != sessionEpoch || request != raidNavigationRequest) return@launch
                val selecting = previous.raid.open && previous.raid.saved == null && previous.raid.battleTarget == null &&
                    lobby.canCreate && lobby.phase in setOf("none", "completed") && previous.lobby?.runId == lobby.runId
                val raid = if (keep || selecting) previous.raid.copy(busy = false, operation = null) else
                    RaidPreparationState(squadId = id, open = target != null, battleTarget = target)
                mutableSquadPanel.value = previous.copy(busy = false, selected = team, lobby = lobby,
                    raid = raid, cancelPreparation = null, message = null, runOverview = overview)
                if (mutableRaidHome.value.selectedSquadId == id)
                    mutableRaidHome.value = mutableRaidHome.value.copy(lobby = lobby, loading = false, message = null,
                        lobbies = mutableRaidHome.value.lobbies + (id to lobby))
                if (keep && raid.open) updateRaidParticipation(null)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (epoch != sessionEpoch || request != raidNavigationRequest) return@launch
                if (error is ApiFailure && error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableSquadPanel.value = previous.copy(busy = false, lobby = null,
                    raid = RaidPreparationState(), message = continuityError(error))
            }
        }
    }

    fun askCancelRaidPreparation(show: Boolean) {
        val panel = mutableSquadPanel.value
        if (panel.busy || panel.raid.busy) return
        val lobby = panel.lobby
        mutableSquadPanel.value = panel.copy(cancelPreparation = if (show && lobby?.canCancel == true &&
            panel.selected?.myRole == "Leader" && lobby.preparationId != null && lobby.version != null) lobby else null)
    }

    fun confirmCancelRaidPreparation() {
        val source = continuityRepository ?: return
        val panel = mutableSquadPanel.value
        val id = panel.selected?.id ?: return
        val approved = panel.cancelPreparation ?: return
        val prepId = approved.preparationId ?: return
        val version = approved.version ?: return
        if (panel.busy || panel.raid.busy || panel.selected.myRole != "Leader" || sessionToken == null) return
        val epoch = sessionEpoch
        val request = ++raidNavigationRequest
        readinessRequestVersion++
        raidHomeRequest++
        mutableSquadPanel.value = panel.copy(busy = true, cancelPreparation = null,
            raid = panel.raid.copy(busy = true, operation = RaidPreparationOperation.CancellingPreparation))
        (testScope ?: viewModelScope).launch {
            var failure: Exception? = null
            try { authenticated { source.cancelRaidPreparation(it, id, prepId, version) } }
            catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                failure = error
            }
            if (epoch != sessionEpoch || request != raidNavigationRequest) return@launch
            if (failure is ApiFailure && failure.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
            try {
                val lobby = authenticated { source.raidLobby(it, id) }
                if (epoch != sessionEpoch || request != raidNavigationRequest) return@launch
                mutableSquadPanel.value = panel.copy(busy = false, lobby = lobby, cancelPreparation = null,
                    raid = RaidPreparationState(), runOverview = null, message =
                    when {
                        lobby.phase in setOf("active", "settling") -> "本队已启动，请返回原场次；不能取消进行中的副本"
                        lobby.phase == "preparing" && lobby.preparationId != prepId -> "备战配置已更新，请核对最新配置"
                        lobby.preparationId != prepId -> "原备战已取消或结束，双方旧确认已失效"
                        else -> "备战尚未取消，请核对后重试"
                    })
                if (mutableRaidHome.value.selectedSquadId == id)
                    mutableRaidHome.value = mutableRaidHome.value.copy(lobby = lobby, loading = false,
                        lobbies = mutableRaidHome.value.lobbies + (id to lobby))
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (epoch != sessionEpoch || request != raidNavigationRequest) return@launch
                if (error is ApiFailure && error.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
                mutableSquadPanel.value = panel.copy(busy = false, lobby = null, raid = RaidPreparationState(),
                    cancelPreparation = null, message = "取消结果未确认，请先刷新队伍状态")
                if (mutableRaidHome.value.selectedSquadId == id)
                    mutableRaidHome.value = mutableRaidHome.value.copy(lobby = null, loading = false)
            }
        }
    }

    fun returnToCheckIns() {
        val panel=mutableSquadPanel.value
        val owner=activeSession?.email
        val target=panel.raid.battleTarget
        if(battleRepository!=null && owner!=null && target!=null)
            checkInReturnController.begin(owner,target,panel.selected)
        else checkInReturnController.clear()
        raidNavigationRequest++
        readinessRequestVersion++
        mutableSquadPanel.value = SquadPanelState()
        refreshRaidHome()
        refreshHabits()
    }

    fun closeSquads() {
        if (!mutableSquadPanel.value.busy) {
            raidNavigationRequest++
            readinessRequestVersion++
            mutableSquadPanel.value = SquadPanelState()
        }
    }

    fun returnToRaidHome() {
        val panel=mutableSquadPanel.value
        if(panel.busy || panel.raid.busy || sessionToken==null || logoutInProgress)return
        raidNavigationRequest++;readinessRequestVersion++
        battleMonitor.close();actionController.clear();checkInReturnController.clear()
        // Reuse the initial raid entry instead of exposing an uninitialized team list.
        mutableSquadPanel.value=SquadPanelState(open=true)
        refreshRaidHome()
    }

    fun loadSquads(page: Int = 1) = squadAction {
        val squads = authenticated { squadRepository.squads(it, page) }
        SquadPanelState(open = true, page = squads, leaderNames = readLeaders(squads))
    }

    private suspend fun readLeaders(squads: SquadPage, known: Map<String, String> = emptyMap()): Map<String, String> {
        val leaders = mutableMapOf<String, String>()
        squads.items.forEach { team ->
            val cached = known[team.id]
            if (cached != null && cached != "待刷新") {
                leaders[team.id] = cached
                return@forEach
            }
            try {
                val member = authenticated { squadRepository.members(it, team.id, 1) }
                    .items.firstOrNull { it.role == "Leader" }
                leaders[team.id] = member?.nickname?.ifBlank { null } ?: "未设置昵称"
            } catch (error: ApiFailure) {
                if (error.status == 401) throw error
                leaders[team.id] = "待刷新"
            } catch (_: IOException) { leaders[team.id] = "待刷新" }
            catch (_: UnsupportedOperationException) { leaders[team.id] = "待刷新" }
        }
        return leaders
    }

    fun createSquad(input: SquadCreationInput) {
        if (!input.valid()) {
            mutableSquadPanel.value = mutableSquadPanel.value.copy(open = true, message = "请检查队名、简介和人数上限")
            return
        }
        val previous = mutableSquadPanel.value
        val requestId = if (previous.pendingCreateInput == input) previous.pendingCreateRequestId else null
        val effectiveId = requestId ?: UUID.randomUUID()
        mutableSquadPanel.value = previous.copy(pendingCreateRequestId = effectiveId, pendingCreateInput = input)
        squadAction {
            val created = authenticated { squadRepository.createSquad(it, input.name, input.description,
                input.memberLimit, effectiveId) }
            val current = authenticated { squadRepository.squad(it, created.id) }
            val members = authenticated { squadRepository.members(it, current.id) }
            val page = authenticated { squadRepository.squads(it, 1) }
            SquadPanelState(open = true, page = page, selected = current, members = members,
                leaderNames = readLeaders(page, previous.leaderNames + (current.id to
                    (members.items.firstOrNull { it.role == "Leader" }?.nickname?.ifBlank { null } ?: "未设置昵称"))),
                message = null)
        }
    }

    fun openSquad(id: String) = openSquadInternal(id, false)

    fun openSquadRaid(id: String) {
        if (continuityRepository != null) openRaidFromLobby(id) else openSquadInternal(id, true)
    }

    private fun openSquadInternal(id: String, showRaid: Boolean) = squadAction {
        val team = authenticated { squadRepository.squad(it, id) }
        val members = authenticated { squadRepository.members(it, id) }
        val invite = if (team.myRole == "Leader") try {
            authenticated { squadRepository.currentInvitation(it, id) }
        } catch (error: ApiFailure) {
            if (error.status == 404 || error.errorCode == "invitation_code_unavailable") null else throw error
        } else null
        val raid = if (showRaid) {
            val options = authenticated { raidRepository.raidOptions(it, id) }
            val saved = authenticated { raidRepository.raidPreparation(it, id) }
            val recovered = if (saved == null) recoverClosedRaid(id) else null
            restoredRaidState(id, options, raidRoster(id), saved, recovered)
        } else RaidPreparationState()
        val leaderName = members.items.firstOrNull { it.role == "Leader" }?.nickname?.ifBlank { null } ?: "未设置昵称"
        mutableSquadPanel.value.copy(open = true, busy = false, selected = team, members = members,
            leaderNames = mutableSquadPanel.value.leaderNames + (team.id to leaderName),
            invitation = invite, preview = null, message = null, raid = raid, lobby = null, runOverview = null)
    }

    fun closeSquadDetail() {
        val panel = mutableSquadPanel.value
        if (!panel.busy) {
            raidNavigationRequest++
            readinessRequestVersion++
            mutableSquadPanel.value = panel.copy(selected = null, members = SquadMembersPage(),
                invitation = null, raid = RaidPreparationState(), lobby = null, runOverview = null, cancelPreparation = null)
        }
    }

    fun closeRaidPreparation() {
        val panel = mutableSquadPanel.value
        if (!panel.raid.busy) {
            readinessRequestVersion++
            mutableSquadPanel.value = panel.copy(raid = RaidPreparationState())
        }
    }

    fun openRaidPreparation() {
        val panel = mutableSquadPanel.value
        val team = panel.selected ?: return
        if (panel.busy || panel.raid.busy || sessionToken == null) return
        readinessRequestVersion++
        val epoch = sessionEpoch
        mutableSquadPanel.value = panel.copy(raid = RaidPreparationState(squadId = team.id, open = true, busy = true, operation = RaidPreparationOperation.Loading))
        (testScope ?: viewModelScope).launch {
            try {
                val options = authenticated { raidRepository.raidOptions(it, team.id) }
                val saved = authenticated { raidRepository.raidPreparation(it, team.id) }
                val recovered = if (saved == null) recoverClosedRaid(team.id) else null
                val roster = raidRoster(team.id)
                if (epoch == sessionEpoch && mutableSquadPanel.value.selected?.id == team.id)
                    mutableSquadPanel.value = mutableSquadPanel.value.copy(
                        raid = restoredRaidState(team.id, options, roster, saved, recovered))
            } catch (error: ApiFailure) {
                if (epoch != sessionEpoch) return@launch
                if (error.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
                if (mutableSquadPanel.value.selected?.id == team.id)
                    mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = RaidPreparationState(team.id,
                        open = true, message = "读取备战配置失败，请刷新"))
            } catch (_: IOException) {
                if (epoch == sessionEpoch && mutableSquadPanel.value.selected?.id == team.id)
                    mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = RaidPreparationState(team.id,
                        open = true, message = "网络异常，请刷新备战配置"))
            } catch (_: JSONException) {
                if (epoch == sessionEpoch && mutableSquadPanel.value.selected?.id == team.id)
                    mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = RaidPreparationState(team.id,
                        open = true, message = "备战数据格式无效，请刷新"))
            }
        }
    }

    private suspend fun recoverClosedRaid(squadId: String): RaidReadiness? = try {
        // Starting closes the preparation, so GET /raid-preparation returns 404 while readiness still restores the run.
        authenticated { raidRepository.raidReadiness(it, squadId) }
    } catch (error: ApiFailure) {
        if (error.status == 404 && error.errorCode == "raid_preparation_not_found") null else throw error
    }

    private fun restoredRaidState(squadId: String, options: List<RaidOption>, roster: List<SquadMember>,
        saved: RaidPreparation?, recovered: RaidReadiness?): RaidPreparationState =
        raidState(squadId, options, roster, saved ?: recovered?.preparation).copy(readiness = recovered,
            battleTarget = recovered?.runId?.let { BattleTarget(squadId, it) })

    private suspend fun raidRoster(squadId: String): List<SquadMember> {
        val roster = mutableListOf<SquadMember>()
        var page = 1
        do {
            val members = authenticated { squadRepository.members(it, squadId, page) }
            roster += members.items
            page++
            if (!members.hasMore) break
        } while (page <= 10)
        return roster
    }

    private fun raidState(squadId: String, options: List<RaidOption>, roster: List<SquadMember>,
        saved: RaidPreparation?, conflict: Boolean = false): RaidPreparationState {
        val option = if (saved != null)
            options.find { it.templateId == saved.templateId && it.templateVersion == saved.templateVersion }
        else options.firstOrNull { it.selectable }
        return RaidPreparationState(squadId = squadId, open = true, options = options, roster = roster,
            saved = saved, templateId = option?.templateId,
            participantIds = if (saved == null) roster.map { it.membershipId }.toSet()
                else saved.members.map { it.membershipId }.toSet(),
            objective = saved?.objective ?: option?.let { if (it.challenges.isNotEmpty()) "timed-contribution" else it.objectives.firstOrNull() },
            durationMinutes = saved?.durationMinutes ?: option?.duration?.minimum,
            difficulty = saved?.difficulty ?: option?.difficulties?.firstOrNull(),
            conflict = conflict,
            message = if (conflict) "队友已更新配置，请核对后再保存" else null)
    }

    fun openRaidConfiguration(templateId: String) {
        val panel = mutableSquadPanel.value
        val raid = panel.raid
        if (!raid.canEdit(panel.selected?.myRole)) return
        val option = raid.options.firstOrNull { it.templateId == templateId } ?: return
        val next = if (raid.templateId == templateId) raid else raid.copy(
            templateId = templateId, objective = if (option.challenges.isNotEmpty()) "timed-contribution" else option.objectives.firstOrNull(),
            durationMinutes = option.duration.minimum, difficulty = option.difficulties.firstOrNull())
        mutableSquadPanel.value = panel.copy(raid = next.copy(configuring = true, message = null))
    }

    fun closeRaidConfiguration() {
        val panel = mutableSquadPanel.value
        val raid = panel.raid
        if (!raid.configuring || raid.busy) return
        val restored = raidState(raid.squadId ?: return, raid.options, raid.roster, raid.saved)
        mutableSquadPanel.value = panel.copy(raid = restored.copy(readiness = raid.readiness,
            requiresReconfirmation = raid.requiresReconfirmation))
    }

    fun selectRaidOption(templateId: String) {
        val panel = mutableSquadPanel.value
        val raid = panel.raid
        if (!raid.canEdit(panel.selected?.myRole)) return
        val option = raid.options.find { it.templateId == templateId && it.selectable } ?: return
        mutableSquadPanel.value = panel.copy(raid = raid.copy(templateId = templateId,
            objective = if (option.challenges.isNotEmpty()) "timed-contribution" else option.objectives.firstOrNull(), durationMinutes = option.duration.minimum,
            difficulty = option.difficulties.firstOrNull(), message = null))
    }

    fun acknowledgeRaidConflict() {
        val panel = mutableSquadPanel.value
        if (!panel.raid.busy && panel.raid.conflict)
            mutableSquadPanel.value = panel.copy(raid = panel.raid.copy(conflict = false, message = null))
    }

    fun setRaidParticipant(membershipId: String, included: Boolean) {
        val panel = mutableSquadPanel.value
        val raid = panel.raid
        if (!raid.canEdit(panel.selected?.myRole) || raid.roster.none { it.membershipId == membershipId }) return
        mutableSquadPanel.value = panel.copy(raid = raid.copy(participantIds = if (included)
            raid.participantIds + membershipId else raid.participantIds - membershipId, message = null))
    }

    fun setRaidObjective(value: String) {
        val panel = mutableSquadPanel.value
        if (panel.raid.canEdit(panel.selected?.myRole)) mutableSquadPanel.value = panel.copy(raid = panel.raid.copy(objective = value, message = null))
    }

    fun setRaidDuration(value: Int?) {
        val panel = mutableSquadPanel.value
        if (panel.raid.canEdit(panel.selected?.myRole)) mutableSquadPanel.value = panel.copy(raid = panel.raid.copy(durationMinutes = value, message = null))
    }

    fun setRaidDifficulty(value: String) {
        val panel = mutableSquadPanel.value
        if (panel.raid.canEdit(panel.selected?.myRole)) mutableSquadPanel.value = panel.copy(raid = panel.raid.copy(difficulty = value, message = null))
    }

    fun saveRaidPreparation() {
        val panel = mutableSquadPanel.value
        val team = panel.selected ?: return
        val raid = panel.raid
        val option = raid.options.find { it.templateId == raid.templateId } ?: return
        val objective = raid.objective ?: return
        val duration = raid.durationMinutes ?: return
        val difficulty = raid.difficulty ?: return
        if (raid.squadId != team.id || !raid.canSave(team.myRole)) return
        val input = RaidPreparationInput(raid.saved?.preparationId, raid.saved?.version,
            option.templateId, option.templateVersion, raid.participantIds.sorted(), objective, duration, difficulty)
        val epoch = sessionEpoch
        mutableSquadPanel.value = panel.copy(raid = raid.copy(busy = true, operation = RaidPreparationOperation.Saving, message = null, conflict = false))
        (testScope ?: viewModelScope).launch {
            try {
                val saved = authenticated { raidRepository.saveRaidPreparation(it, team.id, input) }
                if (epoch != sessionEpoch || mutableSquadPanel.value.selected?.id != team.id) return@launch
                // Confirm only the revision returned by this save, never another leader's later edit.
                if (raid.configuring && raid.roster.any { it.isMe && it.membershipId in raid.participantIds }) {
                    try {
                        authenticated { raidRepository.chooseRaidParticipation(it, team.id,
                            saved.preparationId, saved.version, true) }
                    } catch (error: Exception) {
                        if (error is kotlinx.coroutines.CancellationException || error is ApiFailure && error.status == 401)
                            throw error
                        // The configuration already exists. Read the actual participant state and allow manual retry.
                    }
                    if (epoch != sessionEpoch || mutableSquadPanel.value.selected?.id != team.id) return@launch
                }
                var readBackOk = true
                val readBack = try { authenticated { raidRepository.raidPreparation(it, team.id) } ?: saved }
                    catch (error: ApiFailure) {
                        if (error.status == 401) throw error
                        readBackOk = false
                        saved
                    } catch (_: IOException) { readBackOk = false; saved }
                if (epoch == sessionEpoch && mutableSquadPanel.value.selected?.id == team.id)
                    mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = raidState(team.id, raid.options,
                        raid.roster, readBack).copy(requiresReconfirmation = raid.saved != null, message = if (!readBackOk)
                            "配置已保存，请刷新准备状态" else null))
                if (epoch == sessionEpoch && continuityRepository != null) refreshSelectedRaidLobby()
            } catch (error: ApiFailure) {
                if (epoch != sessionEpoch) return@launch
                if (error.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
                if (mutableSquadPanel.value.selected?.id != team.id) return@launch
                if (error.errorCode == "raid_preparation_stale") {
                    try {
                        val current = authenticated { raidRepository.raidPreparation(it, team.id) }
                        val options = authenticated { raidRepository.raidOptions(it, team.id) }
                        val roster = raidRoster(team.id)
                        if (epoch != sessionEpoch || mutableSquadPanel.value.selected?.id != team.id) return@launch
                        mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = raidState(team.id, options,
                            roster, current, conflict = true).copy(requiresReconfirmation = true))
                    } catch (readError: Exception) {
                        if (readError is kotlinx.coroutines.CancellationException) throw readError
                        if (epoch != sessionEpoch || mutableSquadPanel.value.selected?.id != team.id) return@launch
                        if (readError is ApiFailure && readError.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
                        mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = raid.copy(busy = false,
                            conflict = true, message = "配置已变化，请刷新后再编辑"))
                    }
                } else mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = raid.copy(busy = false,
                    message = when (error.errorCode) {
                        "leader_required" -> "仅队长可以保存，请刷新小队权限"
                        "raid_template_unavailable" -> "副本选项已变化，请刷新后重选"
                        "raid_requirements_not_met" -> "参战人数或等级不足，请重新选择成员"
                        "invalid_participant_scope" -> "参战成员已变化，请刷新后重选"
                        "invalid_raid_configuration" -> "目标、时长或难度无效，请刷新选项"
                        else -> "保存失败，请刷新核对"
                    }))
            } catch (_: IOException) {
                if (epoch == sessionEpoch && mutableSquadPanel.value.selected?.id == team.id)
                    mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = raid.copy(busy = false,
                        message = "网络异常，保存结果未确认，请刷新核对后再操作"))
            } catch (_: JSONException) {
                if (epoch == sessionEpoch && mutableSquadPanel.value.selected?.id == team.id)
                    mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = raid.copy(busy = false,
                        message = "保存回执无效，请刷新服务器配置核对结果"))
            }
        }
    }

    fun loadSquadMembers(page: Int = 1) {
        val team = mutableSquadPanel.value.selected ?: return
        squadAction {
            val members = authenticated { squadRepository.members(it, team.id, page) }
            mutableSquadPanel.value.copy(busy = false, members = members, message = null)
        }
    }

    fun askSquadMemberAction(type: String?, member: SquadMember? = null) {
        val panel = mutableSquadPanel.value
        val team = panel.selected ?: return
        if (panel.busy) return
        if (type == null) {
            mutableSquadPanel.value = panel.copy(memberAction = null)
            return
        }
        val target = member ?: return
        val permitted = when (type) {
            "leave" -> target.isMe && team.myRole == "Member"
            "remove", "transfer" -> team.myRole == "Leader" && !target.isMe && target.role == "Member"
            else -> false
        }
        if (permitted) mutableSquadPanel.value = panel.copy(memberAction = SquadMemberAction(type,
            target.membershipId, target.nickname?.ifBlank { null } ?: "该成员"))
    }

    fun confirmSquadMemberAction() {
        val panel = mutableSquadPanel.value
        val team = panel.selected ?: return
        val action = panel.memberAction ?: return
        val target = panel.members.items.find { it.membershipId == action.membershipId } ?: return
        val permitted = when (action.type) {
            "leave" -> target.isMe && team.myRole == "Member"
            "remove", "transfer" -> team.myRole == "Leader" && !target.isMe && target.role == "Member"
            else -> false
        }
        if (!permitted) return
        val epoch = sessionEpoch
        mutableSquadPanel.value = panel.copy(busy = true, memberAction = null, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                authenticated { token -> when (action.type) {
                    "leave" -> squadRepository.leaveSquad(token, team.id, action.membershipId)
                    "remove" -> squadRepository.removeSquadMember(token, team.id, action.membershipId)
                    else -> squadRepository.transferSquadLeadership(token, team.id, action.membershipId)
                } }
                if (epoch != sessionEpoch) return@launch
                val page = authenticated { squadRepository.squads(it, panel.page.page) }
                if (action.type == "leave") {
                    mutableSquadPanel.value = SquadPanelState(open = true, page = page,
                        leaderNames = readLeaders(page, panel.leaderNames), message = null)
                } else {
                    val updated = authenticated { squadRepository.squad(it, team.id) }
                    val members = authenticated { squadRepository.members(it, team.id, panel.members.page) }
                    val invitation = if (updated.myRole == "Leader") try {
                        authenticated { squadRepository.currentInvitation(it, team.id) }
                    } catch (error: ApiFailure) {
                        if (error.status == 404) null else throw error
                    } else null
                    mutableSquadPanel.value = panel.copy(busy = false, memberAction = null, page = page,
                        selected = updated, members = members, invitation = invitation,
                        leaderNames = panel.leaderNames + (team.id to
                            (members.items.firstOrNull { it.role == "Leader" }?.nickname?.ifBlank { null } ?: "未设置昵称")),
                        message = null)
                }
            } catch (error: ApiFailure) {
                if (epoch != sessionEpoch) return@launch
                if (error.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
                val message = when (error.errorCode) {
                    "leader_required" -> "队长权限已变化，请刷新后重试"
                    "leader_must_transfer" -> "队长须先转让队长身份才能离队"
                    "target_must_be_member" -> "目标已不再是普通成员，请刷新"
                    "membership_not_found" -> "成员已不在小队，请刷新"
                    "squad_not_found" -> "小队已不存在，请返回大厅刷新"
                    "invalid_membership_id" -> "成员信息已变化，请刷新"
                    else -> "成员操作失败，请刷新后重试"
                }
                val refreshed = try {
                    val latest = authenticated { squadRepository.squad(it, team.id) }
                    val members = authenticated { squadRepository.members(it, team.id, panel.members.page) }
                    panel.copy(busy = false, memberAction = null, selected = latest, members = members,
                        invitation = if (latest.myRole == "Leader") panel.invitation else null, message = message)
                } catch (_: Exception) { panel.copy(busy = false, memberAction = null, message = message) }
                if (epoch == sessionEpoch) mutableSquadPanel.value = refreshed
            } catch (_: IOException) {
                if (epoch == sessionEpoch) mutableSquadPanel.value = panel.copy(busy = false, memberAction = null,
                    message = "网络异常，结果未确认，请刷新小队资料")
            } catch (_: JSONException) {
                if (epoch == sessionEpoch) mutableSquadPanel.value = panel.copy(busy = false, memberAction = null,
                    message = "小队资料格式异常，请刷新")
            }
        }
    }

    fun createSquadInvitation() {
        val panel = mutableSquadPanel.value
        val team = panel.selected ?: return
        if (team.myRole != "Leader") return
        val requestId = panel.pendingInvitationRequestId ?: UUID.randomUUID()
        mutableSquadPanel.value = panel.copy(pendingInvitationRequestId = requestId)
        squadAction {
            val invite = authenticated { squadRepository.createInvitation(it, team.id, requestId) }
            mutableSquadPanel.value.copy(busy = false, invitation = invite, pendingInvitationRequestId = null,
                message = null)
        }
    }

    fun revokeSquadInvitation() {
        val panel = mutableSquadPanel.value
        val team = panel.selected ?: return
        val invite = panel.invitation ?: return
        if (team.myRole != "Leader") return
        squadAction {
            val revoked = authenticated { squadRepository.revokeInvitation(it, team.id, invite.id) }
            mutableSquadPanel.value.copy(busy = false, invitation = revoked, pendingInvitationRequestId = null,
                message = null)
        }
    }

    fun updateJoinCode(code: String) {
        val panel = mutableSquadPanel.value
        if (!panel.busy) mutableSquadPanel.value = panel.copy(joinCode = code, preview = null,
            pendingJoinRequestId = null, message = null)
    }

    fun previewSquadInvitation() {
        val code = mutableSquadPanel.value.joinCode.trim()
        if (code.isBlank()) return
        squadAction {
            val preview = authenticated { squadRepository.previewInvitation(it, code) }
            mutableSquadPanel.value.copy(busy = false, preview = preview, pendingJoinRequestId = null,
                message = null)
        }
    }

    fun joinSquad() {
        val panel = mutableSquadPanel.value
        val preview = panel.preview ?: return
        val code = panel.joinCode.trim()
        if (code.isBlank()) return
        val requestId = panel.pendingJoinRequestId ?: UUID.randomUUID()
        mutableSquadPanel.value = panel.copy(pendingJoinRequestId = requestId)
        squadAction {
            val joinedId = authenticated { squadRepository.joinSquad(it, code, requestId) }
            val team = authenticated { squadRepository.squad(it, joinedId) }
            val members = authenticated { squadRepository.members(it, joinedId) }
            val page = authenticated { squadRepository.squads(it, 1) }
            SquadPanelState(open = true, page = page, selected = team, members = members,
                leaderNames = readLeaders(page, panel.leaderNames + (team.id to
                    (members.items.firstOrNull { it.role == "Leader" }?.nickname?.ifBlank { null } ?: "未设置昵称"))),
                message = null)
        }
    }

    fun saveSquad(changes: SquadInfo) {
        val current = mutableSquadPanel.value.page
        val original = mutableSquadPanel.value.selected?.takeIf { it.id == changes.id }
            ?: current.items.find { it.id == changes.id } ?: return
        if (!original.canEdit || original.version != changes.version || !changes.validSettings()) return
        val epoch = sessionEpoch
        squadAction {
            authenticated { squadRepository.updateSquad(it, changes) }
            if (sessionEpoch != epoch) throw ApiFailure(401)
            val saved = authenticated { squadRepository.squad(it, changes.id) }
            val items = current.items.map { if (it.id == saved.id) saved else it }
            mutableSquadPanel.value.copy(open = true, busy = false, page = current.copy(items = items),
                selected = if (mutableSquadPanel.value.selected?.id == saved.id) saved else mutableSquadPanel.value.selected,
                message = null)
        }
    }

    fun askDisband(id: String?) {
        val panel = mutableSquadPanel.value
        if (!panel.busy && (id == null || panel.disbandTarget(id) != null))
            mutableSquadPanel.value = panel.copy(confirmId = id)
    }

    fun confirmDisband() {
        val panel = mutableSquadPanel.value
        val team = panel.disbandTarget(panel.confirmId) ?: return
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
            else SquadPanelState(open = true, page = updated, message = null,
                leaderNames = readLeaders(updated, panel.leaderNames))
        }
    }

    private fun squadAction(action: suspend () -> SquadPanelState) {
        checkInReturnController.interrupt()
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
                    error.errorCode in setOf("invitation_expired", "invitation_revoked", "invitation_unavailable") ->
                        panel.copy(preview = null, pendingJoinRequestId = null, message = "邀请码已失效，请向队长索取新码")
                    error.errorCode == "invitation_not_found" ->
                        panel.copy(preview = null, pendingJoinRequestId = null, message = "邀请码无效，请检查后重新输入")
                    error.errorCode == "squad_full" ->
                        panel.copy(preview = null, pendingJoinRequestId = null, message = "小队已满，请返回并联系队长")
                    error.errorCode == "already_squad_member" ->
                        panel.copy(preview = null, pendingJoinRequestId = null, message = "你已在该小队，请刷新列表")
                    error.errorCode == "squad_request_conflict" ->
                        panel.copy(pendingCreateRequestId = null, pendingJoinRequestId = null,
                            message = "请核对操作结果后重试")
                    error.status == 429 -> panel.copy(message = "操作过于频繁，请稍后重试")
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

    fun closeLedgerRecord() {
        ledgerRecordRequestVersion++
        mutableLedgerRecord.value = LedgerRecordState()
    }

    fun retryLedgerRecord() { mutableLedgerRecord.value.entryId?.let(::openLedgerRecord) }

    fun openLedgerRecord(entryId: String) {
        val item = mutableActionPointLedger.value.items.firstOrNull { it.id == entryId } ?: return
        if (!ledgerRowContent(item).canOpenRecord || sessionToken == null || logoutInProgress) return
        val checkInId = item.source?.checkInId ?: return
        val epoch = sessionEpoch
        val request = ++ledgerRecordRequestVersion
        mutableLedgerRecord.value = LedgerRecordState(entryId = entryId, loading = true)
        (testScope ?: viewModelScope).launch {
            fun current() = epoch == sessionEpoch && request == ledgerRecordRequestVersion
            try {
                val original = authenticated { planRepository.checkInDetail(it, checkInId) }
                if (current()) mutableLedgerRecord.value = LedgerRecordState(entryId, record = original)
            } catch (error: ApiFailure) {
                if (!current()) return@launch
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableLedgerRecord.value = LedgerRecordState(entryId, message =
                    if (error.status == 404) "原打卡记录不存在或已无法访问" else "原记录读取失败，请重试")
            } catch (_: IOException) {
                if (current()) mutableLedgerRecord.value = LedgerRecordState(entryId, message = "网络异常，请重试")
            } catch (_: JSONException) {
                if (current()) mutableLedgerRecord.value = LedgerRecordState(entryId, message = "原记录数据无效，请重试")
            }
        }
    }

    fun loadActionPointLedger(loadMore: Boolean = false) {
        val previous = mutableActionPointLedger.value
        if (sessionToken == null || logoutInProgress || previous.loading ||
            (loadMore && (!previous.loaded || !previous.hasMore))) return
        val epoch = sessionEpoch
        val request = ++ledgerRequestVersion
        val page = if (loadMore) previous.page + 1 else 1
        mutableActionPointLedger.value = previous.copy(loading = true, message = null)
        (testScope ?: viewModelScope).launch {
            fun current() = epoch == sessionEpoch && request == ledgerRequestVersion && !logoutInProgress
            try {
                val response = authenticated { planRepository.actionPointLedger(it, page, 20) }
                if (!current()) return@launch
                val items = response.items.map { it.toListItem() }
                mutableActionPointLedger.value = ActionPointLedgerState(
                    items = (if (loadMore) previous.items + items else items).distinctBy { it.id },
                    loaded = true, page = response.page, hasMore = response.hasMore)
            } catch (error: ApiFailure) {
                if (!current()) return@launch
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableActionPointLedger.value = previous.copy(message = "流水加载失败，请重试", retryLoadMore = loadMore)
            } catch (_: IOException) {
                if (current()) mutableActionPointLedger.value = previous.copy(message = "网络异常，流水加载失败，请重试", retryLoadMore = loadMore)
            } catch (_: JSONException) {
                if (current()) mutableActionPointLedger.value = previous.copy(message = "流水数据无效，请重试", retryLoadMore = loadMore)
            }
        }
    }

    fun closeBattleEntry() {
        val panel = mutableSquadPanel.value
        mutableSquadPanel.value = panel.copy(raid = if (continuityRepository != null && panel.lobby?.phase != "preparing")
            RaidPreparationState() else panel.raid.copy(battleTarget = null, battleEntryDismissed = true))
    }

    fun enterCurrentRaid() {
        val panel = mutableSquadPanel.value
        val id = panel.selected?.id ?: return
        val runId = panel.raid.readiness?.runId ?: return
        if (!panel.raid.busy) mutableSquadPanel.value = panel.copy(
            raid = panel.raid.copy(battleTarget = BattleTarget(id, runId), battleEntryDismissed = false))
    }

    fun startRaid() {
        val panel = mutableSquadPanel.value
        val team = panel.selected ?: return
        val raid = panel.raid
        val saved = raid.saved ?: return
        if (team.myRole != "Leader" || !raid.open || raid.busy || raid.startUncertain || raid.conflict ||
            raid.readiness?.canStart != true || sessionToken == null || logoutInProgress) return
        // A draft is not the configuration the members confirmed.
        val option = raid.options.find { it.templateId == raid.templateId }
        if (option != null && raid.hasChanges(option)) return
        val epoch = sessionEpoch
        val request = ++readinessRequestVersion
        mutableSquadPanel.value = panel.copy(raid = raid.copy(busy = true, starting = true, operation = RaidPreparationOperation.Starting, message = null))
        (testScope ?: viewModelScope).launch {
            fun current() = epoch == sessionEpoch && request == readinessRequestVersion &&
                mutableSquadPanel.value.selected?.id == team.id && mutableSquadPanel.value.raid.open
            fun publish(latest: com.habitraid.app.data.RaidReadiness, message: String?) {
                if (!current()) return
                val changed = latest.preparation.preparationId != saved.preparationId || latest.preparation.version != saved.version
                val next = if (changed) raidState(team.id, raid.options, raid.roster, latest.preparation)
                    else mutableSquadPanel.value.raid.copy(saved = latest.preparation)
                mutableSquadPanel.value = mutableSquadPanel.value.copy(raid = next.copy(
                    busy = false, starting = false, operation = null, startUncertain = false, readiness = latest,
                    requiresReconfirmation = changed || raid.requiresReconfirmation,
                    battleTarget = latest.runId?.let { BattleTarget(team.id, it) }, battleEntryDismissed = false, message = message))
                if (latest.runId != null && continuityRepository != null) refreshSelectedRaidLobby()
            }
            suspend fun recover(uncertain: Boolean, reason: String) {
                if (!current()) return
                mutableSquadPanel.value = mutableSquadPanel.value.copy(raid =
                    mutableSquadPanel.value.raid.copy(startUncertain = uncertain, operation = RaidPreparationOperation.RecoveringStart, message = "正在查询当前场次"))
                try {
                    val latest = authenticated { raidRepository.raidReadiness(it, team.id) }
                    publish(latest, if (latest.runId != null) null else "$reason；当前未查到场次，请核对后操作")
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (!current()) return
                    if (error is ApiFailure && error.status == 401) { clearSession("登录已失效，请重新登录"); return }
                    mutableSquadPanel.value = mutableSquadPanel.value.copy(raid =
                        mutableSquadPanel.value.raid.copy(busy = false, starting = false, operation = null, readiness = null,
                            startUncertain = uncertain, message = "$reason；查询失败，请先查询当前场次"))
                }
            }
            var submitted = false
            try {
                // Every start, including a re-entry after timeout, first checks for an existing run.
                val latest = authenticated { raidRepository.raidReadiness(it, team.id) }
                if (!current()) return@launch
                if (latest.runId != null) { publish(latest, null); return@launch }
                if (latest.preparation.preparationId != saved.preparationId || latest.preparation.version != saved.version) {
                    publish(latest, "配置已更新，请核对并重新确认后启动"); return@launch
                }
                if (!latest.canStart) { publish(latest, "当前不满足启动条件，请刷新并核对成员确认状态"); return@launch }
                submitted = true
                val receipt = authenticated { raidRepository.startRaid(it, team.id, saved.preparationId, saved.version) }
                if (!current()) return@launch
                if (receipt.preparationId != saved.preparationId || receipt.version != saved.version || receipt.runId.isBlank())
                    throw JSONException("Unexpected start receipt")
                // Only pass the run identity. Opening HP is not a live battle snapshot.
                mutableSquadPanel.value = mutableSquadPanel.value.copy(raid =
                    mutableSquadPanel.value.raid.copy(busy = false, starting = false, operation = null, startUncertain = false,
                        readiness = null, battleTarget = BattleTarget(team.id, receipt.runId), battleEntryDismissed = false, message = null))
                if (continuityRepository != null) refreshSelectedRaidLobby()
            } catch (error: ApiFailure) {
                if (!current()) return@launch
                if (error.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
                recover(submitted && error.status >= 500, if(error.status==403)"仅队长可以启动副本，请刷新小队身份" else "启动未完成，请刷新重试")
            } catch (_: IOException) {
                recover(submitted, if (submitted) "启动结果未知" else "启动前检查失败")
            } catch (_: JSONException) {
                recover(submitted, if (submitted) "启动回执无效，结果未知" else "启动前数据无效")
            }
        }
    }

    fun onForeground() {
        if (mutableHabitDetail.value.plan?.method == "timed" && !mutableHabitDetail.value.busy) refreshTimer()
        battleMonitor.resume()
        reportController.resume();refreshRaidReportNotices()
        if (continuityRepository != null) {
            refreshRaidHome()
            if (mutableSquadPanel.value.selected != null) refreshSelectedRaidLobby()
        } else if (mutableSquadPanel.value.raid.open) refreshRaidReadiness()
    }

    fun refreshRaidReadiness() {
        if (continuityRepository != null) refreshSelectedRaidLobby() else updateRaidParticipation(null)
    }

    fun chooseRaidParticipation(participating: Boolean) = updateRaidParticipation(participating)

    private fun updateRaidParticipation(participating: Boolean?) {
        val panel = mutableSquadPanel.value
        val team = panel.selected ?: return
        val raid = panel.raid
        if (!raid.open || raid.busy || sessionToken == null || logoutInProgress) return
        val saved = raid.saved ?: return
        if (participating != null && (raid.readiness?.canChoose != true || raid.startUncertain || raid.conflict ||
                raid.hasChanges(raid.options.find { it.templateId == raid.templateId }))) return
        val epoch = sessionEpoch
        val request = ++readinessRequestVersion
        mutableSquadPanel.value = panel.copy(raid = raid.copy(busy = true, readiness = null, message = null,
            operation = when (participating) { true -> RaidPreparationOperation.Confirming
                false -> RaidPreparationOperation.Cancelling; null -> RaidPreparationOperation.Refreshing }))
        (testScope ?: viewModelScope).launch {
            fun current() = epoch == sessionEpoch && request == readinessRequestVersion &&
                mutableSquadPanel.value.selected?.id == team.id && mutableSquadPanel.value.raid.open
            fun failed(message: String) {
                if (current()) mutableSquadPanel.value = mutableSquadPanel.value.copy(
                    raid = raid.copy(busy = false, readiness = null, message = message))
            }
            suspend fun readBack(reconfirmation: Boolean = false) {
                val latest = authenticated { raidRepository.raidReadiness(it, team.id) }
                if (!current()) return
                val changed = latest.preparation.preparationId != saved.preparationId ||
                    latest.preparation.version != saved.version
                val latestRoster = if (changed) raidRoster(team.id) else raid.roster
                if (!current()) return
                val next = if (changed) raidState(team.id, raid.options, latestRoster, latest.preparation)
                    else mutableSquadPanel.value.raid.copy(saved = latest.preparation, busy = false, operation = null)
                mutableSquadPanel.value = mutableSquadPanel.value.copy(
                    raid = next.copy(
                        readiness = latest, startUncertain = false, operation = null,
                        requiresReconfirmation = changed || reconfirmation || raid.requiresReconfirmation,
                        battleTarget = if (raid.battleEntryDismissed) null else latest.runId?.let { BattleTarget(team.id, it) },
                        battleEntryDismissed = raid.battleEntryDismissed,
                        message = if (changed || reconfirmation)
                            "配置已更新，请核对最新配置并重新确认参战" else null))
            }
            try {
                if (participating != null) {
                    authenticated { raidRepository.chooseRaidParticipation(it, team.id,
                        saved.preparationId, saved.version, participating) }
                    if (!current()) return@launch
                }
                readBack()
            } catch (error: ApiFailure) {
                if (!current()) return@launch
                if (error.status == 401) { clearSession("登录已失效，请重新登录"); return@launch }
                if (error.errorCode in setOf("raid_reconfirmation_required", "raid_preparation_stale")) {
                    try { readBack(reconfirmation = true) }
                    catch (readError: Exception) {
                        if (readError is kotlinx.coroutines.CancellationException) throw readError
                        if (current() && readError is ApiFailure && readError.status == 401)
                            clearSession("登录已失效，请重新登录")
                        else failed("配置已更新，读取失败，请刷新后重新确认")
                    }
                } else failed("备战状态未确认，请刷新重试")
            } catch (_: IOException) {
                failed("网络异常，备战状态未确认，请刷新重试")
            } catch (_: JSONException) {
                failed("备战数据无效，请刷新重试")
            }
        }
    }

    fun refreshProfile() {
        checkInReturnController.interrupt()
        if(inventoryRepository!=null){refreshProfileInventory();return}
        if (sessionToken == null) return
        val epoch = sessionEpoch
        if (mutableState.value.busy) return
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val profile = authenticated { refreshedToken -> repository.profileShowcase(refreshedToken) }
                if (sessionEpoch == epoch && sessionToken != null) {
                    val current = mutableState.value
                    mutableState.value = if (profile.email == current.email)
                        current.copy(busy = false, showcase = profile)
                    else current.copy(busy = false, message = "读取资料失败，请重试")
                }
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

    fun updateProfile(nickname: String, avatar: String) {
        val owner = mutableState.value.email ?: return
        if (sessionToken == null || mutableState.value.busy || logoutInProgress) return
        val epoch = sessionEpoch
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                authenticated { token -> repository.updateProfile(token, nickname.trim().ifBlank { null }, avatar.trim().ifBlank { null }) }
                // The PUT has completed. A failed GET must only retry the read,
                // never send a second write or replace a different account's profile.
                val profile = try {
                    authenticated { token -> repository.profileShowcase(token) }.takeIf { it.email == owner }
                } catch (error: ApiFailure) {
                    if (error.status == 401) throw error
                    null
                } catch (_: IOException) { null }
                  catch (_: JSONException) { null }
                val current = mutableState.value
                if (epoch == sessionEpoch && sessionToken != null && current.email == owner) {
                    mutableState.value = current.copy(busy = false,
                        showcase = profile ?: current.showcase,
                        profileSaveVersion = current.profileSaveVersion + 1,
                        message = if (profile == null) PROFILE_SAVED_PENDING_READ else null)
                    refreshProfileInventory()
                }
            } catch (error: ApiFailure) {
                if (epoch != sessionEpoch || sessionToken == null) return@launch
                if (error.status == 401) clearSession("登录已失效，请重新登录")
                else mutableState.value = mutableState.value.copy(busy = false, message = when (error.errorCode) {
                    "nickname_taken" -> "昵称已被使用"
                    "invalid_nickname" -> "昵称须为 2–20 个字符"
                    "invalid_avatar" -> "头像资源格式无效"
                    else -> "资料保存失败，请重试"
                })
            } catch (_: IOException) {
                if (epoch == sessionEpoch && sessionToken != null)
                    mutableState.value = mutableState.value.copy(busy = false, message = "无法连接服务，请重试")
            } catch (_: JSONException) {
                if (epoch == sessionEpoch && sessionToken != null)
                    mutableState.value = mutableState.value.copy(busy = false, message = "资料读取失败，请刷新后核对")
            }
        }
    }

    fun setMessage(message: String) {
        mutableState.value = mutableState.value.copy(message = message)
    }

    fun clearMessage() {
        if (!mutableState.value.busy) {
            mutableState.value = mutableState.value.copy(message = null, registrationSucceeded = false)
        }
    }
    fun clearRecentAwards() {
        mutableHabitList.value = mutableHabitList.value.copy(recentAwards = emptyMap())
    }
}
