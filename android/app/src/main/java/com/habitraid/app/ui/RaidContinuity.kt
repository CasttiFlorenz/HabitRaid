package com.habitraid.app.ui

import com.habitraid.app.data.RaidLobby
import com.habitraid.app.data.SquadInfo

data class RaidHomeState(val squads: List<SquadInfo> = emptyList(), val selectedSquadId: String? = null,
    val lobby: RaidLobby? = null, val loading: Boolean = false, val loaded: Boolean = false, val message: String? = null,
    val lobbies: Map<String, RaidLobby> = emptyMap())

data class RaidLobbyContent(val title: String, val action: String?, val explanation: String, val canCreate: Boolean,
    val openPreparation: Boolean = false)

fun raidLobbyContent(lobby: RaidLobby?): RaidLobbyContent = when (lobby?.phase) {
    "none" -> RaidLobbyContent("暂无备战或场次", if (lobby.canCreate) "创建备战" else null,
        if (lobby.canCreate) "由队长选择本轮配置和参战成员" else "等待队长创建备战", lobby.canCreate)
    "preparing" -> RaidLobbyContent("正在备战", null,
        if (lobby.preparationId.isNullOrBlank()) "本人未被选入本轮，等待队长调整名单" else "",
        false, openPreparation = !lobby.preparationId.isNullOrBlank())
    "active" -> RaidLobbyContent("副本进行中", null,
        if (lobby.runId != null) "" else "本队正在战斗，本人不在当前参战名单中", false)
    "settling" -> RaidLobbyContent("正在结算", null,
        "", false)
    "completed" -> RaidLobbyContent("上场已结算", null,
        if (lobby.canCreate) "" else "等待队长安排下一场", lobby.canCreate)
    else -> RaidLobbyContent("副本状态暂不可用", null, "", false)
}
