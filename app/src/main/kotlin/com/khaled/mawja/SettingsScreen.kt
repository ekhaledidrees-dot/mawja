package com.khaled.mawja

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(theme: ThemeMode, power: PowerState, onTheme: (ThemeMode) -> Unit, onControl: () -> Unit, onStop: () -> Unit, onBack: () -> Unit, onOwner: (OwnerPage) -> Unit = {}, onUpdate: () -> Unit = {}, onSite: () -> Unit = {}, language: Language = Language.System, onLanguage: (Language) -> Unit = {}, snackbar: @Composable () -> Unit = {}) {
    Scaffold(
        snackbarHost = snackbar,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.verticalScroll(rememberScrollState()).padding(padding)) {
            Text(
                stringResource(R.string.theme),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(16.dp).semantics { heading() },
            )
            Column(Modifier.selectableGroup()) {
                ThemeMode.entries.forEach { mode ->
                    ListItem(
                        modifier = Modifier.selectable(
                            selected = mode == theme,
                            role = Role.RadioButton,
                            onClick = { onTheme(mode) },
                        ),
                        leadingContent = { RadioButton(selected = mode == theme, onClick = null) },
                    ) { Text(stringResource(mode.label)) }
                }
            }
            Text(
                stringResource(R.string.language),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(16.dp).semantics { heading() },
            )
            Column(Modifier.selectableGroup()) {
                Language.entries.forEach { one ->
                    ListItem(
                        modifier = Modifier.selectable(selected = one == language, role = Role.RadioButton, onClick = { onLanguage(one) }),
                        leadingContent = { RadioButton(selected = one == language, onClick = null) },
                    ) { Text(when (one) { Language.System -> stringResource(R.string.language_phone); Language.Arabic -> "العربية"; Language.English -> "English" }) }
                }
            }
            val ready = power == PowerState.Ready
            ListItem(
                modifier = Modifier.clickable(enabled = !ready, role = Role.Button, onClick = onControl),
                trailingContent = { Text(stringResource(if (ready) R.string.control_on else R.string.control_off)) },
            ) { Text(stringResource(R.string.control)) }
            if (ready) {
                ListItem(modifier = Modifier.clickable(role = Role.Button, onClick = onStop)) {
                    Text(stringResource(R.string.control_stop), color = MaterialTheme.colorScheme.error)
                }
            }
            listOf(OwnerPage.Cards to R.string.cards, OwnerPage.About to R.string.about, OwnerPage.Support to R.string.support, OwnerPage.Privacy to R.string.privacy).forEach { (page, name) ->
                ListItem(modifier = Modifier.clickable(role = Role.Button, onClick = { onOwner(page) })) { Text(stringResource(name)) }
            }
            ListItem(modifier = Modifier.clickable(role = Role.Button, onClick = onUpdate), trailingContent = { Text(ltr(BuildConfig.VERSION_NAME)) }) {
                Text(stringResource(R.string.update_check))
            }
            ListItem(modifier = Modifier.clickable(role = Role.Button, onClick = onSite)) { Text(stringResource(R.string.site)) }
        }
    }
}

private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.System -> R.string.theme_system
        ThemeMode.Light -> R.string.theme_light
        ThemeMode.Dark -> R.string.theme_dark
    }

/** مرة في الأسبوع على الأكثر، ويختفي بلمسة. */
@Composable
fun UpdateLine(update: Update, onGet: () -> Unit, onHide: () -> Unit) {
    androidx.compose.material3.Surface(Modifier.padding(bottom = 16.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        androidx.compose.foundation.layout.Row(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.update_new, ltr(update.name)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            androidx.compose.material3.TextButton(onGet) { Text(stringResource(R.string.update_get)) }
            androidx.compose.material3.TextButton(onHide) { Text(stringResource(R.string.not_now)) }
        }
    }
}
