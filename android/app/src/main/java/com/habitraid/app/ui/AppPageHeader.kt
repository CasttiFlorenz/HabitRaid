package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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

@Composable
fun LogoutNotice(visible: Boolean) {
    Box(Modifier.fillMaxSize().systemBarsPadding().padding(top = 12.dp),
        contentAlignment = Alignment.TopCenter) {
        androidx.compose.animation.AnimatedVisibility(
            visible = visible,
            enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically(),
            exit = androidx.compose.animation.fadeOut()
        ) {
            Surface(shape = MaterialTheme.shapes.extraLarge, shadowElevation = 5.dp,
                color = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError) {
                Text("已退出登录", style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}
