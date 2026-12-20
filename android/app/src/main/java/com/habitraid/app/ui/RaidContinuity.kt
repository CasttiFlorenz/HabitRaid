package com.habitraid.app.ui

import com.habitraid.app.data.RaidLobby
import com.habitraid.app.data.SquadInfo

data class RaidHomeState(val squads: List<SquadInfo> = emptyList(), val selectedSquadId: String? = null,
    val lobby: RaidLobby? = null, val loading: Boolean = false, val loaded: Boolean = false, val message: String? = null)

data class RaidLobbyContent(val title: String, val action: String?, val explanation: String, val canCreate: Boolean,
    val openPreparation: Boolean = false)

fun raidLobbyContent(lobby: RaidLobby?): RaidLobbyContent = when (lobby?.phase) {
    "none" -> RaidLobbyContent("暂无备战或场次", if (lobby.canCreate) "创建备战" else null,
        if (lobby.canCreate) "由队长选择本轮配置和参战成员" else "等待队长创建备战", lobby.canCreate)
    "preparing" -> RaidLobbyContent("正在备战", null,
        if (lobby.preparationId.isNullOrBlank()) "本人未被选入本轮，等待队长调整名单" else "",
        false, openPreparation = !lobby.preparationId.isNullOrBlank())
    "active" -> RaidLobbyContent("副本进行中", if (lobby.runId != null) "返回战斗" else null,
        if (lobby.runId != null) "返回本队原场次，不会重新开场" else "本队正在战斗，本人不在当前参战名单中", false)
    "settling" -> RaidLobbyContent("正在结算", if (lobby.runId != null) "查看结算" else null,
        "结算完成前不能创建第二场或取消场次", false)
    "completed" -> RaidLobbyContent("上场已结算", if (lobby.runId != null) "查看结算" else null,
        if (lobby.canCreate) "可回看原场次，或由队长再开一场；双方需重新确认" else "可回看本人参与的原场次，等待队长安排下一场", lobby.canCreate)
    else -> RaidLobbyContent("队伍状态待核实", null, "请刷新队伍状态，请求失败不代表没有场次", false)
}
