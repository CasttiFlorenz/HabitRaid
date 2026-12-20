package com.habitraid.app

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import android.os.Bundle
import android.os.Build
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import com.habitraid.app.ui.RaidHistoryPanel
import com.habitraid.app.ui.RaidHistoryState
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.habitraid.app.ui.AppIcon
import com.habitraid.app.ui.AppSymbol
import com.habitraid.app.ui.AppBrandHeader
import com.habitraid.app.ui.AppBadge
import com.habitraid.app.ui.AppTone
import com.habitraid.app.ui.AppSectionTitle
import com.habitraid.app.ui.HabitGroup
import com.habitraid.app.ui.HabitRecordLink
import com.habitraid.app.ui.CheckInHistoryCard
import com.habitraid.app.ui.PlanEditor
import com.habitraid.app.ui.durationLabel
import com.habitraid.app.ui.HabitNameField
import com.habitraid.app.ui.FocusTimerPage
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.habitraid.app.ui.ledgerRowContent
import androidx.compose.ui.focus.onFocusChanged
import com.habitraid.app.ui.AppEmptyState
import com.habitraid.app.ui.AppDisclosure
import com.habitraid.app.ui.appBackTarget
import com.habitraid.app.ui.AppBackTarget
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.habitraid.app.ui.HomeViewModel
import com.habitraid.app.ui.ProfileGrowthCard
import com.habitraid.app.ui.HomeProfileHeader
import com.habitraid.app.ui.AppPageHeader
import com.habitraid.app.ui.ProfileEditor
import com.habitraid.app.ui.beijingTime
import com.habitraid.app.ui.AppRefreshButton
import com.habitraid.app.ui.ActionPointLedgerPanel
import com.habitraid.app.ui.SquadSettingsPanel
import com.habitraid.app.ui.RaidLobbyPanel
import com.habitraid.app.ui.RegistrationRules
import com.habitraid.app.ui.HabitNameRules
import com.habitraid.app.ui.HabitHomeCardView
import com.habitraid.app.ui.HabitRaidTheme
import com.habitraid.app.ui.RaidHomePanel
import com.habitraid.app.ui.RaidCheckInReturnPanel
import com.habitraid.app.ui.RaidReportPanel
import com.habitraid.app.ui.LogoutNotice
import com.habitraid.app.ui.ProfileInventoryPanel
import com.habitraid.app.ui.RaidReportStage
import com.habitraid.app.data.AndroidRaidReportNoticeStore
import com.habitraid.app.data.AndroidRaidSelectionStore
import com.habitraid.app.data.AndroidRaidActionStore
import com.habitraid.app.data.KeystoreSessionStore
import com.habitraid.app.data.AndroidHabitReminderScheduler
import com.habitraid.app.data.HabitReminder
import com.habitraid.app.data.toListItem

