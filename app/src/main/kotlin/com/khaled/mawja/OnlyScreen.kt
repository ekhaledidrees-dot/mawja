package com.khaled.mawja

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** مفتاح الوضع في تبويب الاستهلاك. أول تشغيل يمرّ بالاختيار: بلا تطبيق مسموح ينقطع كل شيء. */
@Composable
fun OnlyPart(only: Only, busy: Boolean, actions: UsageActions) {
    Toggle(
        stringResource(R.string.only_title),
        if (only.allowed.isEmpty()) null else stringResource(R.string.only_count, ltr("${only.allowed.size}")),
        only.on, !busy, big = true,
    ) { on -> if (on && only.allowed.isEmpty()) actions.pick() else actions.only(on) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    TextButton(actions.pick, Modifier.padding(bottom = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.only_pick)) }
}

@Composable
fun ColumnScope.OnlyScreen(only: Only, state: PickState, app: (String, Boolean) -> Unit, start: () -> Unit) {
    val choices = state.choices
    if (choices == null) {
        CircularProgressIndicator(Modifier.padding(top = 40.dp).align(Alignment.CenterHorizontally))
        return
    }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (!only.on) {
        MainButton(stringResource(R.string.only_start), Modifier.padding(bottom = 16.dp), enabled = only.allowed.isNotEmpty() && !state.busy, onClick = start)
    }
    var query by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp), label = { Text(stringResource(R.string.search_apps)) }, singleLine = true)
    // المختارة أولًا عند الفتح فقط، فلا يقفز السطر من تحت الإصبع.
    val sorted = remember(choices) { choices.sortedBy { it.name !in only.allowed } }
    sorted.filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }.forEach { choice ->
        key(choice.name) { Toggle(choice.label, null, choice.name in only.allowed, !state.busy) { app(choice.name, it) } }
    }
}
