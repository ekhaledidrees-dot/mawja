package com.khaled.mawja

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** أسماء العناصر كما تظهر في إعدادات هذا الهاتف. */
data class SetupLabels(val build: String?, val wireless: String?, val pair: String?, val samsung: Boolean = false)

class SetupActions(
    val developer: () -> Unit = {},
    val wifi: () -> Unit = {},
    val code: () -> Unit = {},
    val retry: () -> Unit = {},
    val menu: () -> Unit = {},
    val cancel: () -> Unit = {},
)

/** ثلاث خطوات، والشرح للخطوة الحالية وحدها: ما يُفعل داخل إعدادات الهاتف لا يعرفه المستخدم وحده. */
@Composable
fun SetupContent(power: PowerState, paired: Boolean, labels: SetupLabels, actions: SetupActions) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
        Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineSmall)
        when (power) {
            PowerState.Unsupported -> Quiet(stringResource(R.string.setup_unsupported), Modifier.padding(vertical = 16.dp))
            PowerState.Connecting, PowerState.Ready -> Row(
                Modifier.padding(vertical = 32.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Text(stringResource(R.string.setup_connecting), style = MaterialTheme.typography.titleMedium)
            }
            PowerState.Failed -> {
                Quiet(stringResource(R.string.setup_failed), Modifier.padding(vertical = 16.dp))
                MainButton(stringResource(R.string.retry), onClick = actions.retry)
                TextButton(actions.code, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.setup_new_code)) }
            }
            else -> Steps(power, paired, labels, actions)
        }
        TextButton(actions.menu, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.setup_menu))
        }
        TextButton(actions.cancel, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun Steps(power: PowerState, paired: Boolean, labels: SetupLabels, actions: SetupActions) {
    // بعد إعادة تشغيل الهاتف يبقى الواي فاي وحده، والباقي يجري تلقائيًا.
    if (!paired) Quiet(stringResource(R.string.setup_once), Modifier.padding(top = 4.dp))
    val current = when (power) {
        PowerState.NeedsDeveloper -> 0
        PowerState.NeedsWifi -> 1
        else -> 2
    }
    val build = labels.build ?: stringResource(R.string.label_build)
    val wireless = labels.wireless ?: stringResource(R.string.label_wireless)
    val pair = labels.pair ?: stringResource(R.string.label_pair)
    Column(Modifier.padding(vertical = 16.dp)) {
        if (!paired) {
            Step(0, stringResource(R.string.step_developer), current) {
                if (labels.samsung) Quiet(stringResource(R.string.how_samsung))
                Quiet(stringResource(R.string.how_build, build))
            }
        }
        Step(1, stringResource(R.string.step_wifi), current) { Quiet(stringResource(R.string.how_wifi)) }
        if (!paired) {
            Step(2, stringResource(R.string.step_code), current) {
                Quiet(stringResource(R.string.how_wireless, wireless))
                Quiet(stringResource(R.string.how_pair, pair))
                Quiet(stringResource(R.string.how_code))
            }
        }
    }
    when (current) {
        0 -> MainButton(stringResource(R.string.open_about), onClick = actions.developer)
        1 -> MainButton(stringResource(R.string.open_wifi), onClick = actions.wifi)
        else -> MainButton(stringResource(R.string.open_code), onClick = actions.code)
    }
}

@Composable
private fun Step(index: Int, name: String, current: Int, how: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val active = index == current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Surface(
            Modifier.size(30.dp),
            shape = CircleShape,
            color = if (active) scheme.primary else scheme.surfaceContainerHigh,
            contentColor = if (active) scheme.onPrimary else scheme.onSurfaceVariant,
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (index < current) {
                    Icon(painterResource(R.drawable.ic_check), stringResource(R.string.done), Modifier.size(18.dp), tint = Quality.Good.color())
                } else {
                    Text(ltr("${index + 1}"), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                name,
                style = if (active) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                color = if (active) scheme.onSurface else scheme.onSurfaceVariant,
            )
            if (active) how()
        }
    }
}