class MainActivity : ComponentActivity() {
    private val model: HomeViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                HomeViewModel(sessionStore = KeystoreSessionStore(applicationContext),
                    reminderScheduler = AndroidHabitReminderScheduler(applicationContext),
                    raidSelectionStore = AndroidRaidSelectionStore(applicationContext),
                    raidActionStore = AndroidRaidActionStore(applicationContext),
                    reportNoticeStore = AndroidRaidReportNoticeStore(applicationContext)) as T
        }
    }

    override fun onResume() {
        super.onResume()
        model.onForeground()
    }

    override fun onPause() {
        model.onBackground()
        super.onPause()
    }

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT),
            navigationBarStyle=SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT))
        model.restoreSession()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val habitForm by model.habitForm.collectAsStateWithLifecycle()
            val habitList by model.habitList.collectAsStateWithLifecycle()
            val squadPanel by model.squadPanel.collectAsStateWithLifecycle()
            val raidHome by model.raidHome.collectAsStateWithLifecycle()
            val raidReport by model.raidReport.collectAsStateWithLifecycle()
            val raidReportInbox by model.raidReportInbox.collectAsStateWithLifecycle()
            val profileInventory by model.profileInventory.collectAsStateWithLifecycle()
            val raidCheckInReturn by model.raidCheckInReturn.collectAsStateWithLifecycle()
            val habitDetail by model.habitDetail.collectAsStateWithLifecycle()
            val rawRaidHistory by model.raidHistory.collectAsStateWithLifecycle()
            val raidHistory = rawRaidHistory.takeIf { it.owner == state.email } ?: RaidHistoryState()
            val raidHistoryScroll = key(state.email) { rememberLazyListState() }
            val ledgerState by model.actionPointLedger.collectAsStateWithLifecycle()
            val ledgerRecord by model.ledgerRecord.collectAsStateWithLifecycle()
            var permissionOwner by rememberSaveable { mutableStateOf<String?>(null) }
            var permissionHabit by rememberSaveable { mutableStateOf<String?>(null) }
            var permissionTime by rememberSaveable { mutableStateOf<String?>(null) }
            val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                val time = permissionTime
                if (time != null && permissionOwner == state.email && permissionHabit == model.habitDetail.value.habit?.id) {
                    model.saveHabitReminder(HabitReminder(true, time))
                }
                permissionTime = null
                permissionHabit = null
                permissionOwner = null
            }
            var email by rememberSaveable { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var code by remember { mutableStateOf("") }
            var secondsLeft by remember { mutableIntStateOf(0) }
            var confirmation by remember { mutableStateOf("") }
            var registering by rememberSaveable { mutableStateOf(false) }
            var recovering by rememberSaveable { mutableStateOf(false) }
            var deletionView by rememberSaveable { mutableStateOf(false) }
            var profileEditing by rememberSaveable { mutableStateOf(false) }
            var editOwner by rememberSaveable { mutableStateOf<String?>(null) }
            var editVersion by rememberSaveable { mutableIntStateOf(0) }
            var profileViewing by rememberSaveable { mutableStateOf(false) }
            var recordsViewing by rememberSaveable { mutableStateOf(false) }
            var ledgerViewing by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(ledgerViewing) {
                if (ledgerViewing) model.loadActionPointLedger()
            }
            var raidEntry by rememberSaveable { mutableStateOf(false) }
            var nickname by rememberSaveable { mutableStateOf("") }
            var avatar by rememberSaveable { mutableStateOf("") }
            var resetToken by remember { mutableStateOf(intent?.data?.fragment?.removePrefix("token=") ?: "") }
            var creatingHabit by rememberSaveable { mutableStateOf(false) }
            var editingHabitPlan by rememberSaveable { mutableStateOf(false) }
            var showingHistory by rememberSaveable { mutableStateOf(false) }
            var previousHabitId by rememberSaveable { mutableStateOf<String?>(null) }
            var historyEntryId by rememberSaveable { mutableStateOf<String?>(null) }
            var showHabitSettings by rememberSaveable(habitDetail.habit?.id){mutableStateOf(false)}
            var confirmingHabitDelete by remember { mutableStateOf(false) }
            var agentPreferences by rememberSaveable { mutableStateOf("") }
            var habitAgentPreferences by rememberSaveable { mutableStateOf("") }
            var previousSignedInEmail by rememberSaveable { mutableStateOf<String?>(null) }
            val returnToCheckIns = {
                profileViewing = false; recordsViewing = false; ledgerViewing = false
                raidEntry = false; creatingHabit = false; profileEditing = false
                model.returnToCheckIns()
            }
            LaunchedEffect(state.email,state.restoring) {
                if (!state.restoring && previousSignedInEmail != null && state.email != previousSignedInEmail) {
                    email = ""
                    password = ""
                    code = ""
                    confirmation = ""
                    registering = false
                    recovering = false
                    resetToken = ""
                    deletionView = false
                    profileEditing = false
                    profileViewing = false
                    recordsViewing = false
                    ledgerViewing = false
                    raidEntry = false
                    creatingHabit = false
                    editingHabitPlan = false
                    agentPreferences = "";habitAgentPreferences="";nickname="";avatar="";historyEntryId=null
                }
                if(!state.restoring)previousSignedInEmail = state.email
            }
            BackHandler(enabled = !state.restoring && state.email == null && !registering && !recovering) { finish() }
            BackHandler(enabled = !raidHistory.open && !squadPanel.open && (habitDetail.habit!=null || ledgerViewing || recordsViewing || profileViewing || profileEditing || creatingHabit || deletionView || registering || recovering)) {
                when(appBackTarget(state.busy || habitDetail.busy || habitForm.saving,habitDetail.habit!=null,showingHistory,editingHabitPlan,
                    settings=showHabitSettings,profileEditor=profileEditing,accountSettings=deletionView,authForm=registering || recovering,fromRecords=recordsViewing)) {
                    AppBackTarget.Blocked -> Unit
                    AppBackTarget.History -> showingHistory=false
                    AppBackTarget.Plan -> editingHabitPlan=false
                    AppBackTarget.HabitSettings -> showHabitSettings=false
                    AppBackTarget.Habit -> model.closeHabit()
                    AppBackTarget.Profile -> {profileEditing=false;deletionView=false;profileViewing=true}
                    AppBackTarget.Login -> {
                        registering = false
                        recovering = false
                        resetToken = ""
                        password = ""
                        confirmation = ""
                        code = ""
                        model.clearMessage()
                    }
                    AppBackTarget.Home -> {recordsViewing=false;ledgerViewing=false;profileViewing=false;creatingHabit=false;model.closeLedgerRecord()}
                }
            }
            LaunchedEffect(habitForm.saved) {
                if (habitForm.saved) {
                    creatingHabit = false
                    model.clearHabitForm()
                }
            }
            LaunchedEffect(profileEditing, state.email, state.profileSaveVersion, state.busy) {
                if (profileEditing && !state.busy && state.email != null && editOwner == state.email &&
                    state.profileSaveVersion > editVersion) {
                    profileEditing = false
                    profileViewing = true
                }
            }
            val logoutNotice = state.message == "已退出登录" && state.email == null
            LaunchedEffect(state.message, logoutNotice) {
                if (logoutNotice) {
                    delay(2_000)
                    model.clearMessage()
                } else if (state.message == "习惯已保存" || state.message == "资料已保存") {
                    delay(3_000)
                    model.clearMessage()
                }
            }
            LaunchedEffect(state.email, creatingHabit) {
                if (state.email != null && !creatingHabit) {
                    model.refreshHabits()
                    model.refreshProfile()
                    model.refreshRaidHome()
                }
            }
            LaunchedEffect(habitDetail.habit?.id) {
                if(previousHabitId!=habitDetail.habit?.id) {
                editingHabitPlan = false
                showingHistory = false
                habitAgentPreferences = ""
                confirmingHabitDelete = false
                previousHabitId=habitDetail.habit?.id
                }
            }
            LaunchedEffect(habitDetail.habit?.id,habitDetail.busy) {
                if(historyEntryId!=null && historyEntryId==habitDetail.habit?.id && !habitDetail.busy) {
                    showingHistory=true;historyEntryId=null;model.loadHistory()
                }
            }
            LaunchedEffect(email, state.codeSentTo, state.codeSentAtMillis) {
                if (!email.trim().equals(state.codeSentTo, ignoreCase = true)) {
                    secondsLeft = 0
                    return@LaunchedEffect
                }
                val expiresAt = state.codeSentAtMillis + 60_000
                do {
                    val remaining = expiresAt - System.nanoTime() / 1_000_000
                    secondsLeft = ((remaining + 999) / 1000).coerceAtLeast(0).toInt()
                    if (secondsLeft > 0) delay(1_000)
                } while (secondsLeft > 0)
            }
            LaunchedEffect(state.registrationSucceeded) {
                if (state.registrationSucceeded) {
                    registering = false
                    recovering = false
                    resetToken = ""
                    code = ""
                    password = ""
                    confirmation = ""
                }
            }
            val mainScroll = rememberScrollState()
            val navigationScope=rememberCoroutineScope()
            val focusManager=LocalFocusManager.current
            val keyboard=LocalSoftwareKeyboardController.current
            val routeKey=listOf(state.email,creatingHabit,profileEditing,profileViewing,recordsViewing,ledgerViewing,deletionView,registering,recovering,
                habitDetail.habit?.id,squadPanel.open,squadPanel.selected?.id,squadPanel.raid.open,raidHistory.open,raidReport.runId,raidCheckInReturn?.target?.runId).joinToString("|")
            var previousRoute by rememberSaveable{mutableStateOf("")}
            val closeReport: () -> Unit = {
                profileViewing=raidHistory.open;recordsViewing=false;ledgerViewing=false;raidEntry=false;creatingHabit=false;profileEditing=false
                model.closeRaidReport()
            }
            BackHandler(enabled=raidHistory.open && raidReport.runId==null) { model.closeRaidHistory();profileViewing=true }
            BackHandler(enabled=raidReport.runId!=null,onBack=closeReport)
            LaunchedEffect(routeKey) {
                if(previousRoute!=routeKey){mainScroll.scrollTo(0);focusManager.clearFocus();keyboard?.hide();previousRoute=routeKey}
            }
            var timerDetails by rememberSaveable(habitDetail.habit?.id) { mutableStateOf(false) }
            val focusTimer = habitDetail.plan?.let { plan ->
                plan.method == "timed" && plan.targetDurationSeconds != null && plan.weeklyTargetDays != null &&
                    !timerDetails && !recordsViewing && !showingHistory && !editingHabitPlan &&
                    !showHabitSettings && (habitDetail.progress?.todayAchieved != true || habitDetail.successfulCheckIn != null)
            } == true
            LaunchedEffect(focusTimer) { if (focusTimer) mainScroll.scrollTo(0) }
            HabitRaidTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                  Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    Column(
                        modifier = Modifier.imePadding()
                            .weight(1f).then(if (raidHistory.open && raidReport.runId==null) Modifier else Modifier.verticalScroll(mainScroll))
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        val signedInEmail = state.email
                        if (signedInEmail == null) AppBrandHeader()
                        if (state.restoring) {
                            Text("正在恢复登录状态")
                            CircularProgressIndicator()
                        } else if (signedInEmail != null) {
                            raidCheckInReturn?.takeIf { squadPanel.raid.battleTarget==null && !focusTimer }?.let { ticket ->
                                RaidCheckInReturnPanel(ticket,habitList,model, compact = habitDetail.habit != null || creatingHabit, busy=habitDetail.busy || habitForm.saving) {
                                    profileViewing=false;recordsViewing=false;ledgerViewing=false
                                    raidEntry=true;creatingHabit=false;profileEditing=false
                                    model.resumeRaidAfterCheckIn()
                                }
                            }
                            val detailHabit = habitDetail.habit
                            val withdrawal = habitDetail.withdrawalNotice?.takeIf { (id, notice) ->
                                showingHistory && habitDetail.message == notice && habitDetail.history.any { it.id == id }
                            }
                            if(raidReport.runId!=null) {
                                RaidReportPanel(raidReport,model::refreshRaidReport,closeReport,
                                    closeLabel=if(raidHistory.open)"返回战报历史" else "返回首页",
                                    onProfile={
                                        recordsViewing=false;ledgerViewing=false;raidEntry=false;creatingHabit=false;profileEditing=false;profileViewing=true
                                        model.leaveRaidReportForProfile()
                                        navigationScope.launch{mainScroll.scrollTo(0)}
                                    },onHall={
                                        recordsViewing=false;ledgerViewing=false;creatingHabit=false;profileEditing=false;profileViewing=false;raidEntry=true
                                        model.leaveRaidReportForHall()
                                        navigationScope.launch{mainScroll.scrollTo(0)}
                                    })
                                if(raidReport.stage==RaidReportStage.Completed) {
                                    if(profileInventory.loading)Text("正在刷新本人资料与物品")
                                    profileInventory.message?.let {
                                        Text(it)
                                        OutlinedButton(enabled=!profileInventory.loading,onClick=model::refreshProfileInventory){Text("重试")}
                                    }
                                }
                            } else if (raidHistory.open) {
                                RaidHistoryPanel(raidHistory, raidHistoryScroll,
                                    onBack = { model.closeRaidHistory(); profileViewing=true },
                                    onRefresh=model::refreshRaidHistory, onRetry=model::retryRaidHistory,
                                    onMore=model::loadMoreRaidHistory, onOpen=model::openHistoricalRaidReport,
                                    modifier=Modifier.weight(1f))
                            } else if (detailHabit != null && focusTimer) {
                                FocusTimerPage(habitDetail, model,
                                    onDetails = { timerDetails = true },
                                    onReturn = raidCheckInReturn?.let {
                                        {
                                            profileViewing = false
                                            recordsViewing = false
                                            ledgerViewing = false
                                            raidEntry = true
                                            model.resumeRaidAfterCheckIn()
                                        }
                                    })
                            } else if (detailHabit != null) {
                                AppPageHeader(detailHabit.name, model::closeHabit,
                                    if (recordsViewing) "返回记录" else "返回首页", enabled = !habitDetail.busy)
                                val todayCompleted = habitDetail.progress?.todayAchieved == true ||
                                    habitDetail.successfulCheckIn != null
                                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surface) {
                                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            when {
                                                detailHabit.status == "Archived" -> AppBadge("已归档", tone = AppTone.Muted)
                                                todayCompleted -> AppBadge("今日已完成", tone = AppTone.Success, symbol = AppSymbol.Check)
                                                habitDetail.progress != null -> AppBadge("今天还未达标", symbol = AppSymbol.Target)
                                            }
                                            habitDetail.progress?.let { progress ->
                                            Text("本周已完成 ${progress.achievedDays}/${progress.targetDays ?: "—"} 天")
                                            val target = progress.targetDays
                                            if (target != null && target > 0) LinearProgressIndicator(
                                                progress = { (progress.achievedDays.toFloat() / target).coerceIn(0f, 1f) },
                                                modifier = Modifier.fillMaxWidth())
                                        }
                                    }
                                }
                                TextButton(onClick = { showHabitSettings = !showHabitSettings }) {
                                    Text(if (showHabitSettings) "收起习惯设置" else "管理习惯与提醒")
                                }
                                if (showHabitSettings) {
                                HabitGroup {
                                    AppSectionTitle("每日提醒", symbol = AppSymbol.Clock)
                                    var reminderEnabled by rememberSaveable(detailHabit.id, habitDetail.reminder) { mutableStateOf(habitDetail.reminder.enabled) }
                                    var reminderTime by rememberSaveable(detailHabit.id, habitDetail.reminder) { mutableStateOf(habitDetail.reminder.time.orEmpty()) }
                                    Row {
                                        Switch(checked = reminderEnabled, onCheckedChange = { reminderEnabled = it },
                                            enabled = !habitDetail.busy && detailHabit.status != "Archived")
                                        Spacer(Modifier.width(8.dp))
                                        Text(if (reminderEnabled) "已开启" else "已关闭")
                                    }
                                    OutlinedTextField(value = reminderTime, onValueChange = { reminderTime = it },
                                        label = { Text("提醒时间（北京时间）") }, placeholder = { Text("20:30") },
                                        enabled = !habitDetail.busy, singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                                    val reminder = HabitReminder(reminderEnabled, reminderTime.ifBlank { null })
                                    val needsPermission = reminderEnabled && Build.VERSION.SDK_INT >= 33 &&
                                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                    Button(enabled = !habitDetail.busy && permissionTime == null && reminder.valid() &&
                                        (needsPermission || reminder != habitDetail.reminder),
                                        onClick = {
                                            if (needsPermission) {
                                                permissionOwner = state.email
                                                permissionHabit = detailHabit.id
                                                permissionTime = reminder.time
                                                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            } else model.saveHabitReminder(reminder)
                                        }) { Text(if (needsPermission && reminder == habitDetail.reminder) "授权通知" else "保存提醒") }
                                    if (reminderEnabled) Text("归档后停止提醒", style = MaterialTheme.typography.bodySmall)
                                }
                                HabitGroup {
                                    var editedHabitName by rememberSaveable(detailHabit.id, detailHabit.name) { mutableStateOf(detailHabit.name) }
                                    var editedVisibility by rememberSaveable(detailHabit.id, detailHabit.visibility) { mutableStateOf(detailHabit.visibility) }
                                    HabitNameField(editedHabitName, !habitDetail.busy, false) { editedHabitName = it }
                                    Text("可见性")
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        listOf("private" to "仅自己", "summary" to "摘要", "detail" to "详情").forEach { (value, label) ->
                                            FilterChip(selected = editedVisibility == value, onClick = { editedVisibility = value },
                                                label = { Text(label) }, enabled = !habitDetail.busy)
                                        }
                                    }
                                    Button(enabled = !habitDetail.busy && HabitNameRules.isValid(editedHabitName) &&
                                        (editedHabitName.trim() != detailHabit.name || editedVisibility != detailHabit.visibility),
                                        onClick = { model.updateHabit(editedHabitName, editedVisibility) }) { Text("保存习惯资料") }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (detailHabit.status == "Archived")
                                            Button(enabled = !habitDetail.busy, onClick = { model.setHabitArchived(false) }) { Text("恢复习惯") }
                                        else OutlinedButton(enabled = !habitDetail.busy, onClick = { model.setHabitArchived(true) }) { Text("归档习惯") }
                                        TextButton(enabled = !habitDetail.busy, onClick = { confirmingHabitDelete = true }) {
                                            Text("删除习惯", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                                if (habitDetail.showArchiveSuggestion) TextButton(onClick = { model.setHabitArchived(true) }) {
                                    Text("归档并保留历史")
                                }
                                if (confirmingHabitDelete) AlertDialog(onDismissRequest = { confirmingHabitDelete = false },
                                    title = { Text("确认删除习惯？") },
                                    text = { Text("只有没有打卡历史的习惯可以删除。已有历史时请归档，以保留记录。") },
                                    confirmButton = { TextButton(onClick = { confirmingHabitDelete = false; model.deleteHabit() }) { Text("确认删除") } },
                                    dismissButton = { TextButton(onClick = { confirmingHabitDelete = false }) { Text("取消") } })
                                }
                                if (showingHistory) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        AppSectionTitle("打卡历史", Modifier.weight(1f), AppSymbol.Records)
                                        AppRefreshButton("刷新历史", !habitDetail.busy, { model.loadHistory() }, habitDetail.busy)
                                    }
                                    if (!recordsViewing) TextButton(onClick = { showingHistory = false }) { Text("返回打卡") }
                                } else if (detailHabit.status == "Archived") {
                                    Text("已归档习惯不能打卡或修改方案；仍可查看历史")
                                } else habitDetail.plan?.let { plan ->
                                    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                                        color = MaterialTheme.colorScheme.surface) {
                                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    if (editingHabitPlan || plan.weeklyTargetDays == null) {
                                        AppSectionTitle("编辑习惯方案", symbol = AppSymbol.Target)
                                        PlanEditor(
                                            busy = habitDetail.busy,
                                            preferences = habitAgentPreferences,
                                            onPreferences = { habitAgentPreferences = it },
                                            advice = habitDetail.agentDraft?.recommendation,
                                            adviceKey = habitDetail.agentDraft?.id,
                                            plan = plan,
                                            retryDecision = habitDetail.pendingDecision == true,
                                            request = { model.requestHabitAgentSuggestion(habitAgentPreferences) },
                                            save = model::saveEditedFields
                                        )
                                        if (plan.weeklyTargetDays != null) TextButton(
                                            enabled = !habitDetail.busy, onClick = { editingHabitPlan = false }
                                        ) { Text("返回打卡") }
                                    } else {
                                        Text(if (plan.method == "count") "次数打卡" else "计时打卡",
                                            style = MaterialTheme.typography.titleLarge)
                                        plan.targetCount?.let { AppBadge("每日次数 $it", symbol = AppSymbol.Target) }
                                                var actual by rememberSaveable(plan.version, detailHabit.id) { mutableStateOf((plan.targetCount ?: 1).toString()) }
                                        if (plan.method == "count") {
                                            if (!todayCompleted) OutlinedTextField(value = actual, onValueChange = { actual = it }, label = { Text("本次完成数量") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            if (!todayCompleted) Button(enabled = !habitDetail.busy && !habitDetail.balancePending && actual.toIntOrNull()?.let { it > 0 } == true,
                                                modifier = Modifier.fillMaxWidth(),
                                                onClick = { model.submitCheckIn(actual.toIntOrNull() ?: 0) }) { Text("提交打卡") }
                                        } else if (!todayCompleted) {
                                            AppBadge("目标 ${durationLabel(plan.targetDurationSeconds)}", symbol = AppSymbol.Clock)
                                            Button(enabled = !habitDetail.busy, onClick = {
                                                showHabitSettings = false
                                                timerDetails = false
                                            }) { Text("进入专注计时") }
                                        }
                                        OutlinedButton(enabled = !habitDetail.busy, onClick = { editingHabitPlan = true }) { Text("修改方案") }
                                    }
                                    }
                                    }
                                }
                                habitDetail.successfulCheckIn?.let {
                                    AppBadge("本次所得 +${it.pointsAwarded} 行动点", tone = AppTone.Success, symbol = AppSymbol.Coin)
                                }
                                habitDetail.actionPointBalance?.let { AppBadge("当前余额 $it 行动点", symbol = AppSymbol.Coin) }
                                if (habitDetail.balancePending) {
                                    Text("当前行动点余额：待刷新")
                                    Button(enabled = !habitDetail.busy, onClick = model::refreshActionPointBalance) { Text("重试余额查询") }
                                }
                                if (!showingHistory) OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !habitDetail.busy, onClick = {
                                    showingHistory = true
                                    model.loadHistory()
                                }) { Text("查看打卡历史") }
                                if (showingHistory) {
                                    if (habitDetail.historyLoaded && habitDetail.history.isEmpty()) AppEmptyState(AppSymbol.Records, "暂无打卡记录", "完成一次打卡后可查看当时的目标")
                                    habitDetail.history.forEach { record ->
                                    CheckInHistoryCard(record, habitDetail.busy,
                                            withdrawal?.takeIf { it.first == record.id }?.second) {
                                            model.withdrawCheckIn(record)
                                        }
                                    }
                                    if (habitDetail.historyHasMore) Button(enabled = !habitDetail.busy,
                                        onClick = { model.loadHistory(habitDetail.historyPage + 1) }) { Text("加载更多") }
                                    habitDetail.ledger?.let { ledger ->
                                        AppSectionTitle("行动点流水", symbol = AppSymbol.Coin)
                                        if (ledger.items.isEmpty()) AppBadge("暂无行动点流水", tone = AppTone.Muted)
                                        ledger.items.forEach { entry ->
                                            val item = ledgerRowContent(entry.toListItem())
                                            HabitGroup {
                                                Text(item.title, style = MaterialTheme.typography.titleMedium)
                                                AppBadge(item.change, tone = if (entry.direction == "Credit") AppTone.Success else AppTone.Primary)
                                                Text(item.time, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                        if (ledger.hasMore) Button(enabled = !habitDetail.busy,
                                            onClick = model::loadMoreLedger) { Text("加载更多流水") }
                                    }
                                }
                                if (habitDetail.busy) CircularProgressIndicator()
                                if (withdrawal == null) habitDetail.message?.let { Text(it) }
                            } else if (squadPanel.open) {
                                if (raidEntry) RaidLobbyPanel(squadPanel, model, returnToCheckIns, onSquads = { raidEntry=false; model.loadSquads() })
                                else SquadSettingsPanel(squadPanel, model, returnToCheckIns)
                            } else if (ledgerViewing) {
                                ActionPointLedgerPanel(ledgerState, ledgerRecord, model) {
                                    ledgerViewing = false
                                    model.closeLedgerRecord()
                                }
                            } else if (profileViewing) {
                                val loading = state.busy || profileInventory.loading
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("我的", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                                    AppRefreshButton("刷新资料与物品", !loading, model::refreshProfile, loading)
                                }
                                state.message?.let {
                                    if (it == "资料已保存") AppBadge(it, tone = AppTone.Success, symbol = AppSymbol.Check)
                                    else Text(it, color = MaterialTheme.colorScheme.error)
                                }
                                state.showcase?.let { profile ->
                                    ProfileGrowthCard(profile, loading) {
                                        nickname = profile.nickname.orEmpty()
                                        avatar = profile.avatar.orEmpty()
                                        editVersion = state.profileSaveVersion
                                        editOwner = state.email
                                        profileViewing = false
                                        profileEditing = true
                                        model.clearMessage()
                                    }
                                }
                                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = model::openRaidHistory) {
                                    AppIcon(AppSymbol.Records)
                                    Spacer(Modifier.width(8.dp))
                                    Text("副本战报历史")
                                }
                                ProfileInventoryPanel(profileInventory, model::refreshProfileInventory, profile = state.showcase)
                                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                                    Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                                        TextButton(enabled = !state.busy, onClick = {
                                            deletionView = true
                                            profileViewing = false
                                            model.clearMessage()
                                            model.loadDeletionStatus()
                                        }) { Text("账号注销", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                        TextButton(enabled = !state.busy, onClick = model::signOut) {
                                            Text("退出登录", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            } else if (profileEditing) {
                                ProfileEditor(state.showcase, nickname, avatar, state.busy, state.message,
                                    onNickname = { nickname = it }, onAvatar = { avatar = it },
                                    onBack = { profileEditing = false; profileViewing = true; model.clearMessage() },
                                    onSave = { model.updateProfile(nickname, avatar) })
                            } else if (deletionView) {
                                AppPageHeader("账号注销", {
                                    deletionView = false
                                    profileViewing = true
                                    model.clearMessage()
                                }, "返回资料", enabled = !state.busy) {
                                    if (state.deletionStatus != null) AppRefreshButton("刷新状态", !state.busy, model::loadDeletionStatus, state.busy)
                                }
                                if (state.deletionStatus == null) {
                                    Button(enabled = !state.busy, onClick = model::loadDeletionStatus) { Text("查询注销状态") }
                                } else {
                                    val deletion = state.deletionStatus!!
                                    AppBadge(when (deletion.status) {
                                        "none" -> "账号正常"
                                        "pending" -> "已提交注销申请"
                                        else -> "注销处理中"
                                    }, tone = if (deletion.status == "none") AppTone.Success else AppTone.Danger)
                                    deletion.deadlineUtc?.let { Text("截止时间 ${beijingTime(it)}") }
                                    if (deletion.status == "none") Text("申请后有 30 天冷静期，注销完成后无法恢复账号。")
                                    else if (deletion.canCancel) Text("截止前可以取消申请")
                                    var deletionPassword by remember { mutableStateOf("") }
                                    OutlinedTextField(
                                        value = deletionPassword, onValueChange = { deletionPassword = it },
                                        label = { Text("当前密码（用于身份确认）") }, singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                                    )
                                    Button(
                                        enabled = !state.busy && deletionPassword.isNotEmpty() && deletion.status == "none",
                                        onClick = { model.requestAccountDeletion(deletionPassword) }
                                    ) { Text("申请注销（30天后执行）") }
                                    Button(
                                        enabled = !state.busy && deletionPassword.isNotEmpty() && deletion.canCancel,
                                        onClick = { model.cancelAccountDeletion(deletionPassword) }
                                    ) { Text("取消注销申请") }
                                }
                                state.busy.let { if (it) CircularProgressIndicator() }
                                state.message?.let { Text(it) }
                            } else if (creatingHabit) {
                                AppPageHeader("创建习惯", {
                                    creatingHabit = false
                                    agentPreferences = ""
                                    model.clearHabitForm()
                                }, enabled = !habitForm.saving)
                                HabitGroup {
                                    PlanEditor(
                                        name = habitForm.name,
                                        nameEditable = habitForm.createdHabit == null,
                                        onName = model::updateHabitName,
                                        busy = habitForm.saving,
                                        preferences = agentPreferences,
                                        onPreferences = { agentPreferences = it },
                                        advice = habitForm.agentSuggestion,
                                        adviceKey = habitForm.suggestionKey,
                                        request = {
                                            model.previewHabit()
                                            model.requestAgentSuggestion(agentPreferences.trim().ifBlank { null })
                                        },
                                        save = model::saveNewFields
                                    )
                                    habitForm.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                }
                            } else if (recordsViewing) {
                                AppSectionTitle("打卡记录", symbol = AppSymbol.Records)
                                OutlinedButton(onClick = {
                                    model.closeLedgerRecord()
                                    ledgerViewing = true
                                }, modifier = Modifier.fillMaxWidth()) { Text("查看行动点收支明细") }
                                if (habitList.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                                habitList.message?.let { Text(it) }
                                if (!habitList.loading && habitList.message == null &&
                                    habitList.items.isEmpty() && habitList.archived.isEmpty()) {
                                    AppEmptyState(AppSymbol.Records, "还没有打卡记录", "完成习惯后可回看历史")
                                }
                                (habitList.items + habitList.archived).forEach { habit ->
                                    HabitRecordLink(habit, habitList.cards[habit.id]) {
                                        historyEntryId = habit.id
                                        model.openHabit(habit)
                                    }
                                }
                            } else {
                                val latestAwards by rememberUpdatedState(habitList.recentAwards)
                                DisposableEffect(Unit) {
                                    onDispose {
                                        if (latestAwards.isNotEmpty()) model.clearRecentAwards()
                                    }
                                }
                                HomeProfileHeader(state.showcase, signedInEmail, raidReportInbox,
                                    onProfile = { profileViewing = true; model.refreshProfile() },
                                    onRefresh = model::refreshRaidReportNotices, onOpen = model::openRaidReport,
                                    balance = habitList.actionPointBalance, pending = habitList.balancePending,
                                    onDetails = { model.closeLedgerRecord(); ledgerViewing = true })
                                RaidHomePanel(raidHome, model, onOpen = { id, createNew ->
                                    profileViewing = false; recordsViewing = false; ledgerViewing = false; raidEntry = true
                                    model.openRaidFromLobby(id, createNew)
                                }, onSquads = {
                                    profileViewing = false; recordsViewing = false; ledgerViewing = false; raidEntry = false
                                    model.loadSquads()
                                })
                                if (state.busy) CircularProgressIndicator()
                                state.message?.let { Text(it) }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("今日习惯", style = MaterialTheme.typography.titleLarge,
                                        modifier = Modifier.weight(1f))
                                    habitList.capacity?.let { capacity ->
                                    Text("${capacity.activeCount}/${capacity.activeLimit}",
                                            color = MaterialTheme.colorScheme.primary)
                                    }
                                    AppRefreshButton("刷新习惯", !habitList.loading, model::refreshHabits, habitList.loading)
                                    TextButton(enabled = !habitList.loading &&
                                        (habitList.capacity?.let { it.activeCount < it.activeLimit } ?: true),
                                        onClick = {
                                            model.clearMessage(); model.clearHabitForm()
                                            agentPreferences = ""; creatingHabit = true
                                        }) { AppIcon(AppSymbol.Plus); Text("新建") }
                                }
                                habitList.capacity?.let { capacity ->
                                    if (capacity.activeCount >= capacity.activeLimit)
                                        Text("活跃习惯已满，请先归档一个习惯再创建或恢复")
                                }

                                if (habitList.loading && habitList.items.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                                habitList.message?.let { Text(it) }
                                if (!habitList.loading && habitList.items.isEmpty() && habitList.message == null) {
                                    AppEmptyState(AppSymbol.Leaf,"从一个小习惯开始","点击新建，积累今天的第一点进步")
                                }
                                habitList.items.forEach { habit ->
                                    HabitHomeCardView(habit, habitList.cards[habit.id], habitList.recentAwards[habit.id],
                                        enabled = !habitList.loading, onOpen = { model.openHabit(habit) })
                                }
                                if (habitList.archived.isNotEmpty()) {
                                    AppDisclosure("已归档习惯") {
                                    habitList.archived.forEach { habit ->
                                        TextButton(onClick = { model.openHabit(habit) }) { Text(habit.name) }
                                    }
                                    }
                                }

                            }
                        } else if (state.cleanupRequired) {
                            Text("本机登录状态清理失败，请重试清理")
                            Button(onClick = model::retrySessionCleanup) { Text("重试清理登录状态") }
                        } else if (recovering) {
                            AppSectionTitle("找回密码", symbol = AppSymbol.Lock)

                            OutlinedTextField(
                                value = email, enabled = !state.busy, onValueChange = { email = it },
                                label = { Text("邮箱") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                            )
                            Button(enabled = !state.busy && email.isNotBlank(), onClick = { model.requestPasswordReset(email) }) {
                                Text("发送重置链接")
                            }
                            OutlinedTextField(
                                value = resetToken, enabled = !state.busy, onValueChange = { resetToken = it },
                                label = { Text("邮件中的重置凭证") }, singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
                            )
                            OutlinedTextField(
                                value = password, enabled = !state.busy, onValueChange = { password = it },
                                label = { Text("新密码") }, singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                            )
                            Button(modifier = Modifier.fillMaxWidth(), enabled = !state.busy && resetToken.isNotBlank() && RegistrationRules.validPassword(password),
                                onClick = { model.resetPassword(resetToken, password) }) { Text("确认重置密码") }
                            TextButton(enabled = !state.busy, onClick = {
                                recovering = false
                                password = ""
                                resetToken = ""
                                model.clearMessage()
                            }) { Text("返回登录") }
                            if (state.busy) CircularProgressIndicator()
                            state.message?.let { Text(it) }
                        } else {
                            if (state.message == "网络不可用，请重试恢复登录" ||
                                state.message == "恢复登录失败，请重试") {
                                Text(state.message ?: "")
                                Button(onClick = model::restoreSession) { Text("重试恢复登录") }
                            }
                            var visited by remember(registering) { mutableStateOf(false) }
                            var focused by remember(registering) { mutableStateOf(false) }
                            val invalidEmail = registering && visited && !focused && email.isNotBlank() &&
                                !RegistrationRules.validEmail(email)
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
                                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(if (registering) "创建账号" else "欢迎回来", style = MaterialTheme.typography.titleLarge)

                                    OutlinedTextField(
                                        modifier = Modifier.fillMaxWidth().onFocusChanged {
                                            focused = it.isFocused
                                            if (focused) visited = true
                                        },
                                        value = email, enabled = !state.busy, onValueChange = { email = it; code = "" },
                                        label = { Text("邮箱") }, singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                        isError = invalidEmail,
                                        supportingText = if (invalidEmail) {{ Text("请输入有效的邮箱地址") }} else null
                                    )
                                    OutlinedTextField(
                                        value = password, enabled = !state.busy, onValueChange = { password = it },
                                        label = { Text("密码") }, singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        visualTransformation = PasswordVisualTransformation(),
                                        isError = registering && password.isNotEmpty() && !RegistrationRules.validPassword(password),
                                        supportingText = if (registering) {{ Text("8 至 128 位，包含字母和数字") }} else null
                                    )
                                    if (registering) {
                                        OutlinedTextField(
                                            value = confirmation, enabled = !state.busy, onValueChange = { confirmation = it },
                                            label = { Text("确认密码") }, singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                            visualTransformation = PasswordVisualTransformation(),
                                            isError = confirmation.isNotEmpty() && password != confirmation,
                                            supportingText = if (confirmation.isNotEmpty() && password != confirmation) {
                                                { Text("两次输入的密码不一致") }
                                            } else null
                                        )
                                        OutlinedTextField(
                                            value = code, enabled = !state.busy, onValueChange = { code = normalizeRegistrationCode(it) },
                                            label = { Text("验证码") }, singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                        )
                                        TextButton(
                                            enabled = !state.busy && RegistrationRules.validEmail(email) && secondsLeft == 0,
                                            onClick = { model.sendRegistrationCode(email) }
                                        ) { Text(if (secondsLeft > 0) "${secondsLeft} 秒后重发" else "发送验证码") }
                                        Button(
                                            modifier = Modifier.fillMaxWidth(), enabled = !state.busy && code.length == 6 &&
                                                RegistrationRules.canSubmit(email, password, confirmation),
                                            onClick = { model.register(email, password, code) }
                                        ) { Text("注册") }
                                        TextButton(enabled = !state.busy, onClick = {
                                            registering = false
                                            code = ""
                                            confirmation = ""
                                            model.clearMessage()
                                        }) { Text("返回登录") }
                                    } else {
                                        Button(
                                            modifier = Modifier.fillMaxWidth(), enabled = !state.busy && email.isNotBlank() && password.isNotEmpty(),
                                            onClick = { model.login(email, password) }
                                        ) { Text("登录") }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            TextButton(enabled = !state.busy, onClick = {
                                                registering = true
                                                password = ""
                                                model.clearMessage()
                                            }) { Text("注册账号") }
                                            TextButton(enabled = !state.busy, onClick = {
                                                recovering = true
                                                password = ""
                                                model.clearMessage()
                                            }) { Text("忘记密码？") }
                                            }
                                    }
                                    if (state.busy) CircularProgressIndicator()
                                    if (!logoutNotice) state.message?.let { Text(it) }
                                }
                            }
                        }
                    }
                    if (state.email != null && habitDetail.habit == null && !creatingHabit &&
                        !profileEditing && !deletionView && !squadPanel.raid.open && raidReport.runId==null && !raidHistory.open) {
                        val navigationColors=NavigationBarItemDefaults.colors(
                            indicatorColor=MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor=MaterialTheme.colorScheme.primary,selectedTextColor=MaterialTheme.colorScheme.primary)
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            NavigationBarItem(colors=navigationColors,selected = !squadPanel.open && !profileViewing && !recordsViewing,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; model.closeSquads(); raidEntry = false;
                                    profileViewing = false; recordsViewing = false },
                                icon = { AppIcon(AppSymbol.Home) }, label = { Text("今日") })
                            NavigationBarItem(colors=navigationColors,selected = squadPanel.open && !raidEntry,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; profileViewing = false; recordsViewing = false;
                                    raidEntry = false; model.loadSquads() },
                                icon = { AppIcon(AppSymbol.People) }, label = { Text("小队") })
                            NavigationBarItem(colors=navigationColors,selected = squadPanel.open && raidEntry,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; profileViewing = false; recordsViewing = false;
                                    raidEntry = true; model.returnToRaidHome() },
                                icon = { AppIcon(AppSymbol.Shield) }, label = { Text("副本") })
                            NavigationBarItem(colors=navigationColors,selected = recordsViewing,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; model.closeSquads(); profileViewing = false; recordsViewing = true },
                                icon = { AppIcon(AppSymbol.Records) }, label = { Text("记录") })
                            NavigationBarItem(colors=navigationColors,selected = profileViewing,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; model.closeSquads(); recordsViewing = false;
                                    profileViewing = true; model.refreshProfile() },
                                icon = { AppIcon(AppSymbol.Person) }, label = { Text("我的") })
                        }
                    }
                  }
                  LogoutNotice(logoutNotice)
                }
            }
        }
    }
}
