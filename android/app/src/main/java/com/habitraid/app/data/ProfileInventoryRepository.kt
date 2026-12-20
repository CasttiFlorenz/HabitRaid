package com.habitraid.app.data

import org.json.JSONObject

data class OwnedProfileItem(val id: String, val category: String, val name: String, val resource: String,
    val equipped: Boolean, val sourceRaidRunIds: List<String>)
interface ProfileInventoryRepository {
    suspend fun equipAvatarFrame(token: String, frameId: String?)
    suspend fun ownedProfileItems(token: String): List<OwnedProfileItem>
}
internal fun parseOwnedProfileItems(raw: String): List<OwnedProfileItem> {
    val rows=JSONObject(raw).getJSONArray("items")
    return List(rows.length()){i->rows.getJSONObject(i).let{j->
        val sources=j.getJSONArray("sourceRaidRunIds")
        OwnedProfileItem(j.getString("id"),j.getString("category"),j.getString("name"),j.optString("resource",""),
            j.getBoolean("equipped"),List(sources.length()){sources.getString(it)})
    }}
}
