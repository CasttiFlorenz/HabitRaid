package com.habitraid.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shared controls keep primary actions solid and secondary actions visibly tinted. */
@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
    ),
    content: @Composable RowScope.() -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = tween(120),
        label = "buttonPress"
    )
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
        enabled = enabled,
        interactionSource = source,
        shape = MaterialTheme.shapes.medium,
        colors = colors,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        content = content
    )
}

@Composable
fun AppSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(
        containerColor = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
    ),
    content: @Composable RowScope.() -> Unit
) {
    AppButton(onClick, modifier, enabled, colors, content)
}

@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1
) {
    val symbol = when (keyboardOptions.keyboardType) {
        KeyboardType.Email -> AppSymbol.Mail
        KeyboardType.Password -> AppSymbol.Lock
        else -> null
    }
    val fieldIcon: (@Composable () -> Unit)? = when {
        leadingIcon != null -> leadingIcon
        symbol != null -> { { AppIcon(symbol, size = 20.dp) } }
        else -> null
    }
    OutlinedTextField(
        value = value, onValueChange = onValueChange, modifier = modifier.fillMaxWidth(),
        enabled = enabled, readOnly = readOnly, textStyle = textStyle,
        label = label, placeholder = placeholder, leadingIcon = fieldIcon, trailingIcon = trailingIcon,
        supportingText = supportingText, isError = isError, visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        singleLine = singleLine, maxLines = maxLines, minLines = minLines,
        shape = MaterialTheme.shapes.medium,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedLeadingIconColor = MaterialTheme.colorScheme.primary,
            errorContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedSupportingTextColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
    )
}

enum class AppSymbol {
    Home, People, Shield, Records, Person, Check, Leaf, Clock, Coin, Plus, Back,
    Mail, Lock, Spark, Trophy, Target, Arrow, Flag, Bolt, Calendar, Settings, Refresh
}
/** Native vector paths retain smooth round edges at every density and size. */
@Composable
fun AppIcon(symbol:AppSymbol,description:String?=null,modifier:Modifier=Modifier,tint:Color=LocalContentColor.current,size:Dp=24.dp) {
    val vector=remember(symbol){appSymbolVector(symbol)}
    Icon(vector,description,modifier.size(size),tint)
}
internal fun appSymbolVector(symbol:AppSymbol): androidx.compose.ui.graphics.vector.ImageVector {
    val circle="M21 12 A9 9 0 1 0 3 12 A9 9 0 1 0 21 12 Z"
    val data=when(symbol){
        AppSymbol.Refresh->"M20 10 A8.25 8.25 0 1 0 19.5 16 M20 4 V10 H14"
        AppSymbol.Home->"M3 11 Q3 9 5 7.5 L10 3.5 Q12 2 14 3.5 L19 7.5 Q21 9 21 11 V18 Q21 21 18 21 H6 Q3 21 3 18 Z M9.5 16 H14.5"
        AppSymbol.People->"M12 7.5 A3.5 3.5 0 1 0 5 7.5 A3.5 3.5 0 1 0 12 7.5 Z M16 4 Q19 4.5 19 7.5 Q19 10.5 16 11 M2 20 Q2 14 8.5 14 Q15 14 15 20 M18 14 Q22 15 22 20"
        AppSymbol.Shield->"M4 5 L12 2 L20 5 V10 Q20 17 12 22 Q4 17 4 10 Z M12 7 L14.5 11 L12 15 L9.5 11 Z"
        AppSymbol.Records->"M8 3 H16 Q20 3 20 7 V17 Q20 21 16 21 H8 Q4 21 4 17 V7 Q4 3 8 3 Z M8.5 8 H15.5 M8.5 12 H15.5 M8.5 16 H12"
        AppSymbol.Person->"M16 7.5 A4 4 0 1 0 8 7.5 A4 4 0 1 0 16 7.5 Z M4 21 Q4 14.5 12 14.5 Q20 14.5 20 21"
        AppSymbol.Check->"M4 12 L9 17 L20 6"
        AppSymbol.Leaf->"M6 18 C1 10 7 5 13 5 Q18 5 21 2 Q22 15 15 19 Q11 21 6 18 Z M3 21 L15 10"
        AppSymbol.Clock->"$circle M12 6 V12 L16 14"
        AppSymbol.Coin->"$circle M12 6 L16 12 L12 18 L8 12 Z"
        AppSymbol.Plus->"M12 4 V20 M4 12 H20"
        AppSymbol.Back->"M14 5 L7 12 L14 19"
        AppSymbol.Mail->"M5 5 H19 Q22 5 22 8 V16 Q22 19 19 19 H5 Q2 19 2 16 V8 Q2 5 5 5 Z M3 7 L11 13 Q12 13.8 13 13 L21 7"
        AppSymbol.Lock->"M7.5 10 V7 A4.5 4.5 0 0 1 16.5 7 V10 M7 10 H17 Q20 10 20 13 V18 Q20 21 17 21 H7 Q4 21 4 18 V13 Q4 10 7 10 Z M12 14.5 V16.5"
        AppSymbol.Spark->"M10 4 Q11 12 18 13 Q11 14 10 22 Q9 14 2 13 Q9 12 10 4 Z M19 2 V8 M16 5 H22"
        AppSymbol.Trophy->"M6 3 H18 V8 C18 12 15 15 12 15 C9 15 6 12 6 8 Z M6 5 H2 Q2 11 7 11 M18 5 H22 Q22 11 17 11 M12 15 V20 M7 21 H17"
        AppSymbol.Target->"M21 11 A9 9 0 1 1 13 3 M16 12 A4 4 0 1 1 12 8 M12 12 L20 4 M17 3 V7 H21"
        AppSymbol.Arrow->"M4 12 H20 M14 6 L20 12 L14 18"
        AppSymbol.Flag->"M5 22 V4 Q8 2 12 4 Q16 6 20 4 V14 Q16 16 12 14 Q8 12 5 14"
        AppSymbol.Bolt->"M14 2 L4 14 H11 L10 22 L20 10 H13 Z"
        AppSymbol.Calendar->"M6 5 H18 Q21 5 21 8 V18 Q21 21 18 21 H6 Q3 21 3 18 V8 Q3 5 6 5 Z M8 3 V7 M16 3 V7 M3 10 H21 M9 15 L11 17 L15 13"
        AppSymbol.Settings->"M3 7 H7 M13 7 H21 M3 17 H11 M17 17 H21 M13 7 A3 3 0 1 0 7 7 A3 3 0 1 0 13 7 Z M17 17 A3 3 0 1 0 11 17 A3 3 0 1 0 17 17 Z"
    }
    return androidx.compose.ui.graphics.vector.ImageVector.Builder(symbol.name,24.dp,24.dp,24f,24f)
        .addPath(androidx.compose.ui.graphics.vector.PathParser().parsePathString(data).toNodes(),
            fill=null,stroke=SolidColor(Color.Black),strokeLineWidth=1.9f,
            strokeLineCap=StrokeCap.Round,strokeLineJoin=StrokeJoin.Round).build()
}

