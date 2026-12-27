package com.habitraid.app.data

import org.json.JSONObject
import java.net.URI

data class AgentSettings(
    val baseUrl: String,
    val defaultBaseUrl: String,
    val model: String,
    val defaultModel: String,
    val hasPersonalKey: Boolean,
    val isDefault: Boolean
)

internal fun parseAgentSettings(text: String) = JSONObject(text).run {
    AgentSettings(getString("baseUrl"), getString("defaultBaseUrl"), getString("model"), getString("defaultModel"),
        getBoolean("hasPersonalKey"), getBoolean("isDefault"))
}

internal const val AGENT_SETUP_HINT = "请先在「我的」→「AI 模型设置」中配置网关、模型和个人 API 密钥"

internal fun validAgentGateway(address: String): Boolean = runCatching {
    val uri = URI(address)
    address.length <= 512 && uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty() &&
        uri.userInfo == null && uri.query == null && uri.fragment == null
}.getOrDefault(false)

internal fun AgentSettings.needsNewKey(address: String) =
    !hasPersonalKey || baseUrl.trimEnd('/') != address.trim().trimEnd('/')

private val modelName = Regex("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")
internal fun validModelName(name: String) = modelName.matches(name) && "://" !in name

// Only the existing gateway can reuse the server-side credential.
internal fun agentSettingsPayload(baseUrl: String, model: String, key: String): JSONObject {
    require(validModelName(model.trim()) && validAgentGateway(baseUrl.trim()))
    return JSONObject().put("baseUrl", baseUrl.trim().trimEnd('/')).put("model", model.trim()).apply {
        if (key.isNotBlank()) put("apiKey", key.trim())
    }
}
