package com.habitraid.app.data

data class RaidChallenge(val version: Int, val difficulty: String, val nightDamage: Int,
    val experiencePercent: Int)

data class RaidDuration(val minimum: Int, val maximum: Int, val step: Int)
data class RaidCosts(val attack: Int = 0, val defense: Int = 0, val support: Int = 0,
    val rescue: Int = 0, val unit: String = "action_points")
data class RaidDifficultyStats(val bossMaxHp: Int, val bossDefense: Int, val hpPerExtraPlayer: Int,
    val victoryExperience: Int)
data class RaidOption(val templateId: String, val templateVersion: Int, val name: String,
    val selectable: Boolean, val disabledReasons: List<String>, val minimumPlayers: Int,
    val objectives: List<String>, val duration: RaidDuration, val difficulties: List<String>,
    val minimumLevel: Int = 1, val costs: RaidCosts = RaidCosts(),
    val stats: Map<String, RaidDifficultyStats> = emptyMap(),
    val challenges: List<RaidChallenge> = emptyList())
data class RaidPreparationMember(val membershipId: String, val participating: Boolean?)
data class RaidPreparation(val preparationId: String, val version: Int, val templateId: String,
    val templateVersion: Int, val objective: String, val durationMinutes: Int, val difficulty: String,
    val readyCount: Int, val members: List<RaidPreparationMember>, val challenge: RaidChallenge? = null)
data class RaidPreparationInput(val preparationId: String?, val expectedVersion: Int?, val templateId: String,
    val templateVersion: Int, val participantMembershipIds: List<String>, val objective: String,
    val durationMinutes: Int, val difficulty: String)

interface RaidPreparationRepository {
    suspend fun raidOptions(token: String, squadId: String): List<RaidOption>
    suspend fun raidPreparation(token: String, squadId: String): RaidPreparation?
    suspend fun saveRaidPreparation(token: String, squadId: String, input: RaidPreparationInput): RaidPreparation
    suspend fun chooseRaidParticipation(token: String, squadId: String, preparationId: String,
        version: Int, participating: Boolean) { throw UnsupportedOperationException() }
    suspend fun raidReadiness(token: String, squadId: String): RaidReadiness =
        throw UnsupportedOperationException()
    suspend fun startRaid(token: String, squadId: String, preparationId: String, version: Int): RaidStartReceipt =
        throw UnsupportedOperationException()
}

data class RaidStartReceipt(val runId: String, val preparationId: String, val version: Int)

data class RaidCharacter(val membershipId: String, val level: Int, val maxHp: Int,
    val attack: Int, val defense: Int)
data class RaidRisk(val missedHabits: Int, val nightDamage: Int, val shield: Int)
data class RaidPreview(val bossMaxHp: Int, val bossDefense: Int, val characters: List<RaidCharacter>,
    val nextMidnight: String?, val myRisk: RaidRisk?, val endsAt: String? = null)
data class RaidAffordability(val attack: Boolean, val defense: Boolean, val support: Boolean, val rescue: Boolean)
data class RaidReadiness(val preparation: RaidPreparation, val canStart: Boolean,
    val blockers: List<String>, val canConfigure: Boolean, val canChoose: Boolean,
    val runId: String?, val preview: RaidPreview?, val canAfford: RaidAffordability?)

data class RaidLobby(val phase: String, val preparationId: String?, val version: Int?, val runId: String?,
    val canCreate: Boolean, val canConfigure: Boolean, val canChoose: Boolean, val canStart: Boolean, val canCancel: Boolean)
data class RaidRunOverview(val runId: String, val phase: String, val endsAt: String, val endReason: String?,
    val bossName: String, val bossHp: Int, val bossMaxHp: Int)

interface RaidContinuityRepository {
    suspend fun raidLobby(token: String, squadId: String): RaidLobby
    suspend fun cancelRaidPreparation(token: String, squadId: String, preparationId: String, version: Int)
    suspend fun raidRunOverview(token: String, squadId: String, runId: String): RaidRunOverview
}
