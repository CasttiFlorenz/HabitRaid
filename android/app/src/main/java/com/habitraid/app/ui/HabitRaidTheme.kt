package com.habitraid.app.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ink = Color(0xFF28263A)
private val colors = lightColorScheme(
    primary = Color(0xFF6250DB), onPrimary = Color.White,
    primaryContainer = Color(0xFFEDE9FF), onPrimaryContainer = Color(0xFF4939A4),
    secondary = Color(0xFF24745E), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE4F6EE), onSecondaryContainer = Color(0xFF15533F),
    background = Color(0xFFF6F6FB), onBackground = ink,
    surface = Color.White, onSurface = ink,
    surfaceVariant = Color(0xFFF0EFF8), onSurfaceVariant = Color(0xFF69677A),
    outline = Color(0xFFB8B5C9), outlineVariant=Color(0xFFE4E1EF),
    error = Color(0xFFB53955), errorContainer=Color(0xFFFFE8ED),onErrorContainer=Color(0xFF7E2135)
)
private val type = Typography(
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 29.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 25.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 22.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp)
)
private val shapes = Shapes(small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(24.dp))

@Composable
fun HabitRaidTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = type, shapes = shapes, content = content)
}
