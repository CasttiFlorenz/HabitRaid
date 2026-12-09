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
import com.habitraid.app.ui.RegistrationRules

class MainActivity : ComponentActivity() {
    private val model: HomeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            var email by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var confirmation by remember { mutableStateOf("") }
            var registering by remember { mutableStateOf(false) }
            LaunchedEffect(state.registrationSucceeded) {
                if (state.registrationSucceeded) {
                    registering = false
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
                        if (signedInEmail != null) {
                            Text("已登录 $signedInEmail")
                            Button(onClick = model::signOut) { Text("退出登录") }
                        } else {
                            if (registering) {
                                Text("创建账号", style = MaterialTheme.typography.titleLarge)
                            }
                            OutlinedTextField(
                                value = email, onValueChange = { email = it },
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
                                supportingText = if (registering) {{ Text("密码须为 8 至 128 个字符") }} else null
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
                                Button(
                                    enabled = !state.busy && RegistrationRules.canSubmit(email, password, confirmation),
                                    onClick = { model.submit(email, password, register = true) }
                                ) { Text("注册") }
                                TextButton(enabled = !state.busy, onClick = {
                                    registering = false
                                    confirmation = ""
                                    model.clearMessage()
                                }) { Text("返回登录") }
                            } else {
                                Button(
                                    enabled = !state.busy && email.isNotBlank() && password.isNotEmpty(),
                                    onClick = { model.submit(email, password, register = false) }
                                ) { Text("登录") }
                                TextButton(enabled = !state.busy, onClick = {
                                    registering = true
                                    password = ""
                                    model.clearMessage()
                                }) { Text("没有账号？注册") }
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
