package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun RaidReportPanel(state: RaidReportState,onRefresh: () -> Unit,onClose: () -> Unit) {
    Text("副本结算报告",style=MaterialTheme.typography.headlineSmall)
    Text("场次编号：${state.runId}",style=MaterialTheme.typography.bodySmall)
    if(state.loading)LinearProgressIndicator(Modifier.fillMaxWidth())
    state.message?.let{Text(it)}
    when(state.stage){
        RaidReportStage.Loading -> Text("正在读取报告")
        RaidReportStage.Settling -> Text("等待结算 · 每 5 秒重查，离开后停止刷新。奖励尚未确定。")
        RaidReportStage.Completed -> Text("结算已完成",style=MaterialTheme.typography.titleMedium)
        else -> Unit
    }
    state.report?.let{r->
        Text("结束原因：${raidReportReason(r.reason)}")
        Text("结束时间：${beijingRaidTime(r.endedAtUtc)}")
        Text("首领最终生命 ${r.finalBossHp} · 团队贡献 ${r.teamContribution}")
        Text("本人贡献 ${r.myContribution}")
        Text(r.myFinalHp?.let{"本人最终生命 $it · ${if(it==0)"倒地" else "存活"}"} ?: "本人最终生命：历史记录未提供")
        r.reward?.takeIf{state.stage==RaidReportStage.Completed}?.let{reward->
            Text("本场个人收获",style=MaterialTheme.typography.titleMedium)
            reward.noRewardReason?.let{Text(raidNoRewardReason(it))}
            val xp=reward.experience
            Text("经验增量 +${xp.amount}")
            if(xp.levelBefore!=null && xp.levelAfter!=null)Text("等级 ${xp.levelBefore} → ${xp.levelAfter}")
            else Text("本场没有等级变更快照")
            if(reward.items.isEmpty())Text("本场无物品")
            reward.items.forEach{Text("获得：${it.name}")}
        }
    }
    if(state.stage !in setOf(RaidReportStage.Completed,RaidReportStage.Denied,RaidReportStage.NotEnded))
        Button(enabled=!state.loading,onClick=onRefresh,modifier=Modifier.fillMaxWidth()){Text("刷新结算报告")}
    OutlinedButton(onClick=onClose,modifier=Modifier.fillMaxWidth()){Text("返回首页")}
}

@Composable
fun RaidReportInboxPanel(state: RaidReportInboxState,onRefresh: () -> Unit,onOpen: (String) -> Unit) {
    var expanded by remember{mutableStateOf(false)}
    Surface(color=MaterialTheme.colorScheme.secondaryContainer,shape=MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            TextButton(onClick={expanded=!expanded}){Text("结算通知 · ${state.notices.distinctBy{it.runId}.size} 场${if(expanded)" ▴" else " ▾"}")}
            state.message?.let{Text(it)}
            if(state.loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            if(expanded){
                if(state.notices.isEmpty())Text("暂无已收到的结算通知")
                state.notices.distinctBy{it.runId}.forEach{n->OutlinedButton(onClick={onOpen(n.runId)},modifier=Modifier.fillMaxWidth()){Text("查看结算报告 · ${n.runId.take(8)}")}}
                TextButton(enabled=!state.loading,onClick=onRefresh){Text("刷新结算通知")}
            }
        }
    }
}
