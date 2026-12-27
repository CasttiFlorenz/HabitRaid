package com.habitraid.app.data

import org.junit.Assert.*
import org.junit.Test

class AgentSettingsTest {
    @Test fun credentialsAreWriteOnlyAndBlankPreservesExistingKey() {
        val settings = parseAgentSettings(
            """{"baseUrl":"https://api.example.test/v1","defaultBaseUrl":"https://agi.tongji.edu.cn/v1",
                "model":"test-v2","defaultModel":"test","hasPersonalKey":true,"isDefault":false,"apiKey":"never-display"}"""
        )
        assertTrue(settings.hasPersonalKey)
        assertFalse(settings.toString().contains("never-display"))
        val keep = agentSettingsPayload(settings.baseUrl, " test-v2 ", " ")
        assertEquals("test-v2", keep.getString("model"))
        assertFalse(keep.has("apiKey"))
        assertFalse(keep.has("clearApiKey"))
        val replace = agentSettingsPayload(settings.defaultBaseUrl + "/", "test-v2", " test-key ")
        assertEquals(settings.defaultBaseUrl, replace.getString("baseUrl"))
        assertEquals("test-key", replace.getString("apiKey"))
        assertFalse(replace.has("clearApiKey"))
        assertFalse(settings.needsNewKey(settings.baseUrl + "/"))
        assertTrue(settings.needsNewKey(settings.defaultBaseUrl))
        assertTrue(settings.needsNewKey(settings.baseUrl + "/other"))
        assertTrue(settings.copy(hasPersonalKey = false).needsNewKey(settings.baseUrl))
    }

    @Test fun gatewayRequiresHttpsAndNoEmbeddedCredentialsOrParameters() {
        assertTrue(validAgentGateway("https://agi.tongji.edu.cn/v1"))
        listOf("http://api.example.test", "https://user:pass@api.example.test", "https://api.example.test/?key=unsafe",
            "https://api.example.test/#part", "https://api.example.test/" + "x".repeat(512), "invalid").forEach {
            assertFalse(validAgentGateway(it))
        }
    }

    @Test fun modelNamesAllowProviderPrefixesButNotEndpointUrls() {
        assertTrue(validModelName("vendor/test_model-2.1:small"))
        assertTrue(validModelName("x".repeat(128)))
        listOf("", "_invalid", "bad name", "https://invalid.test", "x".repeat(129)).forEach {
            assertFalse(validModelName(it))
        }
    }
}
