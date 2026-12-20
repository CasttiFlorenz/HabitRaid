package com.habitraid.app.ui

import com.habitraid.app.data.BEIJING_OFFSET
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val beijingDisplay = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

// Only timestamps with a known offset belong here. Business dates and reminder times stand alone.
internal fun beijingDateTime(raw: String?): OffsetDateTime? = raw?.let {
    runCatching { OffsetDateTime.parse(it).withOffsetSameInstant(BEIJING_OFFSET) }.getOrNull()
}

internal fun beijingTime(raw: String?): String {
    if (raw == null) return "时间待查询"
    val time = beijingDateTime(raw) ?: return "时间暂不可用，请刷新"
    return time.format(beijingDisplay) + "（北京时间）"
}
