package com.habitraid.app.data

import java.time.ZoneOffset

/** One business clock for all accounts, independent of device settings. */
const val BEIJING_ZONE_ID = "Asia/Shanghai"
val BEIJING_OFFSET: ZoneOffset = ZoneOffset.ofHours(8)
