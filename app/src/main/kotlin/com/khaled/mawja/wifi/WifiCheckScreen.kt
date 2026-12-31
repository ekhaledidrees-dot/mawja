package com.khaled.mawja.wifi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.khaled.mawja.Heading
import com.khaled.mawja.MainButton
import com.khaled.mawja.Quality
import com.khaled.mawja.Quiet
import com.khaled.mawja.R
import com.khaled.mawja.color
import com.khaled.mawja.ltr

class WifiCheckActions(val run: () -> Unit = {}, val stop: () -> Unit = {}, val fix: (Fix) -> Unit = {}, val locate: () -> Unit = {}, /** null: السجل يعمل. */ val log: (() -> Unit)? = null)

@Composable
internal fun Say.read(): String = if (text == null) args.joinToString(" ") else stringResource(text, *args.toTypedArray())

private val Status.quality get() = when (this) { Status.Bad -> Quality.Weak; Status.Weak -> Quality.Fair; Status.Good -> Quality.Good; Status.Unknown -> Quality.None }

private val Overall.quality get() = when (this) { Overall.Great -> Quality.Good; Overall.Fine -> Quality.Fair; Overall.Poor -> Quality.Weak; Overall.Partial -> Quality.None }

/** زر واحد، ثم التقدم، ثم المشاكل أولًا والباقي مطويًا. */
@Composable
fun ColumnScope.WifiCheckPart(state: WifiCheckState, actions: WifiCheckActions) {
    if (state.running) return Running(state, actions.stop)
    if (state.findings.isEmpty()) return MainButton(stringResource(R.string.wc_start), Modifier.padding(top = 16.dp), onClick = actions.run)

    val (problems, rest) = state.findings.partition { it.status <= Status.Weak }
    val (unknown, fine) = rest.partition { it.status == Status.Unknown }
    val (hidden, unread) = unknown.partition { it.need == Need.Location }
    val overall = WifiAudit.overall(state.findings)
    Text(
        stringResource(overall.text), Modifier.padding(top = 20.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.headlineSmall, color = overall.quality.color(),
    )
    state.changed?.let { Changes(it) }
    var all by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(top = 8.dp)) {
        val shown = if (all) problems else problems.take(FIRST)
        // عدة مشاكل حلها في مكان واحد: زر واحد عند أولها يكفي.
        val first = shown.filter { it.fix != null }.distinctBy { it.fix }.map { it.id }
        shown.forEach { key(it.id) { Problem(if (it.id in first) it else it.copy(fix = null), actions.fix) } }
    }
    if (problems.size > FIRST && !all) Fold(stringResource(R.string.wc_rest, ltr("${problems.size - FIRST}")), false) { all = true }
    if (hidden.isNotEmpty()) {
        OutlinedButton(actions.locate, Modifier.padding(vertical = 8.dp).fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.wc_locate, ltr("${hidden.size}"))) }
    }
    if (actions.log != null && unread.any { it.need == Need.Log }) {
        OutlinedButton(actions.log, Modifier.padding(vertical = 8.dp).fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.wc_log_on)) }
    }
    if (fine.isNotEmpty()) Folded("fine", stringResource(R.string.wc_good, ltr("${fine.size}"))) { fine.forEach { Line(it) } }
    if (unread.isNotEmpty()) Folded("unknown", stringResource(R.string.wc_unread, ltr("${unread.size}"))) { unread.forEach { Line(it) } }
    MainButton(stringResource(R.string.wc_again), Modifier.padding(top = 12.dp), onClick = actions.run)
}

@Composable
private fun Running(state: WifiCheckState, stop: () -> Unit) {
    val count = stringResource(R.string.wc_count, ltr("${state.done}"), ltr("${state.total}"))
    Column(Modifier.fillMaxWidth().padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.current?.let { stringResource(it.title) } ?: stringResource(R.string.wc_starting), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Quiet(count)
        }
        LinearProgressIndicator({ state.done.toFloat() / state.total }, Modifier.fillMaxWidth().semantics { contentDescription = count }, drawStopIndicator = {})
        OutlinedButton(stop, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.stop)) }
    }
}

@Composable
private fun Problem(finding: WifiFinding, onFix: (Fix) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(R.drawable.ic_alert), stringResource(if (finding.status == Status.Bad) R.string.wc_bad else R.string.wc_weak), Modifier.padding(top = 2.dp).size(22.dp), tint = finding.status.quality.color())
        Column(Modifier.weight(1f)) {
            Head(finding)
            finding.advice?.let { Quiet(it.read(), Modifier.padding(top = 2.dp)) }
            finding.fix?.let { fix ->
                OutlinedButton({ onFix(fix) }, Modifier.padding(top = 6.dp).heightIn(min = 48.dp)) { Text(stringResource(fix.label)) }
            }
        }
    }
}

@Composable
private fun Head(finding: WifiFinding) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(stringResource(finding.title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    finding.value?.let { Text(it.read(), Modifier.widthIn(max = 170.dp), style = MaterialTheme.typography.titleSmall, color = finding.status.quality.color()) }
}

@Composable
private fun Line(finding: WifiFinding) = Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
    if (finding.status == Status.Unknown) {
        Head(finding.copy(value = Say(R.string.wc_unknown)))
        Quiet(stringResource(finding.need.text))
    } else {
        Head(finding)
    }
}

@Composable
private fun Folded(key: String, title: String, content: @Composable () -> Unit) {
    var open by rememberSaveable(key = key) { mutableStateOf(false) }
    Fold(title, open) { open = !open }
    if (open) Column(Modifier.padding(bottom = 8.dp)) { content() }
}

@Composable
private fun Fold(title: String, open: Boolean, onClick: () -> Unit) {
    val now = stringResource(if (open) R.string.wc_opened else R.string.wc_closed)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).semantics { stateDescription = now }.heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(24.dp).rotate(if (open) 180f else 0f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** بعد إصلاح: ما تبدّل وحده، قبل وبعد. */
@Composable
private fun Changes(list: List<Changed>) {
    Surface(Modifier.fillMaxWidth().padding(top = 12.dp), color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (list.isEmpty()) return@Column Quiet(stringResource(R.string.wc_same))
            Heading(stringResource(R.string.wc_changed))
            list.forEach { one ->
                Column {
                    Text(stringResource(one.id.title), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.wc_was, one.was.value?.read() ?: stringResource(one.was.status.word), one.now.value?.read() ?: stringResource(one.now.status.word)),
                        style = MaterialTheme.typography.titleSmall, color = one.now.status.quality.color(),
                    )
                }
            }
        }
    }
}

private val Status.word get() = when (this) { Status.Bad -> R.string.wc_bad; Status.Weak -> R.string.wc_weak; Status.Good -> R.string.wc_ok; Status.Unknown -> R.string.wc_unknown }

/** أول ما يُصلح. والباقي بضغطة. */
private const val FIRST = 6
