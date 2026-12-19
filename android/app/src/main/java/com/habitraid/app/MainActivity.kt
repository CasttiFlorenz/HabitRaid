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
import androidx.compose.foundation.shape.CircleShape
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
import com.habitraid.app.ui.AppEmptyState
import com.habitraid.app.ui.AppDisclosure
import com.habitraid.app.ui.appBackTarget
import com.habitraid.app.ui.AppBackTarget
import com.habitraid.app.ui.appTimerLabel
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.habitraid.app.ui.HomeViewModel
import com.habitraid.app.ui.ProfileGrowthCard
import com.habitraid.app.ui.ActionPointLedgerPanel
import com.habitraid.app.ui.SquadSettingsPanel
import com.habitraid.app.ui.RaidLobbyPanel
import com.habitraid.app.ui.RegistrationRules
import com.habitraid.app.ui.HabitNameRules
import com.habitraid.app.ui.HabitHomeCardView
import com.habitraid.app.ui.HabitRaidTheme
import com.habitraid.app.ui.HomeBalancePanel
import com.habitraid.app.ui.RaidHomePanel
import com.habitraid.app.ui.RaidCheckInReturnPanel
import com.habitraid.app.ui.RaidReportPanel
import com.habitraid.app.ui.RaidReportInboxPanel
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
            val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) model.refreshHabits()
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
            var profileViewing by rememberSaveable { mutableStateOf(false) }
            var recordsViewing by rememberSaveable { mutableStateOf(false) }
            var ledgerViewing by rememberSaveable { mutableStateOf(false) }
            LaunchedEffect(ledgerViewing) {
                if (ledgerViewing) model.loadActionPointLedger()
            }
            var raidEntry by rememberSaveable { mutableStateOf(false) }
            var nickname by rememberSaveable { mutableStateOf("") }
            var avatar by rememberSaveable { mutableStateOf("") }
            var timeZone by rememberSaveable { mutableStateOf("Asia/Shanghai") }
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
                    deletionView = false
                    profileEditing = false
                    profileViewing = false
                    recordsViewing = false
                    ledgerViewing = false
                    raidEntry = false
                    creatingHabit = false
                    editingHabitPlan = false
                    agentPreferences = "";habitAgentPreferences="";nickname="";avatar="";timeZone="Asia/Shanghai";historyEntryId=null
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
                    AppBackTarget.Login -> {registering=false;recovering=false;password="";confirmation="";code=""}
                    AppBackTarget.Home -> {recordsViewing=false;ledgerViewing=false;profileViewing=false;creatingHabit=false;model.closeLedgerRecord()}
                }
            }
            LaunchedEffect(habitForm.saved) {
                if (habitForm.saved) {
                    creatingHabit = false
                    model.clearHabitForm()
                }
            }
            LaunchedEffect(state.message) {
                if (state.message == "习惯已保存") {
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
                        if (signedInEmail == null) AppBrandHeader(if(registering)"创建账号，开启你的冒险" else if(recovering)"找回账号，继续积累" else "把日常积累，变成冒险的力量")
                        if (state.restoring) {
                            Text("正在恢复登录状态")
                            CircularProgressIndicator()
                        } else if (signedInEmail != null) {
                            if(raidReport.runId==null && !squadPanel.open && habitDetail.habit==null && !creatingHabit && !profileEditing && !profileViewing && !recordsViewing && !ledgerViewing && !deletionView)
                                RaidReportInboxPanel(raidReportInbox,model::refreshRaidReportNotices,model::openRaidReport)
                            raidCheckInReturn?.takeIf { squadPanel.raid.battleTarget==null }?.let { ticket ->
                                RaidCheckInReturnPanel(ticket,habitList,model,busy=habitDetail.busy || habitForm.saving) {
                                    profileViewing=false;recordsViewing=false;ledgerViewing=false
                                    raidEntry=true;creatingHabit=false;profileEditing=false
                                    model.resumeRaidAfterCheckIn()
                                }
                            }
                            val detailHabit = habitDetail.habit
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
                                        OutlinedButton(enabled=!profileInventory.loading,onClick=model::refreshProfileInventory){Text("重试刷新资料与物品")}
                                    }
                                }
                            } else if (raidHistory.open) {
                                RaidHistoryPanel(raidHistory, raidHistoryScroll,
                                    onBack = { model.closeRaidHistory(); profileViewing=true },
                                    onRefresh=model::refreshRaidHistory, onRetry=model::retryRaidHistory,
                                    onMore=model::loadMoreRaidHistory, onOpen=model::openHistoricalRaidReport,
                                    modifier=Modifier.weight(1f))
                            } else if (detailHabit != null) {
                                TextButton(enabled = !habitDetail.busy, onClick = model::closeHabit) { Text("‹ 返回首页") }
                                val todayCompleted = habitDetail.progress?.todayAchieved == true ||
                                    habitDetail.successfulCheckIn != null
                                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surface) {
                                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("今日打卡", color = MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.titleMedium)
                                        Text(detailHabit.name, style = MaterialTheme.typography.headlineMedium)
                                        Text(if (detailHabit.status == "Archived") "已归档" else if (todayCompleted)
                                            "今日已完成" else "今天还未达标",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                Text("每日提醒", style = MaterialTheme.typography.titleMedium)
                                var reminderEnabled by remember(detailHabit.id, habitDetail.reminder) { mutableStateOf(habitDetail.reminder.enabled) }
                                var reminderTime by remember(detailHabit.id, habitDetail.reminder) { mutableStateOf(habitDetail.reminder.time.orEmpty()) }
                                Row {
                                    Switch(checked = reminderEnabled, onCheckedChange = { reminderEnabled = it },
                                        enabled = !habitDetail.busy && detailHabit.status != "Archived")
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (reminderEnabled) "已开启" else "已关闭")
                                }
                                OutlinedTextField(value = reminderTime, onValueChange = { reminderTime = it },
                                    label = { Text("提醒时间（HH:mm，例如 20:30）") },
                                    enabled = !habitDetail.busy, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                                Button(enabled = !habitDetail.busy && HabitReminder(reminderEnabled, reminderTime.ifBlank { null }).valid() &&
                                    (reminderEnabled != habitDetail.reminder.enabled || reminderTime.ifBlank { null } != habitDetail.reminder.time),
                                    onClick = {
                                        model.saveHabitReminder(HabitReminder(reminderEnabled, reminderTime.ifBlank { null }))
                                        if (reminderEnabled && Build.VERSION.SDK_INT >= 33 &&
                                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }) { Text("保存提醒") }
                                Text("提醒由本机通知发出；关闭提醒或归档习惯后会取消。")
                                var editedHabitName by remember(detailHabit.name) { mutableStateOf(detailHabit.name) }
                                var editedVisibility by remember(detailHabit.visibility) { mutableStateOf(detailHabit.visibility) }
                                OutlinedTextField(value = editedHabitName, onValueChange = { editedHabitName = it },
                                    label = { Text("习惯名称") }, enabled = !habitDetail.busy, singleLine = true)
                                Text("可见性")
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                    Text("打卡历史", style = MaterialTheme.typography.titleMedium)
                                    TextButton(onClick = { if(recordsViewing)model.closeHabit() else showingHistory=false }) { Text(if(recordsViewing)"返回记录" else "返回打卡") }
                                    Button(enabled = !habitDetail.busy, onClick = { model.loadHistory() }) { Text("刷新历史") }
                                } else if (detailHabit.status == "Archived") {
                                    Text("已归档习惯不能打卡或修改方案；仍可查看历史")
                                } else habitDetail.plan?.let { plan ->
                                    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                                        color = MaterialTheme.colorScheme.surface) {
                                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    if (editingHabitPlan || plan.weeklyTargetDays == null) {
                                        Text("编辑习惯方案", style = MaterialTheme.typography.titleMedium)
                                        if (plan.weeklyTargetDays == null) Text("此习惯尚未设置打卡方案，请先选择次数或计时并保存")
                                        var days by remember(plan) { mutableStateOf(plan.weeklyTargetDays?.toString().orEmpty()) }
                                        var count by remember(plan) { mutableStateOf(plan.targetCount?.toString().orEmpty()) }
                                        var unit by remember(plan) { mutableStateOf(plan.unit.orEmpty()) }
                                        var editMethod by remember(plan) { mutableStateOf(if (plan.method == "timed") "timed" else "count") }
                                        var durationMinutes by remember(plan) { mutableStateOf(plan.targetDurationSeconds?.div(60)?.toString().orEmpty()) }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(onClick = { editMethod = "count" }) { Text("次数") }
                                            OutlinedButton(onClick = { editMethod = "timed" }) { Text("计时") }
                                        }
                                        OutlinedTextField(value = days, onValueChange = { days = it }, label = { Text("每周达标天数") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                        if (editMethod == "count") {
                                            OutlinedTextField(value = count, onValueChange = { count = it }, label = { Text("每日次数") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            OutlinedTextField(value = unit, onValueChange = { unit = it }, label = { Text("单位") }, singleLine = true)
                                        } else OutlinedTextField(value = durationMinutes, onValueChange = { durationMinutes = it }, label = { Text("每日目标分钟数（1–1440）") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                        Button(enabled = !habitDetail.busy, modifier = Modifier.fillMaxWidth(), onClick = { model.savePlan(editMethod, days.toIntOrNull(), if (editMethod == "count") count.toIntOrNull() else null, if (editMethod == "timed") durationMinutes.toIntOrNull()?.times(60) else null, if (editMethod == "count") unit.ifBlank { null } else null) }) { Text("保存方案") }
                                        OutlinedTextField(value = habitAgentPreferences,
                                            onValueChange = { habitAgentPreferences = it },
                                            label = { Text("Agent 偏好（可选）") })
                                        OutlinedButton(enabled = !habitDetail.busy,
                                            onClick = { model.requestHabitAgentSuggestion(habitAgentPreferences) }) {
                                            Text("获取 Agent 建议")
                                        }
                                        habitDetail.agentDraft?.let { draft ->
                                            val advice = draft.recommendation
                                            Text("Agent 建议：每周 ${advice.weeklyTargetDays} 天，" +
                                                if (advice.method == "count") "每日 ${advice.targetCount} ${advice.unit.orEmpty()}"
                                                else "每日计时 ${advice.targetDurationSeconds} 秒")
                                            Text("完成条件：${advice.completionCriteria}")
                                            Text("证据要求：${advice.evidenceRequirements}")
                                            Text("提醒建议：${advice.reminderRecommendation}")
                                            Text("风险提示：${advice.riskNotice}")
                                            Text("推荐理由：${advice.rationale}")
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(enabled = !habitDetail.busy,
                                                    onClick = { model.decideHabitAgentSuggestion(true) }) { Text("确认建议") }
                                                OutlinedButton(enabled = !habitDetail.busy,
                                                    onClick = { model.decideHabitAgentSuggestion(false) }) { Text("拒绝建议") }
                                            }
                                        }
                                        if (plan.weeklyTargetDays != null) TextButton(enabled = !habitDetail.busy, onClick = { editingHabitPlan = false }) { Text("返回打卡") }
                                    } else {
                                        Text(if (plan.method == "count") "次数打卡" else "计时打卡",
                                            style = MaterialTheme.typography.titleLarge)
                                        Text("每周目标 ${plan.weeklyTargetDays ?: "未设置"} 天",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        plan.targetCount?.let { Text("每日目标：$it ${plan.unit ?: "次"}") }
                                        var actual by remember(plan) { mutableStateOf((plan.targetCount ?: 1).toString()) }
                                        if (plan.method == "count") {
                                            OutlinedTextField(value = actual, onValueChange = { actual = it }, label = { Text("本次完成数量") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            if (todayCompleted) Text("今日已达标，可查看本次到账与打卡历史")
                                            else Button(enabled = !habitDetail.busy && !habitDetail.balancePending && actual.toIntOrNull()?.let { it > 0 } == true,
                                                modifier = Modifier.fillMaxWidth(),
                                                onClick = { model.submitCheckIn(actual.toIntOrNull() ?: 0) }) { Text("提交打卡") }
                                        } else {
                                            val timer = habitDetail.timer
                                            val elapsedSeconds = com.habitraid.app.ui.rememberTimerSeconds(timer)
                                            Text("计时目标：${plan.targetDurationSeconds ?: 0} 秒")
                                            Text("${elapsedSeconds / 60}:${(elapsedSeconds % 60).toString().padStart(2, '0')}",
                                                style = MaterialTheme.typography.headlineMedium,
                                                color = MaterialTheme.colorScheme.primary)
                                            Text(appTimerLabel(timer?.status,habitDetail.timerLookup == com.habitraid.app.ui.TimerLookup.Ready),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (timer != null && (plan.targetDurationSeconds ?: 0) > 0)
                                                LinearProgressIndicator(progress = { (elapsedSeconds.toFloat() /
                                                    plan.targetDurationSeconds!!.toFloat()).coerceIn(0f, 1f) },
                                                    modifier = Modifier.fillMaxWidth())
                                            if (todayCompleted) Text("今日已达标，可查看本次到账与打卡历史")
                                            else if (habitDetail.timerLookup != com.habitraid.app.ui.TimerLookup.Ready) {
                                                Button(enabled = !habitDetail.busy, onClick = model::refreshTimer) { Text("重试计时查询") }
                                            } else if (timer == null) {
                                                Button(enabled = !habitDetail.busy, modifier = Modifier.fillMaxWidth(), onClick = model::startTimer) { Text("开始计时") }
                                            } else {
                                                Button(enabled = !habitDetail.busy, onClick = model::refreshTimer) { Text("刷新计时") }
                                                if (timer.status == "Running") Button(enabled = !habitDetail.busy, onClick = { model.changeTimer("pause") }) { Text("暂停计时") }
                                                if (timer.status == "Paused") Button(enabled = !habitDetail.busy, onClick = { model.changeTimer("resume") }) { Text("继续计时") }
                                                Button(enabled = !habitDetail.busy, modifier = Modifier.fillMaxWidth(), onClick = model::submitTimedCheckIn) { Text("提交计时打卡") }
                                            }
                                        }
                                        OutlinedButton(enabled = !habitDetail.busy, onClick = { editingHabitPlan = true }) { Text("修改方案") }
                                    }
                                    }
                                    }
                                }
                                habitDetail.progress?.let { Text("本周进度：${it.achievedDays}/${it.targetDays ?: "-"}，今日${if (it.todayAchieved) "已达标" else "未达标"}") }
                                habitDetail.successfulCheckIn?.let { Text("本次所得：+${it.pointsAwarded} 行动点") }
                                habitDetail.actionPointBalance?.let { Text("当前行动点余额：$it") }
                                if (habitDetail.balancePending) {
                                    Text("当前行动点余额：待刷新")
                                    Button(enabled = !habitDetail.busy, onClick = model::refreshActionPointBalance) { Text("重试余额查询") }
                                }
                                if (!showingHistory) Button(enabled = !habitDetail.busy, onClick = {
                                    showingHistory = true
                                    model.loadHistory()
                                }) { Text("查看打卡历史") }
                                if (showingHistory) {
                                    if (habitDetail.historyLoaded && habitDetail.history.isEmpty()) Text("暂无打卡记录")
                                    habitDetail.history.forEach { record ->
                                    Text("${record.checkInDate ?: "日期未知"} · ${record.status} · 实际 ${record.actualValue ?: "-"} · 获得 ${record.pointsAwarded} 点")
                                    record.plan?.let { oldPlan ->
                                        Text("提交时方案 v${oldPlan.version}：每周 ${oldPlan.weeklyTargetDays ?: "-"} 天，" +
                                            if (oldPlan.method == "Count" || oldPlan.method == "count")
                                                "每日 ${oldPlan.targetCount ?: "-"} ${oldPlan.unit.orEmpty()}"
                                            else "每日计时 ${oldPlan.targetDurationSeconds ?: "-"} 秒")
                                    }
                                    if (record.status == "Valid") Button(enabled = !habitDetail.busy, onClick = { model.withdrawCheckIn(record) }) { Text("撤回") }
                                    }
                                    if (habitDetail.historyHasMore) Button(enabled = !habitDetail.busy,
                                        onClick = { model.loadHistory(habitDetail.historyPage + 1) }) { Text("加载更多") }
                                    habitDetail.ledger?.let { ledger ->
                                        Text("行动点流水", style = MaterialTheme.typography.titleMedium)
                                        if (ledger.items.isEmpty()) Text("暂无行动点流水")
                                        ledger.items.forEach { entry ->
                                            Text("${entry.postedAtUtc} · ${if (entry.direction == "Credit") "+" else "-"}${entry.amount} 点 · ${entry.toListItem().displayName}")
                                        }
                                        if (ledger.hasMore) Button(enabled = !habitDetail.busy,
                                            onClick = model::loadMoreLedger) { Text("加载更多流水") }
                                    }
                                }
                                if (habitDetail.busy) CircularProgressIndicator()
                                habitDetail.message?.let { Text(it) }
                            } else if (squadPanel.open) {
                                if (raidEntry) RaidLobbyPanel(squadPanel, model, returnToCheckIns, onSquads = { raidEntry=false; model.loadSquads() })
                                else SquadSettingsPanel(squadPanel, model, returnToCheckIns)
                            } else if (ledgerViewing) {
                                ActionPointLedgerPanel(ledgerState, ledgerRecord, model) {
                                    ledgerViewing = false
                                    model.closeLedgerRecord()
                                }
                            } else if (profileViewing) {
                                Text("我的", style = MaterialTheme.typography.headlineMedium)
                                OutlinedButton(modifier=Modifier.fillMaxWidth(), onClick=model::openRaidHistory) {
                                    AppIcon(AppSymbol.Records);Spacer(Modifier.width(8.dp));Text("副本战报历史")
                                }
                                TextButton(onClick = { profileViewing = false; model.clearMessage() }) { Text("返回首页") }
                                if (state.busy) CircularProgressIndicator()
                                state.showcase?.let { profile ->
                                    ProfileGrowthCard(profile, state.busy || profileInventory.loading) {
                                        nickname = profile.nickname.orEmpty()
                                        avatar = profile.avatar.orEmpty()
                                        timeZone = profile.timeZone
                                        profileViewing = false
                                        profileEditing = true
                                        model.clearMessage()
                                    }
                                }
                                ProfileInventoryPanel(profileInventory,model::refreshProfileInventory)
                                TextButton(enabled = !state.busy && !profileInventory.loading, onClick = model::refreshProfile) { Text("刷新成长资料") }
                                if (state.showcase == null && !state.busy) Button(onClick = model::refreshProfile) { Text("重试加载") }
                                TextButton(enabled = !state.busy, onClick = {
                                    deletionView = true; profileViewing = false
                                    model.clearMessage(); model.loadDeletionStatus()
                                }) { Text("账号注销") }
                                TextButton(enabled = !state.busy, onClick = model::signOut) { Text("退出登录") }
                                state.message?.let { Text(it) }
                            } else if (profileEditing) {
                                Text("编辑本人资料", style = MaterialTheme.typography.titleLarge)
                                TextButton(enabled = !state.busy, onClick = { profileEditing = false; profileViewing = true; model.clearMessage() }) {
                                    Text("返回资料")
                                }
                                OutlinedTextField(value = nickname, onValueChange = { nickname = it },
                                    enabled = !state.busy, label = { Text("昵称（2–20 个字符）") }, singleLine = true)
                                Text("选择头像",style=MaterialTheme.typography.titleMedium)
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    listOf("" to "默认","adventurer" to "冒险者","guardian" to "守护者").forEach{(key,label)->
                                        FilterChip(selected=avatar==key,onClick={avatar=key},enabled=!state.busy,label={Text(label)})
                                    }
                                }
                                if(avatar !in listOf("","adventurer","guardian"))Text("保留当前自定义头像")
                                AppDisclosure("时区设置") {
                                OutlinedTextField(value = timeZone, onValueChange = { timeZone = it },
                                    enabled = !state.busy, label = { Text("时区") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                                }
                                Button(enabled = !state.busy && (nickname.isBlank() ||
                                    nickname.trim().codePointCount(0, nickname.trim().length) in 2..20) && timeZone.isNotBlank(),
                                    onClick = { model.updateProfile(nickname, avatar, timeZone) }) { Text("保存资料") }
                                if (state.busy) CircularProgressIndicator()
                                state.message?.let { Text(it) }
                            } else if (deletionView) {
                                Text("账号注销", style = MaterialTheme.typography.titleLarge)
                                TextButton(enabled = !state.busy, onClick = {
                                    deletionView = false
                                    model.clearMessage()
                                }) { Text("返回首页") }
                                if (state.deletionStatus == null) {
                                    Button(enabled = !state.busy, onClick = model::loadDeletionStatus) { Text("查询注销状态") }
                                } else {
                                    val deletion = state.deletionStatus!!
                                    Text("当前状态：${deletion.status}")
                                    deletion.deadlineUtc?.let { Text("截止时间（UTC）：$it") }
                                    Text("可取消：${if (deletion.canCancel) "是" else "否"}")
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
                                    Button(enabled = !state.busy, onClick = model::loadDeletionStatus) { Text("刷新状态") }
                                }
                                state.busy.let { if (it) CircularProgressIndicator() }
                                state.message?.let { Text(it) }
                            } else if (creatingHabit) {
                                Text("创建习惯", style = MaterialTheme.typography.titleLarge)
                                TextButton(enabled = !habitForm.saving, onClick = {
                                    creatingHabit = false
                                    agentPreferences = ""
                                    model.clearHabitForm()
                                }) {
                                    Text("返回首页")
                                }
                                OutlinedTextField(
                                    value = habitForm.name,
                                    onValueChange = model::updateHabitName,
                                    enabled = !habitForm.saving && habitForm.createdHabit == null,
                                    label = { Text("习惯名称") },
                                    supportingText = { Text("请输入 2–${HabitNameRules.MAX_LENGTH} 个字符；首尾空格不计入名称") },
                                    isError = habitForm.name.isNotEmpty() && !HabitNameRules.isValid(habitForm.name),
                                    singleLine = true
                                )
                                AppDisclosure("智能建议偏好（可选）") {
                                OutlinedTextField(
                                    value = agentPreferences,
                                    onValueChange = { agentPreferences = it },
                                    enabled = !habitForm.saving,
                                    label = { Text("Agent 偏好（可选）") },
                                    supportingText = { Text("例如：晚上进行、每次 20 分钟") },
                                    singleLine = false
                                )
                                }
                                Button(
                                    enabled = !habitForm.saving && HabitNameRules.isValid(habitForm.name),
                                    onClick = {model.previewHabit();model.chooseManualConfiguration()},modifier=Modifier.fillMaxWidth()
                                ) { Text("设置打卡目标") }
                                habitForm.previewName?.let { name ->
                                    Text("方案预览", style = MaterialTheme.typography.titleMedium)
                                    Text("习惯：$name")
                                    OutlinedButton(enabled = !habitForm.saving, onClick = { model.requestAgentSuggestion(agentPreferences.trim().ifBlank { null }) }) {
                                        Text(if (habitForm.saving) "处理中" else "获取 Agent 建议")
                                    }
                                    if(!habitForm.manualMode)OutlinedButton(enabled = !habitForm.saving && habitForm.agentSuggestion == null, onClick = model::chooseManualConfiguration) {
                                        Text("跳过建议，手动配置")
                                    }
                                    habitForm.agentSuggestion?.let { recommendation ->
                                        Text("Agent 建议", style = MaterialTheme.typography.titleMedium)
                                        Text("方式：${if (recommendation.method == "count") "次数" else "计时"}")
                                        Text("每周目标：${recommendation.weeklyTargetDays} 天")
                                        if (recommendation.method == "count") Text("每日目标：${recommendation.targetCount} ${recommendation.unit.orEmpty()}")
                                        else Text("目标时长：${recommendation.targetDurationSeconds} 秒")
                                        Text("完成条件：${recommendation.completionCriteria}")
                                        Text("证据要求：${recommendation.evidenceRequirements}")
                                        Text("提醒建议：${recommendation.reminderRecommendation}")
                                        Text("风险提示：${recommendation.riskNotice}")
                                        Text("推荐理由：${recommendation.rationale}")
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(enabled = !habitForm.saving, onClick = { model.decideAgentSuggestion(true) }) { Text("确认方案") }
                                            OutlinedButton(enabled = !habitForm.saving, onClick = { model.decideAgentSuggestion(false) }) { Text("拒绝建议") }
                                        }
                                    }
                                    if (habitForm.manualMode && habitForm.agentSuggestion == null) {
                                        Text("手动配置方案", style = MaterialTheme.typography.titleMedium)
                                        Text("点击保存后才会创建习惯和打卡方案")
                                        var manualMethod by rememberSaveable(habitForm.previewName) { mutableStateOf("count") }
                                        var manualDays by rememberSaveable(habitForm.previewName) { mutableStateOf("7") }
                                        var manualCount by rememberSaveable(habitForm.previewName) { mutableStateOf("1") }
                                        var manualUnit by rememberSaveable(habitForm.previewName) { mutableStateOf("次") }
                                        var manualMinutes by rememberSaveable(habitForm.previewName) { mutableStateOf("20") }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            FilterChip(selected=manualMethod=="count",enabled=!habitForm.saving,onClick = { manualMethod = "count" },label={ Text("次数") })
                                            FilterChip(selected=manualMethod=="timed",enabled=!habitForm.saving,onClick = { manualMethod = "timed" },label={ Text("计时") })
                                        }
                                        OutlinedTextField(value = manualDays, onValueChange = { manualDays = it }, label = { Text("每周达标天数（1–7）") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                        if (manualMethod == "count") {
                                            OutlinedTextField(value = manualCount, onValueChange = { manualCount = it }, label = { Text("每日目标次数") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                            OutlinedTextField(value = manualUnit, onValueChange = { manualUnit = it }, label = { Text("单位") }, singleLine = true)
                                        } else OutlinedTextField(value = manualMinutes, onValueChange = { manualMinutes = it }, label = { Text("每日目标分钟数（1–1440）") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                        Button(enabled = !habitForm.saving && manualDays.toIntOrNull() in 1..7 && (if (manualMethod == "count") manualCount.toIntOrNull() in 1..100000 && manualUnit.isNotBlank() else manualMinutes.toIntOrNull() in 1..1440), onClick = { model.saveCreatedHabitPlan(manualMethod, manualDays.toIntOrNull(), manualCount.toIntOrNull(), manualMinutes.toIntOrNull()?.times(60), manualUnit) }) {
                                            Text("保存手动方案")
                                        }
                                    }
                                    if (habitForm.saving) CircularProgressIndicator()
                                    habitForm.message?.let { Text(it) }
                                }
                            } else if (recordsViewing) {
                                OutlinedButton(onClick = {
                                    model.closeLedgerRecord(); ledgerViewing = true
                                }, modifier = Modifier.fillMaxWidth()) { Text("查看行动点收支明细") }
                                Text("打卡记录", style = MaterialTheme.typography.headlineMedium)
                                Text("选择习惯查看打卡历史", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (habitList.items.isEmpty()) AppEmptyState(AppSymbol.Records,"还没有打卡记录","完成习惯后，在这里回看每一次进步")
                                habitList.items.forEach { habit ->
                                    OutlinedButton(onClick = { historyEntryId=habit.id;model.openHabit(habit) },
                                        modifier = Modifier.fillMaxWidth()) { Text(habit.name) }
                                }
                            } else {
                                val latestAwards by rememberUpdatedState(habitList.recentAwards)
                                DisposableEffect(Unit) {
                                    onDispose {
                                        if (latestAwards.isNotEmpty()) model.clearRecentAwards()
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Surface(onClick = { profileViewing = true; model.refreshProfile() },
                                        shape = CircleShape, color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(52.dp)) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text((state.showcase?.nickname ?: signedInEmail).take(1).uppercase(),
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("你好，${state.showcase?.nickname ?: signedInEmail.substringBefore('@')}",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text("准备开始今天的冒险？", style = MaterialTheme.typography.titleLarge)
                                    }
                                }
                                if (state.busy) CircularProgressIndicator()
                                state.message?.let { Text(it) }
                                HomeBalancePanel(habitList.actionPointBalance, habitList.balancePending) {
                                    model.closeLedgerRecord(); ledgerViewing = true
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("今日习惯", style = MaterialTheme.typography.titleLarge,
                                        modifier = Modifier.weight(1f))
                                    habitList.capacity?.let { capacity ->
                                    Text("${capacity.activeCount}/${capacity.activeLimit}",
                                            color = MaterialTheme.colorScheme.primary)
                                    }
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
                                TextButton(enabled = !habitList.loading, onClick = model::refreshHabits) { Text("刷新习惯") }
                                
                                if (habitList.loading) CircularProgressIndicator()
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
                                RaidHomePanel(raidHome, model, onOpen = { id, createNew ->
                                    profileViewing = false; recordsViewing = false; ledgerViewing = false; raidEntry = true
                                    model.openRaidFromLobby(id, createNew)
                                }, onSquads = {
                                    profileViewing = false; recordsViewing = false; ledgerViewing = false; raidEntry = false
                                    model.loadSquads()
                                })
                            }
                        } else if (state.cleanupRequired) {
                            Text("本机登录状态清理失败，请重试清理")
                            Button(onClick = model::retrySessionCleanup) { Text("重试清理登录状态") }
                        } else if (recovering) {
                            Text("找回密码", style = MaterialTheme.typography.titleLarge)
                            Text("输入注册邮箱，获取密码重置链接。")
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
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii)
                            )
                            OutlinedTextField(
                                value = password, enabled = !state.busy, onValueChange = { password = it },
                                label = { Text("新密码") }, singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                            )
                            Button(enabled = !state.busy && resetToken.isNotBlank() && RegistrationRules.validPassword(password),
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
                            if (registering) {
                                Text("创建账号", style = MaterialTheme.typography.titleLarge)
                            }
                            OutlinedTextField(
                                value = email, enabled = !state.busy, onValueChange = { email = it; code = "" },
                                label = { Text("邮箱") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                isError = registering && email.isNotEmpty() && !RegistrationRules.validEmail(email),
                                supportingText = if (registering) {{ Text("请输入有效的邮箱地址") }} else null
                            )
                            OutlinedTextField(
                                value = password, onValueChange = { password = it },
                                label = { Text("密码") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                visualTransformation = PasswordVisualTransformation(),
                                isError = registering && password.isNotEmpty() && !RegistrationRules.validPassword(password),
                                supportingText = if (registering) {{ Text("密码须为 8 至 128 个字符，并包含字母和数字") }} else null
                            )
                            if (registering) {
                                OutlinedTextField(
                                    value = confirmation, onValueChange = { confirmation = it },
                                    label = { Text("确认密码") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    visualTransformation = PasswordVisualTransformation(),
                                    isError = confirmation.isNotEmpty() && password != confirmation,
                                    supportingText = if (confirmation.isNotEmpty() && password != confirmation) {
                                        { Text("两次输入的密码不一致") }
                                    } else null
                                )
                                OutlinedTextField(
                                    value = code, onValueChange = { code = normalizeRegistrationCode(it) },
                                    label = { Text("验证码") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                                )
                                TextButton(
                                    enabled = !state.busy && RegistrationRules.validEmail(email) && secondsLeft == 0,
                                    onClick = { model.sendRegistrationCode(email) }
                                ) { Text(if (secondsLeft > 0) "${secondsLeft} 秒后重发" else "发送验证码") }
                                Button(
                                    enabled = !state.busy && code.length == 6 &&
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
                                    enabled = !state.busy && email.isNotBlank() && password.isNotEmpty(),
                                    onClick = { model.login(email, password) }
                                ) { Text("登录") }
                                TextButton(enabled = !state.busy, onClick = {
                                    registering = true
                                    password = ""
                                    model.clearMessage()
                                }) { Text("没有账号？注册") }
                                TextButton(enabled = !state.busy, onClick = {
                                    recovering = true
                                    password = ""
                                    model.clearMessage()
                                }) { Text("忘记密码？") }
                            }
                            if (state.busy) CircularProgressIndicator()
                            state.message?.let { Text(it) }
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
                }
            }
        }
    }
}
