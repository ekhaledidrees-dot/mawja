package com.khaled.mawja

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp

class ShieldActions(
    val sites: (Boolean) -> Unit = {},
    val vpn: (Boolean) -> Unit = {},
    val app: (String, Boolean) -> Unit = { _, _ -> },
    val pin: (String) -> Unit = {},
    val unlock: (String) -> Unit = {},
    val forgot: () -> Unit = {},
)

@Composable
fun ColumnScope.ShieldScreen(state: ShieldState, uptime: Long, actions: ShieldActions) {
    if (!state.loaded) {
        CircularProgressIndicator(Modifier.padding(top = 40.dp).align(Alignment.CenterHorizontally))
        return
    }
    val shield = state.shield
    if (shield.pin.isNotEmpty() && !state.unlocked) return Locked(shield, uptime, actions)
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val works = state.filtering && state.leaks == false
    Toggle(
        stringResource(R.string.block_porn),
        when {
            !shield.sites -> state.failed?.let { stringResource(it) }
            state.vpnRunning && state.leaks == true -> stringResource(R.string.block_porn_vpn)
            !state.filtering || state.leaks == true -> stringResource(R.string.block_porn_lost)
            state.leaks == null -> null
            state.vpnRunning -> stringResource(R.string.block_porn_with_vpn)
            else -> stringResource(R.string.block_porn_works)
        },
        shield.sites, !state.busy, big = true, warn = if (shield.sites) !works else state.failed != null, onChange = actions.sites,
    )
    Toggle(stringResource(R.string.block_vpn), stringResource(R.string.block_vpn_why), shield.vpn, !state.busy, big = true, onChange = actions.vpn)

    var ask by remember { mutableStateOf(false) }
    if (shield.on || shield.pin.isNotEmpty()) {
        OutlinedButton({ if (shield.pin.isEmpty()) ask = true else actions.pin("") }, Modifier.fillMaxWidth().padding(top = 20.dp).heightIn(min = 52.dp)) {
            Text(stringResource(if (shield.pin.isEmpty()) R.string.pin_set else R.string.pin_remove))
        }
    }

    Heading(stringResource(R.string.block_apps), Modifier.padding(top = 24.dp, bottom = 4.dp))
    var query by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 8.dp), label = { Text(stringResource(R.string.search_apps)) }, singleLine = true)
    state.choices.filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }
        .sortedBy { if (it.name in shield.apps || it.suspended) 0 else if (shield.sites && it.sneaky) 1 else 2 }
        .forEach { app ->
            key(app.name) { Toggle(app.label, if (shield.sites && app.sneaky) stringResource(R.string.app_sneaky) else null, app.name in shield.apps || app.suspended, !state.busy) { actions.app(app.name, it) } }
        }

    if (ask) {
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text(stringResource(R.string.pin_set)) },
            text = { PinField(pin) { pin = it } },
            confirmButton = { TextButton({ actions.pin(pin); ask = false }, enabled = pin.length >= 4) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ ask = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Locked(shield: Shield, uptime: Long, actions: ShieldActions) {
    var pin by remember { mutableStateOf("") }
    Text(stringResource(R.string.pin_locked), Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.headlineSmall)
    PinField(pin) { pin = it }
    MainButton(stringResource(R.string.pin_open), Modifier.padding(top = 16.dp), enabled = pin.length >= 4) { actions.unlock(pin); pin = "" }
    if (shield.forgotAt == 0L) {
        TextButton(actions.forgot, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.pin_forgot)) }
    } else {
        val hours = ((shield.forgotAt + 24 * 3_600_000L - uptime) / 3_600_000L + 1).coerceIn(1, 24)
        Quiet(stringResource(R.string.pin_waiting, ltr("$hours")), Modifier.padding(top = 16.dp))
    }
}

/** لوحة المفاتيح العربية تكتب ٠١٢، والرمز نفسه يجب أن يعمل بأي لوحة. */
private fun digitsOnly(text: String) = text.mapNotNull { c -> Character.digit(c, 10).takeIf { it >= 0 } }.joinToString("").take(12)

@Composable
private fun PinField(value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value,
    onValueChange = { onChange(digitsOnly(it)) },
    modifier = Modifier.fillMaxWidth(),
    label = { Text(stringResource(R.string.pin_hint)) },
    singleLine = true,
    textStyle = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr),
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
)

@Composable
fun Toggle(name: String, note: String?, on: Boolean, enabled: Boolean, big: Boolean = false, warn: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = onChange).heightIn(min = if (big) 72.dp else 56.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
            if (note != null) Quiet(note, color = if (warn) Quality.Fair.color() else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null, enabled = enabled)
    }
}
