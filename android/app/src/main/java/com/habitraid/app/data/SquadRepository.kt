package com.habitraid.app.data

import org.json.JSONObject

data class SquadInfo(
    val id: String, val name: String, val description: String, val visibility: String,
    val memberLimit: Int, val memberCount: Int, val version: Int, val canEdit: Boolean, val canDisband: Boolean
) {
    fun validSettings(): Boolean {
        val trimmed = name.trim()
        return trimmed.codePointCount(0, trimmed.length) in 2..30 &&
            description.codePointCount(0, description.length) <= 300 &&
            memberLimit in maxOf(2, memberCount)..50 && visibility in setOf("private", "public")
    }
}

data class SquadPage(val items: List<SquadInfo> = emptyList(), val page: Int = 1, val hasMore: Boolean = false)

interface SquadRepository {
    suspend fun squads(token: String, page: Int): SquadPage
    suspend fun squad(token: String, id: String): SquadInfo
    suspend fun updateSquad(token: String, changes: SquadInfo)
    suspend fun disbandSquad(token: String, id: String, expectedVersion: Int)
}

internal fun JSONObject.squadInfo(): SquadInfo {
    val permissions = getJSONObject("permissions")
    return SquadInfo(
        getString("id"), getString("name"), getString("description"), getString("visibility"),
        getInt("memberLimit"), getInt("memberCount"), getInt("version"),
        permissions.getBoolean("canEdit"), permissions.getBoolean("canDisband")
    )
}
