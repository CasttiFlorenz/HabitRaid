package com.habitraid.app.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.habitraid.app.R

@Composable
internal fun RaidSelectionCard(number: Int, name: String, enabled: Boolean, open: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "首领")
    val lift by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "悬浮")
    Box(Modifier.fillMaxWidth().heightIn(min = 192.dp).clip(MaterialTheme.shapes.large)
        .background(Brush.linearGradient(listOf(Color(0xFF231C51), Color(0xFF5940B5))))
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "查看副本", onClick = open)) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(size.width - 76.dp.toPx(), size.height / 2)
            val radius = 74.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(Color(0xFFBB9BFF), Color.Transparent),
                center, radius), radius, center)
            repeat(12) { i ->
                val x = size.width * ((i * 37 + 9) % 100) / 100f
                val y = size.height * ((i * 53 + 8) % 100) / 100f
                drawCircle(Color.White.copy(alpha = .22f + lift * .35f), (i % 3 + 1).dp.toPx(), Offset(x, y))
            }
        }
        Row(Modifier.align(Alignment.Center).fillMaxWidth().padding(20.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("关卡 " + number.toString().padStart(2, '0'), color = Color(0xFFE0D6FF),
                    style = MaterialTheme.typography.labelLarge)
                Text(name, style = MaterialTheme.typography.headlineSmall, color = Color.White)
                AppIcon(AppSymbol.Arrow, tint = Color.White)
            }
            Image(painterResource(R.drawable.raid_guardian_pixel), null, Modifier.size(108.dp)
                .graphicsLayer { translationY = (lift - .5f) * 12.dp.toPx() })
        }
    }
}
