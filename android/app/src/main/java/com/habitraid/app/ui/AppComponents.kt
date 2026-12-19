package com.habitraid.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shared controls keep primary actions solid and secondary actions visibly tinted. */
@Composable
fun AppButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    colors:ButtonColors=ButtonDefaults.buttonColors(),content:@Composable RowScope.()->Unit) {
    Button(onClick,modifier.defaultMinSize(minHeight=48.dp),enabled=enabled,shape=RoundedCornerShape(14.dp),
        colors=colors,contentPadding=PaddingValues(horizontal=16.dp,vertical=12.dp),content=content)
}
@Composable
fun AppSecondaryButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    colors:ButtonColors=ButtonDefaults.filledTonalButtonColors(containerColor=MaterialTheme.colorScheme.primaryContainer,
        contentColor=MaterialTheme.colorScheme.onPrimaryContainer),content:@Composable RowScope.()->Unit) {
    AppButton(onClick,modifier,enabled,colors,content)
}
@Composable
fun AppTextField(value:String,onValueChange:(String)->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    readOnly:Boolean=false,textStyle:TextStyle=LocalTextStyle.current,label:(@Composable ()->Unit)?=null,
    placeholder:(@Composable ()->Unit)?=null,leadingIcon:(@Composable ()->Unit)?=null,trailingIcon:(@Composable ()->Unit)?=null,
    supportingText:(@Composable ()->Unit)?=null,isError:Boolean=false,visualTransformation:VisualTransformation=VisualTransformation.None,
    keyboardOptions:KeyboardOptions=KeyboardOptions.Default,keyboardActions:KeyboardActions=KeyboardActions.Default,
    singleLine:Boolean=false,maxLines:Int=if(singleLine)1 else Int.MAX_VALUE,minLines:Int=1) {
    OutlinedTextField(value,onValueChange,modifier.fillMaxWidth(),enabled,readOnly,textStyle,label,placeholder,leadingIcon,trailingIcon,
        supportingText= supportingText,isError=isError,visualTransformation=visualTransformation,keyboardOptions=keyboardOptions,
        keyboardActions=keyboardActions,singleLine=singleLine,maxLines=maxLines,minLines=minLines,shape=RoundedCornerShape(14.dp),
        colors=OutlinedTextFieldDefaults.colors(unfocusedContainerColor=MaterialTheme.colorScheme.surface,
            focusedContainerColor=MaterialTheme.colorScheme.surface))
}

