package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class RaidReportSection(val title:String,val lines:List<String>)
fun raidReportCanViewProfile(state:RaidReportState)=state.stage==RaidReportStage.Completed && state.report?.reward!=null
fun raidReportSections(state:RaidReportState):List<RaidReportSection> {
    val r=state.report?.takeIf{state.stage in setOf(RaidReportStage.Settling,RaidReportStage.Completed)}
    val resultTitle=if(r!=null)when(r.reason){
        "Victory"->"击败首领 · 胜利";"Wipe"->"全队倒地 · 团灭";"Timeout"->"时间耗尽 · 超时"
        else->raidReportReason(r.reason)
    }else when(state.stage){
        RaidReportStage.Failed->"报告读取失败";RaidReportStage.Denied->"无法查看报告"
        RaidReportStage.NotEnded->"本场尚未结束";else->"正在读取结算报告"
    }
    val resultLines=buildList {
        if(r!=null) {
            add(when(r.reason){"Victory"->"首领已被击败，本场战斗结束。";"Wipe"->"全队角色均已倒地，本场战斗结束。";"Timeout"->"副本时限已到，本场战斗结束。";else->"请核对服务端报告中的结束原因。"})
            add(if(state.stage==RaidReportStage.Completed)"结算已完成" else "结算处理中，每 5 秒重查；离开后停止刷新。")
            add("首领最终生命 ${r.finalBossHp}")
            add(r.myFinalHp?.let{"本人最终生命 $it · ${if(it==0)"倒地" else "存活"}"} ?: "本人最终生命：历史记录未提供")
        }else state.message?.let{add(it)}
    }
    val rewardLines=buildList {
        val reward=r?.reward?.takeIf{state.stage==RaidReportStage.Completed}
        if(reward==null)add(if(state.stage==RaidReportStage.Settling)"奖励尚未确定，请等待结算完成。" else "报告读取完成前，无法确认本场所得。")
        else {
            reward.noRewardReason?.let{add(raidNoRewardReason(it))}
            add("经验增量 +${reward.experience.amount}")
            val xp=reward.experience
            if(xp.levelBefore!=null && xp.levelAfter!=null)add("${if(xp.levelAfter>xp.levelBefore)"升级！" else ""}等级 ${xp.levelBefore} → ${xp.levelAfter}")
            else add("本场没有等级变更快照")
            if(reward.items.isEmpty())add("本场无物品")
            reward.items.forEach{add("获得：${it.name}")}
        }
    }
    return listOf(RaidReportSection(resultTitle,resultLines),RaidReportSection("本人奖励",rewardLines),
        RaidReportSection("团队贡献",r?.let{listOf("团队最终贡献 ${it.teamContribution}","本人最终贡献 ${it.myContribution}")} ?: listOf("贡献数据待报告读取成功后显示")))
}
@Composable
fun RaidReportPanel(state: RaidReportState,onRefresh: () -> Unit,onClose: () -> Unit,onProfile: () -> Unit,onHall: () -> Unit,closeLabel: String = "返回首页") {
    Text("副本结算报告",style=MaterialTheme.typography.headlineSmall)
    if(state.loading)LinearProgressIndicator(Modifier.fillMaxWidth())
    raidReportSections(state).forEachIndexed{index,section->
        Surface(color=if(index==0)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape=MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(section.title,style=if(index==0)MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium)
                section.lines.forEach{Text(it)}
            }
        }
    }
    if(state.stage !in setOf(RaidReportStage.Completed,RaidReportStage.Denied,RaidReportStage.NotEnded))
        Button(enabled=!state.loading,onClick=onRefresh,modifier=Modifier.fillMaxWidth()){Text("刷新结算报告")}
    Button(enabled=raidReportCanViewProfile(state),onClick=onProfile,modifier=Modifier.fillMaxWidth()){Text("查看本人资料")}
    OutlinedButton(onClick=onHall,modifier=Modifier.fillMaxWidth()){Text("返回副本大厅")}
    Text("回大厅后查询队伍当前阶段；由队长选择下一轮配置，双方重新确认。",style=MaterialTheme.typography.bodySmall)
    var details by remember(state.runId){mutableStateOf(false)}
    TextButton(onClick={details=!details}){Text(if(details)"收起场次详情" else "场次详情")}
    if(details){
        Text("场次编号：${state.runId}",style=MaterialTheme.typography.bodySmall)
        state.report?.let{Text("结束时间：${beijingRaidTime(it.endedAtUtc)}")}
    }
    TextButton(onClick=onClose){Text(closeLabel)}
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
                state.notices.distinctBy{it.runId}.asReversed().forEachIndexed{index,n->OutlinedButton(onClick={onOpen(n.runId)},modifier=Modifier.fillMaxWidth()){AppIcon(AppSymbol.Records);Spacer(Modifier.width(8.dp));Text("查看结算报告 ${index+1}")}}
                TextButton(enabled=!state.loading,onClick=onRefresh){Text("刷新结算通知")}
            }
        }
    }
}
