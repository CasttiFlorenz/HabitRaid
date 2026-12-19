package com.habitraid.app.ui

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
import androidx.compose.ui.graphics.*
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
/** Native vector paths retain smooth round edges at every density and size. */
@Composable
fun AppIcon(symbol:AppSymbol,description:String?=null,modifier:Modifier=Modifier,tint:Color=LocalContentColor.current,size:Dp=24.dp) {
    val vector=remember(symbol){appSymbolVector(symbol)}
    Icon(vector,description,modifier.size(size),tint)
}
internal fun appSymbolVector(symbol:AppSymbol): androidx.compose.ui.graphics.vector.ImageVector {
    val circle="M21 12 A9 9 0 1 0 3 12 A9 9 0 1 0 21 12 Z"
    val data=when(symbol){
        AppSymbol.Home->"M3 10 L12 3 L21 10 M5 9 V21 H10 V14 H14 V21 H19 V9"
        AppSymbol.People->"M11 7 A3 3 0 1 0 5 7 A3 3 0 1 0 11 7 Z M20.5 9 A2.5 2.5 0 1 0 15.5 9 A2.5 2.5 0 1 0 20.5 9 Z M2 21 V17 L5 13 H11 L14 17 V21 M16 15 H20 L23 19 V21"
        AppSymbol.Shield->"M4 4 L12 2 L20 4 L19 14 L12 22 L5 14 Z M12 6 V17 M8 11 H16"
        AppSymbol.Records->"M5 2 H19 V22 H5 Z M9 7 H15 M9 12 H15 M9 17 H13"
        AppSymbol.Person->"M16 7 A4 4 0 1 0 8 7 A4 4 0 1 0 16 7 Z M4 22 V18 L8 14 H16 L20 18 V22"
        AppSymbol.Check->"M4 12 L9 17 L20 6"
        AppSymbol.Leaf->"M4 19 V11 L9 5 L21 3 L19 15 L13 20 Z M3 22 L15 10"
        AppSymbol.Clock->"$circle M12 6 V12 L16 14"
        AppSymbol.Coin->"$circle M12 6 L16 12 L12 18 L8 12 Z"
        AppSymbol.Plus->"M12 4 V20 M4 12 H20"
        AppSymbol.Back->"M14 5 L7 12 L14 19"
    }
    return androidx.compose.ui.graphics.vector.ImageVector.Builder(symbol.name,24.dp,24.dp,24f,24f)
        .addPath(androidx.compose.ui.graphics.vector.PathParser().parsePathString(data).toNodes(),
            fill=null,stroke=SolidColor(Color.Black),strokeLineWidth=2f,
            strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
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
        RaidPixelPortrait("member","HabitRaid 冒险者")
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
