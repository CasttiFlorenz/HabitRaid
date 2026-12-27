package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.habitraid.app.data.AgentSettings
import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.validModelName
import com.habitraid.app.data.validAgentGateway
import com.habitraid.app.data.needsNewKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AgentSettingsEntry(model: HomeViewModel, owner: String?, enabled: Boolean) {
    var open by remember(owner) { mutableStateOf(false) }
    var selected by remember(owner) { mutableStateOf("") }
    Surface(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppIcon(AppSymbol.Spark, tint = MaterialTheme.colorScheme.primary)
            Text("AI 模型设置", style = MaterialTheme.typography.titleMedium)
            Text(selected, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            AppIcon(AppSymbol.Arrow)
        }
    }
    if (open) AgentSettingsDialog(model, onClose = { open = false }, onSaved = {
        selected = if (it.hasPersonalKey) it.model else "未配置"
        open = false
    })
}

@Composable
private fun AgentSettingsDialog(model: HomeViewModel, onClose: () -> Unit, onSaved: (AgentSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf<AgentSettings?>(null) }
    var gateway by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    // Keep the key out of saved state, preferences and the view model.
    var secret by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    fun request(load: Boolean = false, operation: suspend () -> AgentSettings) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val result = operation()
                if (load) {
                    settings = result
                    gateway = result.baseUrl
                    name = result.model
                } else {
                    secret = ""
                    onSaved(result)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                error = when ((failure as? ApiFailure)?.errorCode) {
                    "personal_key_required" -> "请输入个人 API 密钥"
                    "new_key_required" -> "更换网关后，请重新输入个人 API 密钥"
                    "invalid_agent_settings" -> "请检查公网 HTTPS 网关、模型名称和个人 API 密钥"
                    else -> if (load) "无法加载模型设置" else "无法更新模型设置，请重试"
                }
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { request(load = true, operation = model::loadAgentSettings) }
    Dialog(onDismissRequest = { if (!busy) onClose() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("AI 模型设置", style = MaterialTheme.typography.titleLarge)
                val current = settings
                if (current == null) {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else TextButton(onClick = { request(load = true, operation = model::loadAgentSettings) }) {
                        Text("重新加载")
                    }
                } else if (confirmReset) {
                    Text("清除网关、模型和个人 API 密钥？已生成的周报仍可查看。")
                    AppButton(onClick = { request(operation = model::resetAgentSettings) },
                        enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("确认清除") }
                    TextButton(enabled = !busy, onClick = { confirmReset = false }) { Text("取消") }
                } else {
                    val valid = validModelName(name.trim())
                    val validGateway = validAgentGateway(gateway.trim())
                    val needsKey = current.needsNewKey(gateway)
                    val changed = name.trim() != current.model || secret.isNotBlank() || needsKey
                    AppTextField(gateway, {
                        if (it != gateway) secret = ""
                        gateway = it
                        error = null
                    }, enabled = !busy, singleLine = true, label = { Text("API 网关") },
                        isError = gateway.isNotBlank() && !validGateway,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    AppTextField(name, { name = it; error = null }, enabled = !busy, singleLine = true,
                        label = { Text("模型名称") }, isError = name.isNotBlank() && !valid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
                    AppTextField(secret, { secret = it; error = null }, enabled = !busy, singleLine = true,
                        label = { Text(if (needsKey) "个人 API 密钥" else "替换 API 密钥") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation())
                    AppButton(modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && validGateway && valid && changed && (!needsKey || secret.isNotBlank()),
                        onClick = { request { model.saveAgentSettings(gateway, name, secret) } }) {
                        Text("保存设置")
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (current.hasPersonalKey) Arrangement.SpaceBetween else Arrangement.End) {
                        if (current.hasPersonalKey) TextButton(enabled = !busy, onClick = {
                            error = null
                            confirmReset = true
                        }) { Text("清除配置", color = MaterialTheme.colorScheme.error) }
                        TextButton(enabled = !busy, onClick = onClose) { Text("取消") }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
