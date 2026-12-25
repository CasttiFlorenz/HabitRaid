package com.habitraid.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class RaidReportNotice(val notificationId: String = "", val runId: String = "", val target: String = "raid-report")
data class RaidReportExperience(val amount: Long, val experienceBefore: Long?, val experienceAfter: Long?, val levelBefore: Int?, val levelAfter: Int?)
data class RaidReportItem(val id: String, val category: String, val name: String, val resource: String)
data class RaidReportReward(val experience: RaidReportExperience, val items: List<RaidReportItem>, val noRewardReason: String?)
data class ContributionRow(val name: String, val contribution: Long, val isMe: Boolean)
data class RaidReport(val runId: String, val phase: String, val reason: String, val endedAtUtc: String,
    val finalBossHp: Int, val teamContribution: Long, val myContribution: Long, val myFinalHp: Int?, val reward: RaidReportReward?,
    val ranking: List<ContributionRow> = emptyList(), val experiencePercent: Int? = null)
interface RaidReportRepository {
    suspend fun raidReport(token: String, runId: String): RaidReport
    suspend fun raidReportNotices(token: String): List<RaidReportNotice>
    suspend fun acknowledgeRaidReport(token: String, notificationId: String)
}
interface RaidReportNoticeStore {
    fun read(owner: String): List<RaidReportNotice>
    fun write(owner: String, notices: List<RaidReportNotice>)
}
class AndroidRaidReportNoticeStore(context: Context): RaidReportNoticeStore {
    private val preferences=context.getSharedPreferences("raid_report_notices",Context.MODE_PRIVATE)
    override fun read(owner: String)=parseRaidReportNotices(preferences.getString(owner,"[]")!!)
    override fun write(owner: String, notices: List<RaidReportNotice>) {
        val json=JSONArray(notices.map{JSONObject().put("notificationId",it.notificationId).put("runId",it.runId).put("target",it.target)})
        check(preferences.edit().putString(owner,json.toString()).commit())
    }
}
class MemoryRaidReportNoticeStore: RaidReportNoticeStore {
    private val values=mutableMapOf<String,List<RaidReportNotice>>()
    override fun read(owner: String)=values[owner].orEmpty()
    override fun write(owner: String, notices: List<RaidReportNotice>){values[owner]=notices.toList()}
}
internal fun parseRaidReportNotices(raw: String): List<RaidReportNotice> {
    val a=JSONArray(raw)
    return List(a.length()){i->a.getJSONObject(i).let{RaidReportNotice(it.getString("notificationId"),it.getString("runId"),it.getString("target"))}}
        .onEach{require(it.notificationId.isNotBlank() && it.runId.isNotBlank() && it.target=="raid-report")}
}
internal fun parseRaidReport(raw: String): RaidReport {
    val j=JSONObject(raw)
    fun JSONObject.longOrNull(key:String)=if(isNull(key))null else getLong(key)
    fun JSONObject.intOrNull(key:String)=if(isNull(key))null else getInt(key)
    fun JSONObject.textOrNull(key:String)=if(isNull(key))null else getString(key)
    val phase=j.getString("phase");require(phase in setOf("settling","completed"))
    val reward=if(phase=="completed")j.getJSONObject("reward").let{r->
        val e=r.getJSONObject("experience");val items=r.getJSONArray("items")
        RaidReportReward(RaidReportExperience(e.getLong("amount"),e.longOrNull("experienceBefore"),e.longOrNull("experienceAfter"),e.intOrNull("levelBefore"),e.intOrNull("levelAfter")),
            List(items.length()){i->items.getJSONObject(i).let{RaidReportItem(it.getString("id"),it.getString("category"),it.getString("name"),it.getString("resource"))}},r.textOrNull("noRewardReason"))
    }else null
    return RaidReport(j.getString("runId"),phase,j.getString("reason"),j.getString("endedAtUtc"),j.getInt("finalBossHp"),
        j.getLong("teamContribution"),j.getLong("myContribution"),j.intOrNull("myFinalHp"),reward,
        j.optJSONArray("ranking")?.let { rows -> List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            ContributionRow(row.getString("name"), row.getLong("contribution"), row.getBoolean("isMe"))
        } }.orEmpty(), j.intOrNull("experiencePercent"))
}
