package com.habitraid.app

import android.os.Bundle
import android.os.Build
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
            val ledgerState by model.actionPointLedger.collectAsStateWithLifecycle()
            val ledgerRecord by model.ledgerRecord.collectAsStateWithLifecycle()
            val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) model.refreshHabits()
            }
            var email by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var code by remember { mutableStateOf("") }
            var secondsLeft by remember { mutableIntStateOf(0) }
            var confirmation by remember { mutableStateOf("") }
            var registering by remember { mutableStateOf(false) }
            var recovering by remember { mutableStateOf(false) }
            var deletionView by remember { mutableStateOf(false) }
            var profileEditing by remember { mutableStateOf(false) }
            var profileViewing by remember { mutableStateOf(false) }
            var recordsViewing by remember { mutableStateOf(false) }
            var ledgerViewing by remember { mutableStateOf(false) }
            LaunchedEffect(ledgerViewing) {
                if (ledgerViewing) model.loadActionPointLedger()
            }
            var raidEntry by remember { mutableStateOf(false) }
            var nickname by remember { mutableStateOf("") }
            var avatar by remember { mutableStateOf("") }
            var timeZone by remember { mutableStateOf("Asia/Shanghai") }
            var resetToken by remember { mutableStateOf(intent?.data?.fragment?.removePrefix("token=") ?: "") }
            var creatingHabit by remember { mutableStateOf(false) }
            var editingHabitPlan by remember { mutableStateOf(false) }
            var showingHistory by remember { mutableStateOf(false) }
            var confirmingHabitDelete by remember { mutableStateOf(false) }
            var agentPreferences by remember { mutableStateOf("") }
            var habitAgentPreferences by remember { mutableStateOf("") }
            var previousSignedInEmail by remember { mutableStateOf<String?>(null) }
            val returnToCheckIns = {
                profileViewing = false; recordsViewing = false; ledgerViewing = false
                raidEntry = false; creatingHabit = false; profileEditing = false
                model.returnToCheckIns()
            }
            LaunchedEffect(state.email) {
                if (previousSignedInEmail != null && state.email == null) {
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
                                    agentPreferences = ""
                }
                previousSignedInEmail = state.email
            }
            BackHandler(enabled = !state.restoring && state.email == null && !registering && !recovering) { finish() }
            BackHandler(enabled = state.email != null && habitDetail.habit == null &&
                !squadPanel.open && (ledgerViewing || recordsViewing || profileViewing || profileEditing || creatingHabit)) {
                recordsViewing = false
                ledgerViewing = false
                profileViewing = false
                profileEditing = false
                creatingHabit = false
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
                editingHabitPlan = false
                showingHistory = false
                habitAgentPreferences = ""
                confirmingHabitDelete = false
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
            val closeReport: () -> Unit = {
                profileViewing=false;recordsViewing=false;ledgerViewing=false;raidEntry=false;creatingHabit=false;profileEditing=false
                model.closeRaidReport()
            }
            BackHandler(enabled=raidReport.runId!=null,onBack=closeReport)
            LaunchedEffect(raidCheckInReturn?.target?.runId,habitDetail.habit?.id,squadPanel.raid.battleTarget?.runId,raidReport.runId) {
                if(raidCheckInReturn!=null || squadPanel.raid.battleTarget!=null || raidReport.runId!=null)mainScroll.scrollTo(0)
            }
            HabitRaidTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                  Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    Column(
                        modifier = Modifier.imePadding()
                            .weight(1f).verticalScroll(mainScroll)
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        val signedInEmail = state.email
                        if (signedInEmail == null) Text("HabitRaid", style = MaterialTheme.typography.headlineMedium)
                        if (state.restoring) {
                            Text("正在恢复登录状态")
                            CircularProgressIndicator()
                        } else if (signedInEmail != null) {
                            if(raidReport.runId==null && !squadPanel.raid.open && habitDetail.habit==null)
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
                                var showHabitSettings by remember(detailHabit.id) { mutableStateOf(false) }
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
                                    TextButton(onClick = { showingHistory = false }) { Text("返回打卡") }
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
                                            Text("计时目标：${plan.targetDurationSeconds ?: 0} 秒")
                                            Text("${(timer?.elapsedSeconds ?: 0) / 60}:${((timer?.elapsedSeconds ?: 0) % 60).toString().padStart(2, '0')}",
                                                style = MaterialTheme.typography.headlineMedium,
                                                color = MaterialTheme.colorScheme.primary)
                                            Text("${timer?.status ?: if (habitDetail.timerLookup == com.habitraid.app.ui.TimerLookup.Ready) "未开始" else "待查询"}",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (timer != null && (plan.targetDurationSeconds ?: 0) > 0)
                                                LinearProgressIndicator(progress = { (timer.elapsedSeconds.toFloat() /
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
                                if (raidEntry) RaidLobbyPanel(squadPanel, model, returnToCheckIns)
                                else SquadSettingsPanel(squadPanel, model, returnToCheckIns)
                            } else if (ledgerViewing) {
                                ActionPointLedgerPanel(ledgerState, ledgerRecord, model) {
                                    ledgerViewing = false
                                    model.closeLedgerRecord()
                                }
                            } else if (profileViewing) {
                                Text("我的", style = MaterialTheme.typography.headlineMedium)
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
                                TextButton(enabled = !state.busy, onClick = { profileEditing = false; model.clearMessage() }) {
                                    Text("返回首页")
                                }
                                OutlinedTextField(value = nickname, onValueChange = { nickname = it },
                                    enabled = !state.busy, label = { Text("昵称（2–20 个字符）") }, singleLine = true)
                                OutlinedTextField(value = avatar, onValueChange = { avatar = it },
                                    enabled = !state.busy, label = { Text("头像资源键（可选）") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                                OutlinedTextField(value = timeZone, onValueChange = { timeZone = it },
                                    enabled = !state.busy, label = { Text("时区") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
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
                                OutlinedTextField(
                                    value = agentPreferences,
                                    onValueChange = { agentPreferences = it },
                                    enabled = !habitForm.saving,
                                    label = { Text("Agent 偏好（可选）") },
                                    supportingText = { Text("例如：晚上进行、每次 20 分钟") },
                                    singleLine = false
                                )
                                Text("可选择 Agent 建议，或手动设置次数/计时方案")
                                Button(
                                    enabled = !habitForm.saving && HabitNameRules.isValid(habitForm.name),
                                    onClick = model::previewHabit
                                ) { Text("下一步") }
                                habitForm.previewName?.let { name ->
                                    Text("方案预览", style = MaterialTheme.typography.titleMedium)
                                    Text("习惯：$name")
                                    Text("先让 Agent 根据习惯目标生成初始打卡方案，再确认保存。")
                                    Button(enabled = !habitForm.saving, onClick = { model.requestAgentSuggestion(agentPreferences.trim().ifBlank { null }) }) {
                                        Text(if (habitForm.saving) "处理中" else "获取 Agent 建议")
                                    }
                                    OutlinedButton(enabled = !habitForm.saving && habitForm.agentSuggestion == null, onClick = model::chooseManualConfiguration) {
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
                                        var manualMethod by remember(habitForm.previewName) { mutableStateOf("count") }
                                        var manualDays by remember(habitForm.previewName) { mutableStateOf("") }
                                        var manualCount by remember(habitForm.previewName) { mutableStateOf("") }
                                        var manualUnit by remember(habitForm.previewName) { mutableStateOf("") }
                                        var manualMinutes by remember(habitForm.previewName) { mutableStateOf("") }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(onClick = { manualMethod = "count" }) { Text("次数") }
                                            OutlinedButton(onClick = { manualMethod = "timed" }) { Text("计时") }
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
                                if (habitList.items.isEmpty()) Text("暂无习惯记录")
                                habitList.items.forEach { habit ->
                                    OutlinedButton(onClick = { model.openHabit(habit) },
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
                                RaidHomePanel(raidHome, model, onOpen = { id, createNew ->
                                    profileViewing = false; recordsViewing = false; ledgerViewing = false; raidEntry = true
                                    model.openRaidFromLobby(id, createNew)
                                }, onSquads = {
                                    profileViewing = false; recordsViewing = false; ledgerViewing = false; raidEntry = false
                                    model.loadSquads()
                                })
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
                                        }) { Text("＋ 新建") }
                                }
                                habitList.capacity?.let { capacity ->
                                    if (capacity.activeCount >= capacity.activeLimit)
                                        Text("活跃习惯已满，请先归档一个习惯再创建或恢复")
                                }
                                TextButton(enabled = !habitList.loading, onClick = model::refreshHabits) { Text("刷新习惯") }
                                
                                if (habitList.loading) CircularProgressIndicator()
                                habitList.message?.let { Text(it) }
                                if (!habitList.loading && habitList.items.isEmpty() && habitList.message == null) {
                                    Text("还没有习惯")
                                }
                                habitList.items.forEach { habit ->
                                    HabitHomeCardView(habit, habitList.cards[habit.id], habitList.recentAwards[habit.id],
                                        enabled = !habitList.loading, onOpen = { model.openHabit(habit) })
                                }
                                if (habitList.archived.isNotEmpty()) {
                                    Text("已归档习惯", style = MaterialTheme.typography.titleMedium)
                                    habitList.archived.forEach { habit ->
                                        TextButton(onClick = { model.openHabit(habit) }) { Text(habit.name) }
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("团队副本", style = MaterialTheme.typography.titleLarge,
                                        modifier = Modifier.weight(1f))
                                    TextButton(onClick = { raidEntry = true; model.loadSquads() }) { Text("查看详情 ›") }
                                }
                                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surface) {
                                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Text("和小队一起开启冒险", style = MaterialTheme.typography.titleMedium)
                                        Text("查看可用副本和小队备战配置",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Button(onClick = { raidEntry = true; model.loadSquads() },
                                            modifier = Modifier.fillMaxWidth()) {
                                            Text("查看团队副本")
                                        }
                                    }
                                }
                            }
                        } else if (state.cleanupRequired) {
                            Text("本机登录状态清理失败，请重试清理")
                            Button(onClick = model::retrySessionCleanup) { Text("重试清理登录状态") }
                        } else if (recovering) {
                            Text("找回密码", style = MaterialTheme.typography.titleLarge)
                            Text("输入注册邮箱后提交；无论邮箱是否存在，页面都会显示统一提示。")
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
                                label = { Text("重置链接中的 token") }, singleLine = true,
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
                        !profileEditing && !deletionView && !squadPanel.raid.open && raidReport.runId==null) {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            NavigationBarItem(selected = !squadPanel.open && !profileViewing && !recordsViewing,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; model.closeSquads(); raidEntry = false;
                                    profileViewing = false; recordsViewing = false },
                                icon = { Text("⌂") }, label = { Text("今日") })
                            NavigationBarItem(selected = squadPanel.open && !raidEntry,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; profileViewing = false; recordsViewing = false;
                                    raidEntry = false; model.loadSquads() },
                                icon = { Text("♧") }, label = { Text("小队") })
                            NavigationBarItem(selected = squadPanel.open && raidEntry,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; profileViewing = false; recordsViewing = false;
                                    raidEntry = true; model.loadSquads() },
                                icon = { Text("◇") }, label = { Text("副本") })
                            NavigationBarItem(selected = recordsViewing,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; model.closeSquads(); profileViewing = false; recordsViewing = true },
                                icon = { Text("▤") }, label = { Text("记录") })
                            NavigationBarItem(selected = profileViewing,
                                onClick = { model.interruptRaidReturnLookup(); ledgerViewing = false; model.closeSquads(); recordsViewing = false;
                                    profileViewing = true; model.refreshProfile() },
                                icon = { Text("○") }, label = { Text("我的") })
                        }
                    }
                  }
                }
            }
        }
    }
}
