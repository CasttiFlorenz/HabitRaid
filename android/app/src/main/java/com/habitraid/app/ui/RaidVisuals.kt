package com.habitraid.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp

/** Distant ridges on the squad pennant and opponent header. Purely decorative. */
@Composable
internal fun RaidBanner(
    modifier: Modifier = Modifier,
    victory: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val base = if (victory) colors.secondary else colors.primary
    val ink = if (victory) colors.onSecondary else colors.onPrimary
    Box(modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
        .background(Brush.linearGradient(listOf(base, colors.onBackground)))) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val mountain = Path().apply {
                moveTo(0f, h)
                lineTo(.45f*w, .68f*h)
                lineTo(.56f*w, .8f*h)
                lineTo(.82f*w, .38f*h)
                lineTo(w, .64f*h)
                lineTo(w, h)
                close()
            }
            drawPath(mountain, ink.copy(alpha = .07f))
            drawCircle(ink.copy(alpha = .08f), .16f*w, Offset(.94f*w, .03f*h))
            drawCircle(ink.copy(alpha = .12f), .09f*w, Offset(.94f*w, .03f*h))
        }
        CompositionLocalProvider(LocalContentColor provides ink) {
            Column(Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

/** Enter at the actual value. Animate only when that same character's health changes. */
@Composable
internal fun RaidHealth(current: Number, maximum: Number, color: Color) {
    val fraction = (current.toFloat() / maximum.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
    val display by animateFloatAsState(fraction, animationSpec = tween(230), label = "Health")
    LinearProgressIndicator(
        progress = { display },
        modifier = Modifier.fillMaxWidth().height(8.dp).clip(MaterialTheme.shapes.small),
        color = color, trackColor = LocalContentColor.current.copy(alpha = .15f)
    )
}

/** Reserve the action's touch target even when the heading wraps at large font scales. */
@Composable
internal fun RaidHeaderRow(
    heading: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.weight(1f)) { heading() }
        actions()
    }
}
