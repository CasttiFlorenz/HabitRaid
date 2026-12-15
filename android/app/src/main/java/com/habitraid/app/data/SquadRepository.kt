package com.habitraid.app.data

import org.json.JSONObject

data class SquadInfo(
    val id: String, val name: String, val description: String, val visibility: String,
    val memberLimit: Int, val memberCount: Int, val version: Int, val canEdit: Boolean, val canDisband: Boolean,
    val myRole: String? = null
) {
    fun validSettings(): Boolean {
        val trimmed = name.trim()
        return trimmed.codePointCount(0, trimmed.length) in 2..30 &&
            description.codePointCount(0, description.length) <= 300 &&
            memberLimit in maxOf(2, memberCount)..50 && visibility in setOf("private", "public")
    }
}

data class SquadPage(val items: List<SquadInfo> = emptyList(), val page: Int = 1, val hasMore: Boolean = false)
data class SquadMember(val membershipId: String, val role: String, val nickname: String?, val avatar: String?, val isMe: Boolean)
data class SquadMembersPage(val items: List<SquadMember> = emptyList(), val page: Int = 1, val hasMore: Boolean = false)
data class SquadInvitation(val id: String, val code: String?, val status: String, val expiresAtUtc: String?)
data class SquadInvitationPreview(val squadId: String, val name: String, val description: String,
    val visibility: String, val memberCount: Int, val memberLimit: Int, val expiresAtUtc: String)

interface SquadRepository {
    suspend fun squads(token: String, page: Int): SquadPage
    suspend fun squad(token: String, id: String): SquadInfo
    suspend fun updateSquad(token: String, changes: SquadInfo)
    suspend fun disbandSquad(token: String, id: String, expectedVersion: Int)
    suspend fun createSquad(token: String, name: String, description: String, visibility: String,
        memberLimit: Int, requestId: java.util.UUID): SquadInfo = throw UnsupportedOperationException()
    suspend fun members(token: String, id: String, page: Int = 1): SquadMembersPage = throw UnsupportedOperationException()
    suspend fun currentInvitation(token: String, id: String): SquadInvitation = throw UnsupportedOperationException()
    suspend fun createInvitation(token: String, id: String, requestId: java.util.UUID): SquadInvitation = throw UnsupportedOperationException()
    suspend fun revokeInvitation(token: String, id: String, invitationId: String): SquadInvitation = throw UnsupportedOperationException()
    suspend fun previewInvitation(token: String, code: String): SquadInvitationPreview = throw UnsupportedOperationException()
    suspend fun joinSquad(token: String, code: String, requestId: java.util.UUID): String = throw UnsupportedOperationException()
    suspend fun leaveSquad(token: String, id: String, membershipId: String) { throw UnsupportedOperationException() }
    suspend fun removeSquadMember(token: String, id: String, membershipId: String) { throw UnsupportedOperationException() }
    suspend fun transferSquadLeadership(token: String, id: String, membershipId: String) { throw UnsupportedOperationException() }
}

internal fun JSONObject.squadInfo(): SquadInfo {
    val permissions = getJSONObject("permissions")
    return SquadInfo(
        getString("id"), getString("name"), getString("description"), getString("visibility"),
        getInt("memberLimit"), getInt("memberCount"), getInt("version"),
        permissions.getBoolean("canEdit"), permissions.getBoolean("canDisband"),
        if (isNull("myRole")) null else optString("myRole")
    )
}