enum class AppTone { Primary, Success, Muted, Danger, Gold }

/** Badges describe state. Keep the action on a separate, full-sized control. */
@Composable
fun AppBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: AppTone = AppTone.Primary,
    symbol: AppSymbol? = null
) {
    val palette = MaterialTheme.colorScheme
    val (background, foreground) = when (tone) {
        AppTone.Primary -> palette.primaryContainer to palette.onPrimaryContainer
        AppTone.Success -> palette.secondaryContainer to palette.onSecondaryContainer
        AppTone.Muted -> palette.surfaceVariant to palette.onSurfaceVariant
        AppTone.Danger -> palette.errorContainer to palette.onErrorContainer
        AppTone.Gold -> palette.tertiaryContainer to palette.onTertiaryContainer
    }
    Surface(modifier, shape = MaterialTheme.shapes.small, color = background, contentColor = foreground) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (symbol != null) AppIcon(symbol, size = 16.dp)
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun AppSectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    symbol: AppSymbol? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val stacked = trailing != null && (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.15f)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (symbol != null) {
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                        AppIcon(symbol, modifier = Modifier.padding(8.dp), size = 20.dp,
                            tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                if (!stacked) trailing?.invoke()
            }
            if (stacked) trailing?.invoke()
        }
    }
}

@Composable
fun AppEmptyState(symbol: AppSymbol, title: String, description: String = "") {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(
            Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppIllustration(symbol)
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            if (description.isNotBlank()) Text(
                description, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun AppDisclosure(title: String, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable(title) { mutableStateOf(false) }
    val angle by animateFloatAsState(if (expanded) 90f else -90f, tween(200), label = "disclosure")
    val palette = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().animateContentSize(tween(220))) {
        Surface(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { stateDescription = if (expanded) "已展开" else "已折叠" },
            shape = MaterialTheme.shapes.medium,
            color = if (expanded) palette.primaryContainer else palette.surfaceVariant,
            contentColor = if (expanded) palette.onPrimaryContainer else palette.onSurface
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                AppIcon(AppSymbol.Back, modifier = Modifier.rotate(angle), size = 20.dp)
            }
        }
        if (expanded) Column(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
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

@Composable
fun AppRefreshButton(
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    loading: Boolean = false,
    modifier: Modifier = Modifier
) {
    IconButton(
        modifier = modifier.size(48.dp).semantics { contentDescription = description },
        enabled = enabled && !loading,
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary)
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else AppIcon(AppSymbol.Refresh, size = 22.dp)
    }
}
