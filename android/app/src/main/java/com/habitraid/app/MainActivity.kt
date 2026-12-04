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

class MainActivity : ComponentActivity() {
    private val model: HomeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            var email by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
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
