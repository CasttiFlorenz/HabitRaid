package com.habitraid.app

import android.os.Bundle
import kotlinx.coroutines.delay
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.habitraid.app.ui.HomeViewModel
import com.habitraid.app.ui.ProfileDecorations
import com.habitraid.app.ui.SquadSettingsPanel
import com.habitraid.app.ui.RegistrationRules
import com.habitraid.app.ui.HabitNameRules
import com.habitraid.app.data.KeystoreSessionStore

class MainActivity : ComponentActivity() {
    private val model: HomeViewModel by viewModels {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                HomeViewModel(sessionStore = KeystoreSessionStore(applicationContext)) as T
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model.restoreSession()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val habitForm by model.habitForm.collectAsStateWithLifecycle()
            val habitList by model.habitList.collectAsStateWithLifecycle()
            val squadPanel by model.squadPanel.collectAsStateWithLifecycle()
            val habitDetail by model.habitDetail.collectAsStateWithLifecycle()
            var email by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var code by remember { mutableStateOf("") }
            var secondsLeft by remember { mutableIntStateOf(0) }
            var confirmation by remember { mutableStateOf("") }
            var registering by remember { mutableStateOf(false) }
            var recovering by remember { mutableStateOf(false) }
            var deletionView by remember { mutableStateOf(false) }
            var profileEditing by remember { mutableStateOf(false) }
            var nickname by remember { mutableStateOf("") }
            var avatar by remember { mutableStateOf("") }
            var timeZone by remember { mutableStateOf("Asia/Shanghai") }
            var resetToken by remember { mutableStateOf(intent?.data?.fragment?.removePrefix("token=") ?: "") }
            var creatingHabit by remember { mutableStateOf(false) }
            var previousSignedInEmail by remember { mutableStateOf<String?>(null) }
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
                    creatingHabit = false
                }
                previousSignedInEmail = state.email
            }
            BackHandler(enabled = !state.restoring && state.email == null && !registering && !recovering) { finish() }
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
                if (state.email != null && !creatingHabit) model.refreshHabits()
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
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.systemBarsPadding().imePadding()
                            .verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("HabitRaid", style = MaterialTheme.typography.headlineMedium)
                        val signedInEmail = state.email
                        if (state.restoring) {
                            Text("正在恢复登录状态")
                            CircularProgressIndicator()
                        } else if (signedInEmail != null) {
                            val detailHabit = habitDetail.habit
                            if (detailHabit != null) {
                                Text("习惯：${detailHabit.name}", style = MaterialTheme.typography.titleLarge)
                                TextButton(enabled = !habitDetail.busy, onClick = model::closeHabit) { Text("返回首页") }
                                habitDetail.plan?.let { plan ->
                                    Text("当前方案：${if (plan.method == "count") "次数" else "计时"}，每周 ${plan.weeklyTargetDays ?: "未设置"} 天")
                                    var days by remember(plan) { mutableStateOf(plan.weeklyTargetDays?.toString().orEmpty()) }
                                    var count by remember(plan) { mutableStateOf(plan.targetCount?.toString().orEmpty()) }
                                    var unit by remember(plan) { mutableStateOf(plan.unit.orEmpty()) }
                                    OutlinedTextField(value = days, onValueChange = { days = it }, label = { Text("每周达标天数") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                    OutlinedTextField(value = count, onValueChange = { count = it }, label = { Text("每日次数") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                    OutlinedTextField(value = unit, onValueChange = { unit = it }, label = { Text("单位") }, singleLine = true)
                                    Button(enabled = !habitDetail.busy, onClick = { model.savePlan("count", days.toIntOrNull(), count.toIntOrNull(), null, unit.ifBlank { null }) }) { Text("保存方案") }
                                    var actual by remember { mutableStateOf("1") }
                                    OutlinedTextField(value = actual, onValueChange = { actual = it }, label = { Text("本次完成数量") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                                    Button(enabled = !habitDetail.busy, onClick = { model.submitCheckIn(actual.toIntOrNull() ?: 0) }) { Text("提交打卡") }
                                }
                                habitDetail.progress?.let { Text("本周进度：${it.achievedDays}/${it.targetDays ?: "-"}，今日${if (it.todayAchieved) "已达标" else "未达标"}") }
                                Button(enabled = !habitDetail.busy, onClick = model::loadHistory) { Text("查看打卡历史") }
                                habitDetail.history.forEach { record ->
                                    Text("${record.status} · ${record.actualValue ?: "-"} · ${record.pointsAwarded} 点")
                                    if (record.status == "Valid") Button(enabled = !habitDetail.busy, onClick = { model.withdrawCheckIn(record) }) { Text("撤回") }
                                }
                                if (habitDetail.busy) CircularProgressIndicator()
                                habitDetail.message?.let { Text(it) }
                            } else if (squadPanel.open) {
                                SquadSettingsPanel(squadPanel, model)
                            } else if (profileEditing) {
                                Text("编辑本人资料", style = MaterialTheme.typography.titleLarge)
                                TextButton(enabled = !state.busy, onClick = { profileEditing = false; model.clearMessage() }) {
                                    Text("返回首页")
                                }
                                OutlinedTextField(value = nickname, onValueChange = { nickname = it },
                                    enabled = !state.busy, label = { Text("昵称（2–20 个字符）") }, singleLine = true)
                                OutlinedTextField(value = avatar, onValueChange = { avatar = it },
                                    enabled = !state.busy, label = { Text("头像资源键（可选）") }, singleLine = true)
                                OutlinedTextField(value = timeZone, onValueChange = { timeZone = it },
                                    enabled = !state.busy, label = { Text("时区") }, singleLine = true)
                                Button(enabled = !state.busy && nickname.trim().codePointCount(0, nickname.trim().length) in 2..20 && timeZone.isNotBlank(),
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
                                    model.clearHabitForm()
                                    model.clearMessage()
                                }) {
                                    Text("返回首页")
                                }
                                OutlinedTextField(
                                    value = habitForm.name,
                                    onValueChange = model::updateHabitName,
                                    enabled = !habitForm.saving,
                                    label = { Text("习惯名称") },
                                    supportingText = { Text("请输入 2–30 个字符；首尾空格不计入名称") },
                                    isError = habitForm.name.isNotEmpty() && !HabitNameRules.isValid(habitForm.name),
                                    singleLine = true
                                )
                                Text("初始打卡方式：确认完成")
                                Button(
                                    enabled = !habitForm.saving && HabitNameRules.isValid(habitForm.name),
                                    onClick = model::previewHabit
                                ) { Text("下一步") }
                                habitForm.previewName?.let { name ->
                                    Text("方案预览", style = MaterialTheme.typography.titleMedium)
                                    Text("习惯：$name")
                                    Text("打卡方式：确认完成")
                                    Button(enabled = !habitForm.saving, onClick = model::saveHabit) {
                                        Text(if (habitForm.saving) "保存中" else "保存习惯")
                                    }
                                    if (habitForm.saving) CircularProgressIndicator()
                                    habitForm.message?.let { Text(it) }
                                }
                            } else {
                                Text("已登录 $signedInEmail")
                                Button(enabled = !state.busy, onClick = model::refreshProfile) {
                                    Text("查看本人资料")
                                }
                                state.showcase?.let { ProfileDecorations(it) }
                                Button(enabled = !state.busy, onClick = { model.loadSquads() }) {
                                    Text("小队资料")
                                }
                                if (state.busy) CircularProgressIndicator()
                                state.message?.let { Text(it) }
                                Text("我的习惯", style = MaterialTheme.typography.titleLarge)
                                Button(enabled = !habitList.loading, onClick = model::refreshHabits) {
                                    Text("刷新习惯")
                                }
                                if (habitList.loading) CircularProgressIndicator()
                                habitList.message?.let { Text(it) }
                                if (!habitList.loading && habitList.items.isEmpty() && habitList.message == null) {
                                    Text("还没有习惯")
                                }
                                habitList.items.forEach { habit ->
                                    TextButton(onClick = { model.openHabit(habit) }) { Text(habit.name) }
                                }
                                Button(onClick = {
                                    model.clearMessage()
                                    model.clearHabitForm()
                                    creatingHabit = true
                                }) {
                                    Text("创建习惯")
                                }
                                Button(enabled = !state.busy, onClick = {
                                    val profile = state.showcase
                                    nickname = profile?.nickname.orEmpty()
                                    avatar = profile?.avatar.orEmpty()
                                    timeZone = profile?.timeZone ?: "UTC"
                                    profileEditing = true
                                    model.clearMessage()
                                }) { Text("编辑本人资料") }
                                Button(enabled = !state.busy, onClick = {
                                    deletionView = true
                                    model.clearMessage()
                                    model.loadDeletionStatus()
                                }) { Text("账号注销") }
                                Button(enabled = !state.busy, onClick = {
                                    creatingHabit = false
                                    model.signOut()
                                }) { Text("退出登录") }
                            }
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
                                label = { Text("重置链接中的 token") }, singleLine = true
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
                }
            }
        }
    }
}
