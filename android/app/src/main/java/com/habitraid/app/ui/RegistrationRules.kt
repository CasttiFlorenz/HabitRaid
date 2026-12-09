package com.habitraid.app.ui

object RegistrationRules {
    fun validEmail(value: String): Boolean {
        val email = value.trim()
        val parts = email.split('@')
        val domain = parts.getOrNull(1).orEmpty()
        return email.length <= 254 && parts.size == 2 &&
            parts[0].isNotBlank() && domain.split('.').all(String::isNotBlank) &&
            domain.contains('.') &&
            !email.any(Char::isWhitespace)
    }

    fun validPassword(value: String): Boolean =
        value.length in 8..128 && value.any(Char::isLetter) && value.any(Char::isDigit)

    fun canSubmit(email: String, password: String, confirmation: String): Boolean =
        validEmail(email) && validPassword(password) && password == confirmation
}
