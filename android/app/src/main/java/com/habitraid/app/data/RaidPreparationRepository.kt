package com.habitraid.app.data

data class RaidDuration(val minimum: Int, val maximum: Int, val step: Int)
data class RaidCosts(val attack: Int = 0, val defense: Int = 0, val support: Int = 0,
    val rescue: Int = 0, val unit: String = "action_points")
data class RaidOption(val templateId: String, val templateVersion: Int, val name: String,
    val selectable: Boolean, val disabledReasons: List<String>, val minimumPlayers: Int,
    val objectives: List<String>, val duration: RaidDuration, val difficulties: List<String>,
    val minimumLevel: Int = 1, val costs: RaidCosts = RaidCosts())
data class RaidPreparationMember(val membershipId: String, val participating: Boolean?)
data class RaidPreparation(val preparationId: String, val version: Int, val templateId: String,
    val templateVersion: Int, val objective: String, val durationMinutes: Int, val difficulty: String,
    val readyCount: Int, val members: List<RaidPreparationMember>)
data class RaidPreparationInput(val preparationId: String?, val expectedVersion: Int?, val templateId: String,
    val templateVersion: Int, val participantMembershipIds: List<String>, val objective: String,
    val durationMinutes: Int, val difficulty: String)

interface RaidPreparationRepository {
    suspend fun raidOptions(token: String, squadId: String): List<RaidOption>
    suspend fun raidPreparation(token: String, squadId: String): RaidPreparation?
    suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput): RaidPreparation
}
