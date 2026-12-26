package com.habitraid.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.habitraid.app.data.AgentRecommendation
import com.habitraid.app.data.CheckInPlan
import java.io.Serializable

internal data class PlanFields(
    val method: String = "count",
    val days: String = "7",
    val count: String = "1",
    val hours: String = "0",
    val minutes: String = "20",
    val seconds: String = "0",
    val weeklyCount: String = "10"
) : Serializable {
    val timed get() = method == "timed"
    val review get() = method == "review"
    val weeklyTargetCount get() = weeklyCount.toIntOrNull()?.takeIf { it > 0 && review }
    val weeklyDays get() = days.toIntOrNull()?.takeIf { it in 1..7 && !review }
    val quantity get() = count.toIntOrNull()?.takeIf { it in 1..100000 && method == "count" }
    val duration: Int? get() {
        if (!timed) return null
        val h = hours.ifBlank { "0" }.toIntOrNull()?.takeIf { it in 0..24 } ?: return null
        val m = minutes.ifBlank { "0" }.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        val s = seconds.ifBlank { "0" }.toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        return (3600 * h + 60 * m + s).takeIf { it in 60..86400 }
    }
    val valid get() = if (review) weeklyTargetCount != null else weeklyDays != null && when (method) {
        "timed" -> duration != null
        "count" -> quantity != null
        else -> false
    }

    fun matches(advice: AgentRecommendation) =
        method == advice.method && weeklyTargetCount == advice.weeklyTargetCount && weeklyDays == advice.weeklyTargetDays &&
            quantity == advice.targetCount && duration == advice.targetDurationSeconds

    fun fill(advice: AgentRecommendation) = copy(
        method = advice.method, days = advice.weeklyTargetDays?.toString() ?: days,
        weeklyCount = advice.weeklyTargetCount?.toString() ?: weeklyCount,
        count = advice.targetCount?.toString() ?: count
    ).withTime(advice.targetDurationSeconds)

    private fun withTime(total: Int?) = if (total == null) this else copy(
        hours = (total / 3600).toString(),
        minutes = (total / 60 % 60).toString(),
        seconds = (total % 60).toString()
    )

    companion object {
        fun from(plan: CheckInPlan?) = PlanFields(
            method = when (plan?.method) { "review" -> "review"; "timed" -> "timed"; else -> "count" },
            weeklyCount = (plan?.weeklyTargetCount ?: 10).toString(),
            days = (plan?.weeklyTargetDays ?: 7).toString(),
            count = (plan?.targetCount ?: 1).toString()
        ).withTime(plan?.targetDurationSeconds)
    }
}

