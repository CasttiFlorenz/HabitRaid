package com.habitraid.app.ui

import com.habitraid.app.ui.AppButton as Button
import com.habitraid.app.ui.AppSecondaryButton as OutlinedButton
import com.habitraid.app.ui.AppTextField as OutlinedTextField
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.habitraid.app.R

fun ownedProfileItemResource(key: String): Int?=when(key) {
    "frame_default" -> R.drawable.frame_default
    "frame_leaf" -> R.drawable.frame_leaf
    "frame_tide" -> R.drawable.frame_tide
    "medal_first" -> R.drawable.medal_first
    "medal_streak" -> R.drawable.medal_streak
    else -> null
}
@Composable
fun ProfileInventoryPanel(state: ProfileInventoryState,onRefresh: () -> Unit) {
    Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("我的物品",style=MaterialTheme.typography.titleMedium)
            Text("包含已拥有但未佩戴的头像框和勋章")
            if(state.loading)LinearProgressIndicator(Modifier.fillMaxWidth())
            state.message?.let{Text(it)}
            val snapshot=state.snapshot
            if(snapshot==null)Text("物品尚未读取")
            else if(snapshot.items.isEmpty())Text("暂未拥有物品")
            snapshot?.items?.forEach{item->
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    val context=LocalContext.current
                    val resource=ownedProfileItemResource(item.resource)
                    val available=remember(resource,context){resource!=null && runCatching{context.resources.getDrawable(resource,context.theme)}.isSuccess}
                    if(available && resource!=null)Image(painterResource(resource),"${item.name}图标",Modifier.size(40.dp))
                    else Surface(color=MaterialTheme.colorScheme.secondaryContainer){Text("物",Modifier.padding(10.dp))}
                    Column(Modifier.weight(1f)) {
                        Text(item.name,style=MaterialTheme.typography.titleSmall)
                        Text(if(item.equipped)"佩戴中" else "已拥有 · 未佩戴")
                        if(!available)Text("图标暂缺，物品仍已拥有",style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            TextButton(enabled=!state.loading,onClick=onRefresh){Text("刷新资料与物品")}
        }
    }
}
