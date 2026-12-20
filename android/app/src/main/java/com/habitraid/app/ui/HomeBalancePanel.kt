package com.habitraid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

internal data class EnergyLabel(val number: String, val description: String)

internal fun energyLabel(balance: Long?, pending: Boolean): EnergyLabel = when {
    pending -> EnergyLabel("—", "行动点正在更新")
    balance == null -> EnergyLabel("—", "暂无行动点数据")
    else -> EnergyLabel(if (balance > 9999) "9999+" else balance.toString(), "当前行动点 $balance")
}

@Composable
internal fun HomeBalancePanel(balance: Long?, pending: Boolean) {
    val label = energyLabel(balance, pending)
    val accent = MaterialTheme.colorScheme.primaryContainer
    Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clearAndSetSemantics {
            contentDescription = label.description
        }, contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(min = 48.dp).heightIn(min = 32.dp)
            .background(Brush.linearGradient(listOf(Color(0xFF46329B), Color(0xFF6549CD))), CircleShape)
            .border(1.dp, accent.copy(alpha = .65f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) {
            AppIcon(AppSymbol.Bolt, tint = accent, size = 18.dp)
            Text(label.number, color = Color.White, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
