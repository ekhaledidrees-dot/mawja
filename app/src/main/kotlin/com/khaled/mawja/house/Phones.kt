package com.khaled.mawja.house

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.khaled.mawja.Heading
import com.khaled.mawja.MainButton
import com.khaled.mawja.PlanRules
import com.khaled.mawja.Quiet
import com.khaled.mawja.R
import com.khaled.mawja.share.Nearby
import com.khaled.mawja.share.ShareActions
import com.khaled.mawja.share.SharePart
import com.khaled.mawja.share.ShareState

/** near: ‏null قبل أول بحث. */
data class PhonesState(val near: List<Nearby>? = null, val searching: Boolean = false, val pairing: Boolean = false)

class PhonesActions(val search: () -> Unit = {}, val pair: (Nearby, String) -> Unit = { _, _ -> }, val remove: (String) -> Unit = {})

/** طرفا الربط في صفحة واحدة: هذا الهاتف يُعطي عدّاده، أو يقرأ عدّادات البيت. */
@Composable
fun ColumnScope.PhonesScreen(house: House, state: PhonesState, share: ShareState, actions: PhonesActions, shareActions: ShareActions) {
    var asking by remember { mutableStateOf<Nearby?>(null) }
    Heading(stringResource(R.string.phones_read))
    house.linked.forEach { phone ->
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(house.names[phone.id].orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            TextButton({ actions.remove(phone.id) }) { Text(stringResource(R.string.phones_remove)) }
        }
    }
    val fresh = state.near?.filter { near -> house.linked.none { it.id == near.id } }
    fresh?.forEach { near ->
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(near.name.ifEmpty { stringResource(R.string.phones_taken) }, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            if (near.name.isNotEmpty()) TextButton({ asking = near }, enabled = !state.pairing) { Text(stringResource(R.string.phones_link)) }
        }
    }
    if (state.searching || state.pairing) CircularProgressIndicator(Modifier.padding(vertical = 16.dp).align(Alignment.CenterHorizontally))
    else if (fresh != null && fresh.isEmpty()) Quiet(stringResource(R.string.phones_none), Modifier.padding(top = 8.dp))
    MainButton(stringResource(R.string.phones_search), Modifier.padding(top = 12.dp), enabled = !state.searching && !state.pairing, onClick = actions.search)
    HorizontalDivider(Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
    SharePart(share, shareActions)
    asking?.let { near ->
        var code by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(near.name) },
            text = {
                Column {
                    OutlinedTextField(
                        code, { code = PlanRules.tidy(it).filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.phones_code)) }, singleLine = true,
                        textStyle = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            },
            confirmButton = { TextButton({ actions.pair(near, code); asking = null }, enabled = code.length == 6) { Text(stringResource(R.string.phones_link)) } },
            dismissButton = { TextButton({ asking = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