@Composable
private fun RequiredLabel(text: String) {
    Row {
        Text(text)
        Text(" *", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
internal fun HabitNameField(name: String, enabled: Boolean, submitted: Boolean, change: (String) -> Unit) {
    val trimmed = HabitNameRules.normalize(name)
    OutlinedTextField(
        value = name, onValueChange = change, singleLine = true, enabled = enabled,
        modifier = Modifier.fillMaxWidth(), label = { RequiredLabel("习惯名称") },
        isError = (submitted || name.isNotEmpty()) && !HabitNameRules.isValid(name),
        supportingText = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Text("${trimmed.codePointCount(0, trimmed.length)}/${HabitNameRules.MAX_LENGTH}")
            }
        }
    )
}

@Composable
private fun Metric(label: String, value: String, enabled: Boolean, error: Boolean,
                   modifier: Modifier = Modifier.fillMaxWidth(), suffixText: String? = null,
                   change: (String) -> Unit) {
    OutlinedTextField(
        value, change, modifier = modifier, singleLine = true, enabled = enabled,
        label = { RequiredLabel(label) }, isError = error,
        suffix = if (suffixText == null) null else ({ Text(suffixText) }),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    )
}

@Composable
internal fun PlanEditor(
    busy: Boolean, preferences: String, onPreferences: (String) -> Unit,
    advice: AgentRecommendation?, adviceKey: String?,
    request: (String?) -> Unit, save: (PlanFields) -> Unit,
    plan: CheckInPlan? = null, name: String? = null,
    nameEditable: Boolean = true, onName: (String) -> Unit = {},
    retryDecision: Boolean = false
) {
    var fields by rememberSaveable(plan?.habitId, plan?.version) { mutableStateOf(PlanFields.from(plan)) }
    var applied by rememberSaveable(plan?.habitId, plan?.version) { mutableStateOf<String?>(null) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var showTimeError by rememberSaveable(plan?.habitId, plan?.version) { mutableStateOf(false) }
    LaunchedEffect(adviceKey) {
        if (advice != null && adviceKey != null && applied != adviceKey) {
            fields = fields.fill(advice)
            applied = adviceKey
            showTimeError = false
        }
    }

    val enabled = !busy && !retryDecision && (advice == null || applied == adviceKey)
    val nameValid = name == null || HabitNameRules.isValid(name)
    if (name != null) HabitNameField(name, enabled && nameEditable, attempted, onName)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            preferences, onPreferences, enabled = enabled, modifier = Modifier.fillMaxWidth(),
            label = { Text("偏好（可选）") }, maxLines = 3
        )
        FilledTonalButton(
            onClick = { attempted = true; if (nameValid) request(if (fields.review) "review" else null) },
            enabled = enabled, modifier = Modifier.fillMaxWidth()
        ) {
            AppIcon(AppSymbol.Spark)
            Spacer(Modifier.width(8.dp))
            Text("获取 AI 建议")
        }
    }
    HorizontalDivider()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        for ((method, label) in listOf("count" to "次数", "timed" to "计时", "review" to "图文互审")) {
            FilterChip(
                selected = fields.method == method, enabled = enabled,
                onClick = { fields = fields.copy(method = method); showTimeError = false },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                label = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Text(label) } }
            )
        }
    }
    if (fields.review) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ReviewTarget(fields.weeklyCount, enabled) { fields = fields.copy(weeklyCount = it) }
            Text("没有队友审核，打卡将无法通过。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } else {
        Metric("每周达标天数", fields.days, enabled, fields.weeklyDays == null, suffixText = "天") {
            fields = fields.copy(days = it)
        }
        if (!fields.timed) {
            Metric("每日次数", fields.count, enabled, fields.quantity == null, suffixText = "次") {
                fields = fields.copy(count = it)
            }
        } else {
            Text("每日时长", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Metric("时", fields.hours, enabled, showTimeError, Modifier.weight(1f)) {
                    fields = fields.copy(hours = it)
                    showTimeError = false
                }
                Metric("分", fields.minutes, enabled, showTimeError, Modifier.weight(1f)) {
                    fields = fields.copy(minutes = it)
                    showTimeError = false
                }
                Metric("秒", fields.seconds, enabled, showTimeError, Modifier.weight(1f)) {
                    fields = fields.copy(seconds = it)
                    showTimeError = false
                }
            }
            if (showTimeError) Text("时长限 1 分钟至 24 小时，分和秒各不能超过 59", color = MaterialTheme.colorScheme.error)
        }
    }
    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    AppButton(
        onClick = {
            attempted = true
            showTimeError = fields.timed && fields.duration == null
            if (nameValid && fields.valid) save(fields)
        },
        enabled = (enabled && (!fields.review || fields.valid)) || (!busy && retryDecision), modifier = Modifier.fillMaxWidth()
    ) { Text(if (retryDecision) "重试保存" else "保存方案") }
    if (advice != null) {
        HabitGroup(tinted = true) {
            AppSectionTitle("建议理由", symbol = AppSymbol.Spark)
            Text(advice.rationale)
        }
    }
}

@Composable
private fun ReviewTarget(value: String, enabled: Boolean, change: (String) -> Unit) {
    val amount = value.toIntOrNull() ?: 0
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("每周通过次数", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Surface(shape = CircleShape, color = colors.surfaceVariant) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { change((amount - 1).toString()) },
                    enabled = enabled && amount > 1,
                    modifier = Modifier.semantics { contentDescription = "减少一次" }
                ) { Text("−", style = MaterialTheme.typography.headlineSmall) }
                BasicTextField(value, { input ->
                    if (input.isEmpty() || (input.all { it in '0'..'9' } && input.toIntOrNull() != null))
                        change(input.trimStart('0'))
                }, enabled = enabled, singleLine = true,
                    modifier = Modifier.width(54.dp).semantics { contentDescription = "每周通过次数" },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        color = colors.onSurface, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(colors.primary))
                IconButton(
                    onClick = { change((amount + 1).toString()) },
                    enabled = enabled && amount < Int.MAX_VALUE,
                    modifier = Modifier.semantics { contentDescription = "增加一次" }
                ) { AppIcon(AppSymbol.Plus, tint = if (enabled) colors.primary else colors.outline) }
            }
        }
    }
    if (amount < 1) Text("每周至少 1 次", color = colors.error, style = MaterialTheme.typography.bodySmall)
}
