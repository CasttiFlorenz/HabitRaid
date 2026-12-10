package com.habitraid.app.ui

object HabitNameRules {
    fun normalize(input: String): String = input.trim()

    fun isValid(input: String): Boolean {
        val name = normalize(input)
        return name.codePointCount(0, name.length) in 2..30 && !name.contains('\u0000')
    }
}
