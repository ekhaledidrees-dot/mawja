package com.khaled.mawja.share

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.khaled.mawja.Fact
import com.khaled.mawja.Format
import com.khaled.mawja.Heading
import com.khaled.mawja.MainButton
import com.khaled.mawja.Quiet
import com.khaled.mawja.R
import com.khaled.mawja.Toggle
import com.khaled.mawja.ltr

class ShareActions(
    val share: (Boolean) -> Unit = {},
    /** شاشة إذن قراءة الاستهلاك. */
    val allow: () -> Unit = {},
    val notify: () -> Unit = {},
    val code: () -> Unit = {},
    val unlink: () -> Unit = {},
)

@Composable
fun ColumnScope.SharePart(state: ShareState, actions: ShareActions) {
    Toggle(stringResource(R.string.share_title), null, state.on, true, big = true, onChange = actions.share)
    if (!state.on) return
    val code = state.code
    when {
        !state.visible -> MainButton(stringResource(R.string.share_allow_note), onClick = actions.notify)
        !state.allowed -> MainButton(stringResource(R.string.allow_usage), onClick = actions.allow)
        state.owner != null -> Linked(state, state.owner, actions.unlink)
        !state.wifi -> Quiet(stringResource(R.string.share_wifi))
        code != null -> {
            Quiet(stringResource(R.string.share_code), Modifier.align(Alignment.CenterHorizontally))
            Text(
                ltr("${code.take(3)} ${code.drop(3)}"), Modifier.align(Alignment.CenterHorizontally).padding(vertical = 8.dp),
                fontSize = 48.sp, lineHeight = 60.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1,
            )
        }
        state.paused -> Quiet(stringResource(R.string.share_paused))
        else -> MainButton(stringResource(R.string.share_code_show), onClick = actions.code)
    }
}

@Composable
private fun Linked(state: ShareState, owner: String, onUnlink: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    Heading(stringResource(R.string.share_owner, isolate(owner)), Modifier.padding(bottom = 4.dp))
    Fact(stringResource(R.string.share_month), Format.bytes(state.month))
    if (state.quota > 0) Fact(stringResource(R.string.share_rest), stringResource(R.string.plan_used, Format.bytes(state.left), Format.bytes(state.quota)))
    OutlinedButton({ ask = true }, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.share_unlink)) }
    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text(stringResource(R.string.share_unlink_ask)) },
            confirmButton = { TextButton({ ask = false; onUnlink() }) { Text(stringResource(R.string.share_unlink)) } },
            dismissButton = { TextButton({ ask = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
