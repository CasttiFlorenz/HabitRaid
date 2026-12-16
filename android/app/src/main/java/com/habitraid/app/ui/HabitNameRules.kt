package com.habitraid.app.ui

object HabitNameRules {
    const val MAX_LENGTH = 100
    fun normalize(input: String): String = input.trim()

    fun isValid(input: String): Boolean {
        val name = normalize(input)
        return name.codePointCount(0, name.length) in 2..MAX_LENGTH && !name.contains('\u0000')
    }
}