enum class AppSymbol { Home, People, Shield, Records, Person, Check, Leaf, Clock, Coin, Plus, Back }
/** Original 24-unit line drawings, no emoji or external icon dependency. */
@Composable
fun AppIcon(symbol:AppSymbol,description:String?=null,modifier:Modifier=Modifier,tint:Color=LocalContentColor.current,size:Dp=24.dp) {
    Canvas(modifier.size(size).then(if(description==null)Modifier else Modifier.semantics{contentDescription=description})) {
        val unit=this.size.minDimension/24f
        withTransform({scale(unit,unit,Offset.Zero)}) {
            fun path(vararg points:Float){val p=Path();p.moveTo(points[0],points[1]);for(i in 2 until points.size step 2)p.lineTo(points[i],points[i+1]);drawPath(p,tint,style=Stroke(1.8f,cap=StrokeCap.Round,join=StrokeJoin.Round))}
            when(symbol) {
                AppSymbol.Home->{path(3f,10f,12f,3f,21f,10f);path(5f,9f,5f,21f,10f,21f,10f,14f,14f,14f,14f,21f,19f,21f,19f,9f)}
                AppSymbol.People->{drawCircle(tint,3f,Offset(8f,7f),style=Stroke(1.8f));drawCircle(tint,2.5f,Offset(18f,9f),style=Stroke(1.8f));path(2f,21f,2f,17f,5f,13f,11f,13f,14f,17f,14f,21f);path(16f,15f,20f,15f,23f,19f,23f,21f)}
                AppSymbol.Shield->{path(4f,4f,12f,2f,20f,4f,19f,14f,12f,22f,5f,14f,4f,4f);path(12f,6f,12f,17f);path(8f,11f,16f,11f)}
                AppSymbol.Records->{path(6f,2f,19f,2f,19f,22f,5f,22f,5f,2f);path(9f,7f,15f,7f);path(9f,12f,15f,12f);path(9f,17f,13f,17f)}
                AppSymbol.Person->{drawCircle(tint,4f,Offset(12f,7f),style=Stroke(1.8f));path(4f,22f,4f,18f,8f,14f,16f,14f,20f,18f,20f,22f)}
                AppSymbol.Check->path(4f,12f,9f,17f,20f,6f)
                AppSymbol.Leaf->{path(4f,19f,4f,11f,9f,5f,21f,3f,19f,15f,13f,20f,4f,19f);path(3f,22f,15f,10f)}
                AppSymbol.Clock->{drawCircle(tint,9f,Offset(12f,12f),style=Stroke(1.8f));path(12f,6f,12f,12f,16f,14f)}
                AppSymbol.Coin->{drawCircle(tint,9f,Offset(12f,12f),style=Stroke(1.8f));path(12f,6f,16f,12f,12f,18f,8f,12f,12f,6f)}
                AppSymbol.Plus->{path(12f,4f,12f,20f);path(4f,12f,20f,12f)}
                AppSymbol.Back->path(14f,5f,7f,12f,14f,19f)
            }
        }
    }
}
@Composable
fun AppIllustration(symbol:AppSymbol,modifier:Modifier=Modifier) {
    Surface(modifier.size(64.dp),color=MaterialTheme.colorScheme.primaryContainer,shape=RoundedCornerShape(18.dp)) {
        Box(contentAlignment=Alignment.Center){AppIcon(symbol,tint=MaterialTheme.colorScheme.primary,size=32.dp)}
    }
}
@Composable
fun AppBrandHeader(subtitle:String) {
    Row(Modifier.fillMaxWidth().padding(vertical=16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        RaidPixelPortrait("member","HabitRaid 像素冒险者")
        Column(Modifier.weight(1f)){Text("HabitRaid",style=MaterialTheme.typography.headlineMedium);Text(subtitle,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
}
@Composable
fun AppEmptyState(symbol:AppSymbol,title:String,description:String) {
    Column(Modifier.fillMaxWidth().padding(vertical=24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
        AppIllustration(symbol);Text(title,style=MaterialTheme.typography.titleMedium)
        Text(description,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
@Composable
fun AppDisclosure(title:String,content:@Composable ColumnScope.()->Unit) {
    var expanded by rememberSaveable(title){mutableStateOf(false)}
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        TextButton(onClick={expanded=!expanded}){AppIcon(if(expanded)AppSymbol.Check else AppSymbol.Records);Spacer(Modifier.width(8.dp));Text(if(expanded)"收起$title" else title)}
        if(expanded)Column(Modifier.fillMaxWidth().padding(horizontal=8.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
    }
}

enum class AppBackTarget { Blocked, History, Plan, HabitSettings, Habit, Profile, Home, Login }
fun appBackTarget(busy:Boolean,habit:Boolean,history:Boolean=false,plan:Boolean=false,settings:Boolean=false,
    profileEditor:Boolean=false,accountSettings:Boolean=false,authForm:Boolean=false,fromRecords:Boolean=false):AppBackTarget=when {
    busy->AppBackTarget.Blocked
    habit && history->if(fromRecords)AppBackTarget.Habit else AppBackTarget.History
    habit && plan->AppBackTarget.Plan
    habit && settings->AppBackTarget.HabitSettings
    habit->AppBackTarget.Habit
    profileEditor || accountSettings->AppBackTarget.Profile
    authForm->AppBackTarget.Login
    else->AppBackTarget.Home
}
fun appAvatarLabel(key:String?)=when(key){null,""->"默认头像";"adventurer"->"冒险者";"guardian"->"守护者";else->"自定义头像"}
fun appTimerLabel(status:String?,ready:Boolean)=when(status){"Running"->"计时中";"Paused"->"已暂停";"Completed"->"已完成";"Cancelled"->"已取消";null->if(ready)"尚未开始" else "正在查询计时";else->"计时状态待刷新"}
