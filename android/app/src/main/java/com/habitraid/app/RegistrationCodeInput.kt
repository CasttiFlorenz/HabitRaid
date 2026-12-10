package com.habitraid.app

internal fun normalizeRegistrationCode(input: String): String =
    input.filter { it in '0'..'9' }.take(6)
