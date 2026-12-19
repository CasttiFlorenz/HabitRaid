package com.habitraid.app.data

import android.content.Context
import org.json.JSONObject

data class RaidActionInput(val requestId: String, val kind: String, val expectedVersion: Int,
    val targetMembershipId: String? = null)
data class RaidActionReceipt(val actionId: String, val runId: String, val requestId: String, val kind: String,
    val charged: Int, val balance: Long, val damage: Int, val bossHp: Int, val contribution: Long,
    val version: Int, val targetMembershipId: String?, val shield: Int?, val healed: Int?)
interface RaidActionRepository {
    suspend fun raidAction(token: String, squadId: String, runId: String, input: RaidActionInput): RaidActionReceipt
}
data class PendingRaidAction(val squadId: String, val runId: String, val input: RaidActionInput)
interface RaidActionStore {
    fun read(account: String, runId: String): PendingRaidAction?
    fun write(account: String, pending: PendingRaidAction)
    fun clear(account: String, runId: String)
}
object EmptyRaidActionStore : RaidActionStore {
    override fun read(account: String, runId: String): PendingRaidAction? = null
    override fun write(account: String, pending: PendingRaidAction) = Unit
    override fun clear(account: String, runId: String) = Unit
}
class AndroidRaidActionStore(context: Context) : RaidActionStore {
    private val preferences = context.getSharedPreferences("pending_raid_actions", Context.MODE_PRIVATE)
    private fun key(account: String, runId: String) = "$account/$runId"
    override fun read(account: String, runId: String): PendingRaidAction? =
        preferences.getString(key(account, runId), null)?.let { raw ->
            val json = JSONObject(raw)
            PendingRaidAction(json.getString("squadId"), json.getString("runId"), RaidActionInput(
                json.getString("requestId"), json.getString("kind"), json.getInt("expectedVersion"),
                if (json.isNull("targetMembershipId")) null else json.getString("targetMembershipId")))
        }
    override fun write(account: String, pending: PendingRaidAction) {
        val json = JSONObject().put("squadId", pending.squadId).put("runId", pending.runId)
            .put("requestId", pending.input.requestId).put("kind", pending.input.kind)
            .put("expectedVersion", pending.input.expectedVersion)
            .put("targetMembershipId", pending.input.targetMembershipId ?: JSONObject.NULL)
        check(preferences.edit().putString(key(account, pending.runId), json.toString()).commit())
    }
    override fun clear(account: String, runId: String) { check(preferences.edit().remove(key(account, runId)).commit()) }
}

internal fun parseRaidAction(raw: String): RaidActionReceipt {
    val j = JSONObject(raw)
    fun number(key: String) = if (j.isNull(key)) null else j.getInt(key)
    return RaidActionReceipt(j.getString("actionId"), j.getString("runId"), j.getString("requestId"), j.getString("kind"),
        j.getInt("charged"), j.getLong("balance"), j.getInt("damage"), j.getInt("bossHp"), j.getLong("contribution"),
        j.getInt("version"), if (j.isNull("targetMembershipId")) null else j.getString("targetMembershipId"), number("shield"), number("healed"))
}
