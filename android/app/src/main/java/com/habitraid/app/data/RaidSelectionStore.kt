package com.habitraid.app.data

import android.content.Context

/** Only the account-scoped squad selection is persisted, never a run or an authorization decision. */
interface RaidSelectionStore {
    fun read(email: String): String?
    fun write(email: String, squadId: String)
    fun clear()
}

object EmptyRaidSelectionStore : RaidSelectionStore {
    override fun read(email: String): String? = null
    override fun write(email: String, squadId: String) = Unit
    override fun clear() = Unit
}

class AndroidRaidSelectionStore(context: Context) : RaidSelectionStore {
    private val preferences = context.getSharedPreferences("raid_selection", Context.MODE_PRIVATE)
    override fun read(email: String): String? = if (preferences.getString("owner", null) == email)
        preferences.getString("squadId", null) else null
    override fun write(email: String, squadId: String) {
        check(preferences.edit().putString("owner", email).putString("squadId", squadId).commit())
    }
    override fun clear() { check(preferences.edit().clear().commit()) }
}
