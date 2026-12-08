package com.habitraid.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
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
import com.habitraid.app.ui.HabitNameRules

class MainActivity : ComponentActivity() {
    private val model: HomeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            var email by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var creatingHabit by remember { mutableStateOf(false) }
            var habitName by remember { mutableStateOf("") }
            var previewName by remember { mutableStateOf<String?>(null) }
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.systemBarsPadding().imePadding()
                            .verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("HabitRaid", style = MaterialTheme.typography.headlineMedium)
                        val signedInEmail = state.email
                        if (signedInEmail != null) {
                            if (creatingHabit) {
                                Text("创建习惯", style = MaterialTheme.typography.titleLarge)
                                TextButton(onClick = { creatingHabit = false; previewName = null }) {
                                    Text("返回首页")
                                }
                                OutlinedTextField(
                                    value = habitName,
                                    onValueChange = { habitName = it; previewName = null },
                                    label = { Text("习惯名称") },
                                    supportingText = { Text("请输入 2–30 个字符；首尾空格不计入名称") },
                                    isError = habitName.isNotEmpty() && !HabitNameRules.isValid(habitName),
                                    singleLine = true
                                )
                                Text("初始打卡方式：确认完成")
                                Button(
                                    enabled = HabitNameRules.isValid(habitName),
                                    onClick = { previewName = HabitNameRules.normalize(habitName) }
                                ) { Text("下一步") }
                                previewName?.let { name ->
                                    Text("方案预览", style = MaterialTheme.typography.titleMedium)
                                    Text("习惯：$name")
                                    Text("打卡方式：确认完成")
                                }
                            } else {
                                Text("已登录 $signedInEmail")
                                Button(onClick = { habitName = ""; previewName = null; creatingHabit = true }) {
                                    Text("创建习惯")
                                }
                                Button(onClick = {
                                    creatingHabit = false
                                    habitName = ""
                                    previewName = null
                                    model.signOut()
                                }) { Text("退出登录") }
                            }
                        } else {
                            OutlinedTextField(
                                value = email, onValueChange = { email = it },
                                label = { Text("邮箱") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
                            )
                            OutlinedTextField(
                                value = password, onValueChange = { password = it },
                                label = { Text("密码") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                visualTransformation = PasswordVisualTransformation()
                            )
                            val canSubmit = !state.busy && email.isNotBlank() && password.isNotEmpty()
                            Button(enabled = canSubmit, onClick = {
                                model.submit(email, password, register = false)
                                password = ""
                            }) { Text("登录") }
                            TextButton(enabled = canSubmit, onClick = {
                                model.submit(email, password, register = true)
                                password = ""
                            }) { Text("注册") }
                            if (state.busy) CircularProgressIndicator()
                            state.message?.let { Text(it) }
                        }
                    }
                }
            }
        }
    }
}
