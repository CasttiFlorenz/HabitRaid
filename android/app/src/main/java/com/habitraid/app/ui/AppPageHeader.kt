package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun AppPageHeader(
    title: String,
    onBack: () -> Unit,
    backLabel: String = "返回首页",
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalIconButton(onClick = onBack, enabled = enabled) {
            AppIcon(AppSymbol.Back, backLabel)
        }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        trailing?.invoke()
    }
}
