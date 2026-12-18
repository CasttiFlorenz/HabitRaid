package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

fun raidConnectionLabel(status: RaidConnectionStatus): String = when (status) {
    RaidConnectionStatus.Idle -> "尚未进入场次"
    RaidConnectionStatus.Connecting -> "正在连接，自动查询战况"
    RaidConnectionStatus.Live -> "实时连接已建立"
    RaidConnectionStatus.Recovering -> "实时连接中断，自动查询并重连"
    RaidConnectionStatus.Paused -> "后台已暂停，返回前台后更新"
    RaidConnectionStatus.Unavailable -> "场次无法访问"
}

@Composable
fun RaidBattleSnapshotPanel(state: RaidBattleState) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(raidConnectionLabel(state.connection), style = MaterialTheme.typography.titleMedium)
        if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.message?.let { Text(it) }
        val snapshot = state.snapshot
        if (snapshot == null) Text("等待获取完整战况") else {
            Text("战况版本：${snapshot.version}")
            Text(snapshot.boss.name, style = MaterialTheme.typography.titleLarge)
            Text("Boss 生命 ${snapshot.boss.currentHp} / ${snapshot.boss.maxHp} · 防御 ${snapshot.boss.defense}")
            Text("截止时间：${beijingRaidTime(snapshot.endsAt)}")
            snapshot.members.forEach { member ->
                Text("${member.displayName}${if (member.isMe) " · 我" else ""}", style = MaterialTheme.typography.titleMedium)
                Text("生命 ${member.currentHp} / ${member.maxHp} · 贡献 ${member.contribution} · 护盾 ${member.shield}${if (member.down) " · 已倒地" else ""}")
            }
            Text("团队贡献 ${snapshot.teamContribution} · 本人行动点 ${snapshot.myBalance}")
            if (snapshot.phase == "active") {
                Text(snapshot.nextMidnight?.let { "下次夜袭：${beijingRaidTime(it)}" } ?: "截止前无下一次夜袭")
                snapshot.myRisk?.let { Text("本人预计漏打 ${it.missedHabits} 项 · 预计伤害 ${it.expectedDamage}；不代表已扣血") }
            } else Text(if (snapshot.phase == "completed") "本场已结算，可返回小队安排下一场" else "正在结算，完成前不能另开一场")
        }
    }
}
