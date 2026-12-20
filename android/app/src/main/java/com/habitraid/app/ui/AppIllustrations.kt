package com.habitraid.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val moonlight = Color(0xFFFFE8A8)
private val mint = Color(0xFF82EDD1)
private val dusk = Color(0xFF392B87)

/** Keep the wordmark readable even when decorative artwork has to shrink. */
@Composable
fun AppBrandHeader(subtitle: String = "") {
    val arrival = remember { Animatable(0f) }
    LaunchedEffect(Unit) { arrival.animateTo(1f, tween(260)) }
    Surface(
        Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary,
        contentColor = Color.White, shape = MaterialTheme.shapes.large
    ) {
        BoxWithConstraints(
            Modifier.heightIn(min = 112.dp).drawWithCache {
                val sky = Brush.horizontalGradient(
                    0f to Color(0xFF4232A5), 0.52f to Color(0xFF6250DB), 1f to Color(0xFFAC88F2)
                )
                // Artwork occupies 144 x 112 units, anchored to the lower right.
                val unit = minOf(size.width * 0.44f / 144f, size.height / 112f)
                onDrawBehind {
                    drawRect(sky)
                    withTransform({
                        translate(size.width - unit * 144f, size.height - unit * 112f)
                        scale(unit, unit, Offset.Zero)
                    }) { summit(arrival.value) }
                }
            },
            contentAlignment = Alignment.CenterStart
        ) {
            val shortLine = maxWidth.value / LocalDensity.current.fontScale < 255f
            Column(
                Modifier.fillMaxWidth(0.64f).padding(start = 16.dp, top = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "HabitRaid", style = if (shortLine) MaterialTheme.typography.titleLarge
                    else MaterialTheme.typography.headlineLarge,
                    letterSpacing = (-0.8).sp, fontWeight = FontWeight.ExtraBold
                )
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun DrawScope.summit(arrival: Float) {
    // Lantern sky and distant peaks.
    val center = Offset(106f, 47f)
    drawCircle(Color.White.copy(alpha = 0.08f), 44f, center)
    drawCircle(Color.White.copy(alpha = 0.14f), 33f, center)
    drawCircle(moonlight, 24f, center)
    sparkle(28f, 25f, 4.5f, moonlight)
    sparkle(58f, 45f, 3f, Color.White)
    sparkle(132f, 14f, 3.5f, mint)
    drawCircle(Color.White, 1.5f, Offset(12f, 58f))
    drawCircle(mint, 1.5f, Offset(49f, 13f))
    drawLine(Color.White.copy(alpha = 0.6f), Offset(117f, 42f), Offset(150f, 42f), 3f, StrokeCap.Round)
    drawLine(Color.White.copy(alpha = 0.6f), Offset(116f, 48f), Offset(134f, 48f), 2f, StrokeCap.Round)
    drawPath(Path().apply {
        moveTo(-20f, 112f)
        lineTo(34f, 57f)
        lineTo(80f, 97f)
        lineTo(123f, 54f)
        lineTo(146f, 73f)
        lineTo(146f, 112f)
        close()
    }, Color(0xFF8370E1))

    // A single crest rises into position. The flag remains visible with motion disabled.
    val flagTop = 15f + (1f - arrival) * 13f
    drawLine(dusk, Offset(78f, flagTop), Offset(78f, 55f), 2.8f, StrokeCap.Round)
    drawPath(Path().apply {
        moveTo(79f, flagTop + 1f)
        lineTo(102f, flagTop + 5f)
        lineTo(97f, flagTop + 11f)
        lineTo(102f, flagTop + 18f)
        lineTo(79f, flagTop + 15f)
        close()
    }, Color(0xFF16695B))
    drawLine(mint, Offset(84f, flagTop + 8f), Offset(87f, flagTop + 11f), 2f, StrokeCap.Round)
    drawLine(mint, Offset(87f, flagTop + 11f), Offset(92f, flagTop + 7f), 2f, StrokeCap.Round)
    drawCircle(moonlight, 2.5f, Offset(78f, flagTop))
    drawPath(Path().apply {
        moveTo(-12f, 112f)
        lineTo(46f, 79f)
        lineTo(72f, 52f)
        lineTo(85f, 52f)
        lineTo(114f, 78f)
        lineTo(149f, 92f)
        lineTo(149f, 112f)
        close()
    }, Color(0xFF5040AC))
    drawPath(Path().apply {
        moveTo(81f, 52f)
        lineTo(85f, 52f)
        lineTo(114f, 78f)
        lineTo(146f, 91f)
        lineTo(146f, 112f)
        lineTo(76f, 112f)
        lineTo(91f, 75f)
        close()
    }, dusk)
    drawPath(Path().apply {
        moveTo(49f, 76f)
        lineTo(72f, 52f)
        lineTo(85f, 52f)
        lineTo(100f, 66f)
        lineTo(84f, 61f)
        lineTo(78f, 65f)
        lineTo(71f, 62f)
        close()
    }, Color(0xFFE7E3FF))
    // Light on the switchbacks echoes the action point colour.
    drawPath(Path().apply {
        moveTo(70f, 63f)
        cubicTo(38f, 77f, 108f, 77f, 40f, 112f)
        lineTo(16f, 112f)
        cubicTo(109f, 73f, 35f, 79f, 70f, 63f)
        close()
    }, moonlight)
    drawPath(Path().apply {
        moveTo(67f, 112f)
        lineTo(110f, 94f)
        lineTo(146f, 84f)
        lineTo(146f, 112f)
        close()
    }, Color(0xFF255264))
    pine(107f, 98f, 22f, Color(0xFF418E85))
    pine(134f, 99f, 43f, Color(0xFF255264))
    pine(122f, 105f, 34f, Color(0xFF43BAA0))
    pine(13f, 116f, 32f, dusk)
    pine(26f, 113f, 22f, Color(0xFF43BAA0))
}

private fun DrawScope.pine(x: Float, y: Float, height: Float, color: Color) {
    val radius = height * 0.33f
    drawPath(Path().apply {
        moveTo(x, y - height)
        lineTo(x + radius * 0.78f, y - height * 0.36f)
        lineTo(x + radius * 0.44f, y - height * 0.36f)
        lineTo(x + radius, y)
        lineTo(x - radius, y)
        lineTo(x - radius * 0.44f, y - height * 0.36f)
        lineTo(x - radius * 0.78f, y - height * 0.36f)
        close()
    }, color)
}

private fun DrawScope.sparkle(x: Float, y: Float, r: Float, color: Color) {
    drawPath(Path().apply {
        moveTo(x, y - r * 1.3f)
        quadraticTo(x, y, x + r, y)
        quadraticTo(x, y, x, y + r * 1.3f)
        quadraticTo(x, y, x - r, y)
        quadraticTo(x, y, x, y - r * 1.3f)
        close()
    }, color)
}

@Composable
fun AppIllustration(symbol: AppSymbol, modifier: Modifier = Modifier) {
    val palette = MaterialTheme.colorScheme
    val (tint, disk) = when (symbol) {
        AppSymbol.Coin, AppSymbol.Trophy -> palette.tertiary to moonlight
        AppSymbol.Leaf, AppSymbol.Check -> palette.secondary to palette.secondaryContainer
        else -> palette.primary to palette.primaryContainer
    }
    Box(
        modifier.size(96.dp, 68.dp).drawWithCache {
            val unit = minOf(size.width / 96f, size.height / 68f)
            onDrawBehind {
                withTransform({
                    translate(center.x - 48f * unit, center.y - 34f * unit)
                    scale(unit, unit, Offset.Zero)
                }) {
                    drawOval(palette.surfaceVariant, Offset(14f, 56f), Size(68f, 10f))
                    drawCircle(tint.copy(alpha = 0.24f), 26f, Offset(48f, 37f))
                    drawCircle(disk, 26f, Offset(48f, 34f))
                    sparkle(14f, 31f, 6f, mint)
                    sparkle(81f, 14f, 7f, Color(0xFFFFB941))
                    drawCircle(palette.primary.copy(alpha = 0.45f), 2f, Offset(83f, 40f))
                    drawCircle(palette.primary.copy(alpha = 0.45f), 1.5f, Offset(26f, 9f))
                }
            }
        },
        contentAlignment = Alignment.Center
    ) {
        AppIcon(symbol, tint = tint, size = 30.dp)
    }
}
