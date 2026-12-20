package com.habitraid.app.ui

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.ProfileShowcase

internal data class ReportLink(val runId: String, val unread: Boolean)

// Delivery acknowledgement is independent from opening a report on this device.
internal fun RaidReportInboxState.links(opened: Set<String>): List<ReportLink> =
    notices.asReversed().distinctBy { it.runId }.map { ReportLink(it.runId, it.runId !in opened) }

@Composable
fun HomeProfileHeader(
    profile: ProfileShowcase?,
    email: String,
    inbox: RaidReportInboxState,
    onProfile: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit,
    balance: Long?,
    pending: Boolean,
    onDetails: () -> Unit
) {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.getSharedPreferences("raid_reports_opened", Context.MODE_PRIVATE)
    }
    var opened by remember(email) {
        mutableStateOf(preferences.getStringSet(email, emptySet()).orEmpty().toSet())
    }
    val links = remember(inbox.notices, opened) { inbox.links(opened) }
    val unread = links.count { it.unread }
    var expanded by remember(email) { mutableStateOf(false) }
    val nickname = profile?.nickname?.takeIf { it.isNotBlank() } ?: email.substringBefore('@')
    Layout(modifier = Modifier.fillMaxWidth(), content = {
        IconButton(onClick = onProfile, modifier = Modifier.size(48.dp)
            .semantics { contentDescription = "查看我的资料" }) {
            ProfileAvatar(profile?.avatar, nickname, Modifier.size(38.dp),
                profile?.frame?.resource ?: "frame_default")
        }
        Text(nickname, modifier = Modifier.padding(horizontal = 6.dp),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        HomeBalancePanel(balance, pending, onDetails)
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp).semantics {
            contentDescription = "结算通知"
            stateDescription = when {
                unread > 0 -> "$unread 场未读"
                inbox.message != null -> "刷新失败"
                else -> "无未读"
            }
        }) {
            BadgedBox(badge = {
                if (unread > 0) Badge(modifier = Modifier.size(9.dp))
            }) {
                AppIcon(AppSymbol.Mail, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }) { children, constraints ->
        // Center on the screen whenever possible, shifting only if the controls need room.
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val avatar = children[0].measure(loose)
        val energy = children[2].measure(loose)
        val mail = children[3].measure(loose)
        val width = constraints.maxWidth
        val actionsStart = width - mail.width - energy.width
        val name = children[1].measure(loose.copy(maxWidth = (actionsStart - avatar.width).coerceAtLeast(0)))
        val height = maxOf(avatar.height, energy.height, mail.height, name.height)
        layout(width, height) {
            avatar.placeRelative(0, (height - avatar.height) / 2)
            name.placeRelative(nicknameStart(width, name.width, avatar.width, actionsStart), (height - name.height) / 2)
            energy.placeRelative(actionsStart, (height - energy.height) / 2)
            mail.placeRelative(width - mail.width, (height - mail.height) / 2)
        }
    }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = {
            RaidHeaderRow({ Text("结算通知", style = MaterialTheme.typography.titleMedium) }) {
                AppRefreshButton("刷新结算通知", !inbox.loading, onRefresh, inbox.loading)
            }
        },
        text = {
            LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                inbox.message?.let { message ->
                    item { Text(message, color = MaterialTheme.colorScheme.error) }
                }
                if (links.isEmpty() && !inbox.loading && inbox.message == null) {
                    item { Text("暂无结算通知") }
                }
                itemsIndexed(links, key = { _, link -> link.runId }) { index, link ->
                    AppSecondaryButton(onClick = {
                        opened = opened + link.runId
                        preferences.edit().putStringSet(email, opened).apply()
                        expanded = false
                        onOpen(link.runId)
                    }, modifier = Modifier.fillMaxWidth()) {
                        AppIcon(AppSymbol.Records)
                        Spacer(Modifier.width(8.dp))
                        Text("查看结算报告 ${index + 1}", Modifier.weight(1f))
                        if (link.unread) Badge()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text("关闭") } }
    )
}

internal fun nicknameStart(width: Int, nameWidth: Int, avatarWidth: Int, actionsStart: Int): Int =
    ((width - nameWidth) / 2).coerceAtMost(actionsStart - nameWidth).coerceAtLeast(avatarWidth)
