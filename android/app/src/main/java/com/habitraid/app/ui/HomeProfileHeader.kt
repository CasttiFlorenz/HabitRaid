package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.ProfileShowcase

@Composable
fun HomeProfileHeader(profile: ProfileShowcase?, email: String, onProfile: () -> Unit,
    balance: Long?, pending: Boolean) {
    val nickname = profile?.nickname?.takeIf { it.isNotBlank() } ?: email.substringBefore('@')
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconButton(onClick = onProfile, modifier = Modifier.size(48.dp)
            .semantics { contentDescription = "查看我的资料" }) {
            ProfileAvatar(profile?.avatar, nickname, Modifier.size(38.dp),
                profile?.frame?.resource ?: "frame_default")
        }
        Text(nickname, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        HomeBalancePanel(balance, pending)
    }
}
