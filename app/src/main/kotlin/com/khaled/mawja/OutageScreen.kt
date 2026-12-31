package com.khaled.mawja

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** متى انقطع الإنترنت وكم طال، وزر يرسل ذلك إلى الشركة. */
@Composable
fun OutagePart(logging: Boolean, log: List<Outage>, onLog: (Boolean) -> Unit, onShare: () -> Unit) {
    Toggle(stringResource(R.string.outage_log), stringResource(R.string.outage_note), logging, true, big = true, onChange = onLog)
    if (log.isEmpty()) {
        if (logging) Quiet(stringResource(R.string.outage_none), Modifier.padding(top = 8.dp))
        return
    }
    var all by rememberSaveable { mutableStateOf(false) }
    log.take(if (all) log.size else FEW).forEach { outage ->
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(if (outage.wifi) R.drawable.ic_wifi else R.drawable.ic_cell_tower),
                stringResource(if (outage.wifi) R.string.wifi else R.string.mobile_data),
                Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Quiet(Format.moment(outage.start), Modifier.weight(1f).padding(horizontal = 12.dp))
            if (outage.open) Text(stringResource(R.string.outage_open), style = MaterialTheme.typography.bodyLarge, color = Quality.Weak.color())
            else Text(lasted(outage.length), style = MaterialTheme.typography.bodyLarge)
        }
    }
    if (!all && log.size > FEW) TextButton({ all = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.more)) }
    OutlinedButton(onShare, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.outage_share)) }
}

@Composable
private fun lasted(length: Long): String {
    val (hours, minutes) = OutageRules.split(length)
    return when {
        hours > 0 -> stringResource(R.string.time_hours, ltr("$hours"), ltr("$minutes"))
        minutes > 0 -> stringResource(R.string.time_minutes, ltr("$minutes"))
        else -> stringResource(R.string.time_less)
    }
}

private const val FEW = 5
