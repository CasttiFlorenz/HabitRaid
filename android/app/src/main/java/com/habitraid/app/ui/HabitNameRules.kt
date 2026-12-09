package com.habitraid.app.ui

object HabitNameRules {
    fun normalize(input: String): String = input.trim()

    fun isValid(input: String): Boolean = normalize(input).length in 2..30
}
