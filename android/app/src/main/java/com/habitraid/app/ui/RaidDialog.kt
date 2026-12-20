package com.habitraid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** The dialog window handles focus and outside dismissal; all visible controls use the app theme. */
@Composable
internal fun RaidDialog(
    symbol: AppSymbol, title: String, message: String, confirmLabel: String,
    onConfirm: () -> Unit, onDismiss: () -> Unit, dismissLabel: String = "取消", destructive: Boolean = false
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val colors = MaterialTheme.colorScheme
        Surface(Modifier.padding(20.dp).widthIn(max = 420.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.large, color = colors.surface, shadowElevation = 12.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Column(Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.surface)))
                    .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(shape = CircleShape, color = colors.primary) {
                        AppIcon(symbol, tint = colors.onPrimary, size = 26.dp, modifier = Modifier.padding(13.dp))
                    }
                    Text(title, Modifier.semantics { heading() }, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleLarge)
                    Text(message, textAlign = TextAlign.Center, color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium)
                }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppSecondaryButton(onDismiss, Modifier.weight(1f)) { Text(dismissLabel, textAlign = TextAlign.Center) }
                    AppButton(onConfirm, Modifier.weight(1f), colors = ButtonDefaults.buttonColors(
                        containerColor = if (destructive) colors.error else colors.primary,
                        contentColor = if (destructive) colors.onError else colors.onPrimary)) {
                        Text(confirmLabel, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
