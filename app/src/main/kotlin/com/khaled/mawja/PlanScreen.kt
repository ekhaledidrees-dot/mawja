package com.khaled.mawja

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp

/** حد اليوم من بيانات الهاتف: كم ذهب، وكم بقي، وهل توقفت. */
@Composable
fun PlanPart(plan: Plan, used: Long?, day: Long, stopped: Boolean, ready: Boolean, actions: UsageActions) {
    var ask by rememberSaveable { mutableStateOf(false) }
    if (plan.limit == 0L) {
        OutlinedButton({ ask = true }, Modifier.fillMaxWidth().padding(bottom = 16.dp).heightIn(min = 52.dp)) { Text(stringResource(R.string.plan_set)) }
    } else {
        val spent = used ?: 0
        Surface(Modifier.fillMaxWidth().padding(bottom = 16.dp), color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Heading(stringResource(R.string.plan_title), Modifier.weight(1f))
                    TextButton({ ask = true }) { Text(stringResource(R.string.plan_change)) }
                }
                Text(stringResource(R.string.plan_used, Format.bytes(spent), Format.bytes(plan.limit)), style = MaterialTheme.typography.bodyLarge)
                LinearProgressIndicator(
                    progress = { (spent.toFloat() / plan.limit).coerceAtMost(1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (spent >= plan.limit) Quality.Weak.color() else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    drawStopIndicator = {},
                )
                if (stopped) {
                    Quiet(stringResource(R.string.plan_stopped), color = Quality.Weak.color())
                    MainButton(stringResource(R.string.plan_data_on), onClick = actions.data)
                } else if (plan.free != 0L && plan.free == day) {
                    Quiet(stringResource(R.string.plan_free))
                }
            }
        }
    }
    if (ask) LimitAsk(plan.limit, ready, { ask = false }, actions.limit)
}

@Composable
private fun LimitAsk(limit: Long, ready: Boolean, onClose: () -> Unit, onSave: (Long) -> Unit) {
    val (start, unit) = PlanRules.typed(limit)
    var text by rememberSaveable { mutableStateOf(start) }
    var giga by rememberSaveable { mutableStateOf(unit) }
    val bytes = PlanRules.bytes(text, giga)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.plan_amount)) },
        text = { LimitForm(text, giga, ready, { text = it }, { giga = it }) },
        confirmButton = { TextButton({ bytes?.let(onSave); onClose() }, enabled = bytes != null) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            if (limit > 0) TextButton({ onSave(0); onClose() }) { Text(stringResource(R.string.no_limit)) }
            TextButton(onClose) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun LimitForm(text: String, giga: Boolean, ready: Boolean, onText: (String) -> Unit, onGiga: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { onText(PlanRules.tidy(it)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.plan_mobile)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(false, true).forEachIndexed { index, big ->
                SegmentedButton(
                    selected = big == giga, onClick = { onGiga(big) },
                    shape = SegmentedButtonDefaults.itemShape(index, 2), modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(if (big) "GB" else "MB") }
            }
        }
        // الصدق قبل الحفظ: بلا تحكم لا إيقاف، ومعه قد يتأخر.
        Quiet(stringResource(if (ready) R.string.plan_note else R.string.plan_note_only))
    }
}
