package com.habitraid.app.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val Void = Color(0xFF110E2C)
private val Amethyst = Color(0xFF9468FF)
private val Crystal = Color(0xFFE4CFFF)
private val Aurora = Color(0xFF82FFF1)
private val Armor = Color(0xFF49358B)
private val Sun = Color(0xFFFFD977)

private fun DrawScope.facet(ink: Color, vararg points: Int) {
    val path = Path().apply {
        moveTo(points[0].toFloat(), points[1].toFloat())
        for (i in 2 until points.size step 2) lineTo(points[i].toFloat(), points[i+1].toFloat())
        close()
    }
    drawPath(path, ink)
}

// The guardian is built from mirrored armor plates. Wings, mask and light move independently.
@Composable
internal fun GuardianArt(name: String, alive: Boolean) {
    val transition = rememberInfiniteTransition(label = "Guardian")
    val breath by transition.animateFloat(-1f, 1f,
        infiniteRepeatable(tween(1850, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "Breath")
    Canvas(Modifier.fillMaxWidth().height(132.dp).semantics { contentDescription = name }) {
        val phase = if (alive) breath else 0f
        val unit = minOf(size.width / 260f, size.height / 132f)
        drawCircle(Brush.radialGradient(listOf(Amethyst.copy(.44f), Color.Transparent),
            center = center, radius = size.height), size.height, center)
        for (i in 1..38) {
            val star = Offset(size.width * ((i * 37) % 101) / 100f, size.height * ((i * 59) % 97) / 100f)
            drawCircle(Crystal.copy(.4f + phase * (if (i % 2 == 0) .25f else -.25f)),
                if (i % 5 == 0) 1.4f * unit else .65f * unit, star)
        }
        translate(center.x, 0f) {
            scale(unit, unit, Offset.Zero) {
                for (i in 0..2) {
                    val w = 46f + 18f * i + phase * 4f
                    drawOval(Amethyst.copy(.68f - .21f * i), Offset(-w, 117f - w / 8),
                        Size(2 * w, w / 4), style = Stroke(1f))
                }
                drawOval(Brush.radialGradient(listOf(Aurora.copy(.6f), Color.Transparent),
                    center = Offset(0f,117f), radius = 31f), Offset(-31f,113f), Size(62f,8f))
                translate(0f, phase * 3.5f) {
                    for (side in listOf(-1f, 1f)) scale(side, 1f, Offset.Zero) {
                        rotate(phase * 6f, Offset(34f, 56f)) {
                            facet(Void, 23,63, 60,31, 111,17, 100,52, 86,47, 96,77, 74,64, 68,91, 36,74)
                            facet(Armor, 34,61, 66,35, 103,23, 83,43, 88,66, 70,54, 65,82)
                            facet(Amethyst, 37,54, 62,33, 108,19, 84,33, 67,37)
                            facet(Crystal, 64,32, 108,19, 82,30)
                            facet(Amethyst, 70,46, 84,45, 87,61)
                            facet(Color(0xFF6547B5), 43,56, 69,48, 63,76)
                        }
                        facet(Void, 0,64, 35,62, 43,103, 23,95, 19,111, 0,101)
                        facet(Armor, 0,66, 33,65, 37,94, 22,85, 17,102, 0,94)
                        facet(Amethyst, 0,74, 35,65, 23,83, 0,92)
                        facet(Sun, 0,84, 29,74, 19,83, 0,90)
                        facet(Void, 32,61, 52,56, 66,69, 55,87, 42,92, 34,81)
                        facet(Amethyst, 35,63, 51,59, 62,69, 43,75)
                        facet(Crystal, 35,63, 51,59, 47,64)
                        facet(Armor, 43,75, 62,69, 53,84, 42,87)
                        facet(Sun, 44,78, 56,75, 50,79)
                        facet(Void, 14,34, 33,24, 47,6, 46,31, 32,52)
                        facet(Sun, 18,35, 35,25, 46,8, 40,29, 29,42)
                        facet(Color(0xFFCF7947), 29,42, 40,29, 46,8, 44,30, 33,46)
                    }
                    facet(Void, 0,16, 34,32, 39,56, 27,74, 0,83, -27,74, -39,56, -34,32)
                    for (side in listOf(-1f,1f)) scale(side, 1f, Offset.Zero) {
                        facet(Amethyst, 0,19, 31,33, 36,50, 0,40)
                        facet(Crystal, 0,19, 31,33, 5,27)
                        facet(Armor, 0,38, 35,48, 25,56, 0,49)
                        facet(Amethyst, 34,52, 27,69, 5,79, 12,68, 23,66)
                        facet(Crystal, 34,52, 27,69, 24,64)
                        drawCircle(Brush.radialGradient(listOf(Aurora.copy(.65f),Color.Transparent),
                            Offset(16f,57f), 13f + phase * 2), 16f, Offset(16f,57f))
                        facet(Aurora, 7,56, 26,51, 20,60, 11,61)
                        facet(Color.White, 11,57, 22,54, 18,58)
                    }
                    facet(Sun, 0,9, 11,31, 0,50, -11,31)
                    facet(Void, 0,17, 7,31, 0,43, -7,31)
                    facet(Aurora, 0,21, 4,31, 0,39, -4,31)
                    facet(Aurora, 0,84, 7,92, 0,103, -7,92)
                }
            }
        }
    }
}

@Composable
internal fun KnightArt(accent: Color, down: Boolean) {
    Canvas(Modifier.size(44.dp)) {
        val ink = if (down) Color.Gray else accent
        scale(size.width / 44f, size.height / 44f, Offset.Zero) {
            drawOval(Void, Offset(2f,37f), Size(40f,6f))
            facet(ink, 14,21, 29,24, 34,38, 16,34, 3,39)
            drawRoundRect(Void, Offset(12f,25f), Size(19f,15f))
            drawCircle(ink, 8f, Offset(22f,28f))
            facet(Crystal, 16,27, 28,27, 22,33)
            facet(ink, 19,12, 14,3, 2,5, 9,0, 20,1, 25,10)
            drawCircle(Void, 13f, Offset(22f,17f))
            drawCircle(ink, 11.6f, Offset(22f,17f))
            facet(Color.White.copy(.5f), 12,15, 15,9, 21,6, 25,9)
            facet(Void, 12,15, 32,15, 30,22, 22,25, 14,22)
            for (x in listOf(18f,26f)) drawLine(if (down) Color.Gray else Color.White,
                Offset(x,18f), Offset(x,if (down) 18f else 21f), 2f)
            facet(Sun, 22,7, 25,11, 22,16, 19,11)
            facet(Void, 29,24, 41,22, 40,33, 34,38, 28,32)
            facet(ink, 30,25, 39,24, 38,32, 34,36, 30,32)
            facet(Crystal, 30,25, 34,25, 34,35, 30,32)
        }
    }
}
