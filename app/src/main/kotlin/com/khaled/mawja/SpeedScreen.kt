package com.khaled.mawja

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.ln

class SpeedActions(
    val choose: (Target) -> Unit = {},
    val start: (Target) -> Unit = {},
    val stop: () -> Unit = {},
    val effort: (Effort) -> Unit = {},
    val compare: (Sim) -> Unit = {},
    val pick: (Sim, NetMode) -> Unit = { _, _ -> },
)

/** قبل أندرويد 11 لا طريق إلى شريحة ليست للإنترنت، فقياسها يقيس الأخرى. */
fun canMeasure(sim: Sim, several: Boolean) = sim.usesData || !several || Build.VERSION.SDK_INT >= 30

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.SpeedScreen(state: SpeedState, net: NetState, actions: SpeedActions) {
    val lines = net.sims.filter { canMeasure(it, net.sims.size > 1) }.map { Target.OfSim(it.subId) } + listOfNotNull(Target.Wifi.takeIf { net.onWifi })
    val line = state.line?.takeIf { it in lines || state.running } ?: lines.firstOrNull { it is Target.OfSim && net.sims.any { sim -> sim.subId == it.subId && sim.usesData } } ?: lines.firstOrNull() ?: Target.Wifi
    val sim = net.sims.firstOrNull { line == Target.OfSim(it.subId) }
    if (lines.size > 1) {
        FlowRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            lines.forEach { one ->
                val name = net.sims.firstOrNull { one == Target.OfSim(it.subId) }?.let { it.name.ifEmpty { stringResource(R.string.sim_number, ltr("${it.slot + 1}")) } } ?: stringResource(R.string.wifi)
                FilterChip(
                    selected = one == line, onClick = { actions.choose(one) }, enabled = !state.running || one == line,
                    leadingIcon = { Icon(painterResource(if (one == Target.Wifi) R.drawable.ic_wifi else R.drawable.ic_cell_tower), null, Modifier.size(18.dp)) },
                    label = { Text(name, Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.titleSmall) },
                )
            }
        }
    }
    val speed = state.speed
    val uploading = state.running && speed?.up != null
    Dial(if (uploading) speed.up else speed?.down, Modifier.align(Alignment.CenterHorizontally)) {
        Text(ltr((if (uploading) speed.up else speed?.down)?.let(Format::mbps) ?: "–"), style = MaterialTheme.typography.displayMedium)
        Quiet("Mbps")
        when {
            state.trying != null -> Quiet(modeName(state.trying), color = MaterialTheme.colorScheme.primary)
            state.running -> Quiet(stringResource(if (uploading) R.string.upload else R.string.download), color = MaterialTheme.colorScheme.primary)
            sim != null && sim.label.isNotEmpty() -> Quiet(ltr(listOfNotNull(sim.label, sim.dbm?.let { "$it dBm" }).joinToString(" · ")))
        }
    }
    if (speed != null && state.trying == null) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).semantics { if (!state.running) liveRegion = LiveRegionMode.Polite }) {
            Number(stringResource(R.string.download), speed.down?.let(Format::mbps), Modifier.weight(1f))
            Number(stringResource(R.string.upload), speed.up?.let(Format::mbps), Modifier.weight(1f))
            Number(stringResource(R.string.latency), speed.idleMs?.let { "$it ms" }, Modifier.weight(1f))
        }
        if (!state.running) {
            if (speed.loadedMs != null) Fact(stringResource(R.string.latency_loaded), ltr("${speed.loadedMs} ms"), Modifier.padding(top = 12.dp))
            if (speed.idleMs != null && speed.loadedMs != null && speed.loadedMs - speed.idleMs > 200) Quiet(stringResource(R.string.tip_loaded))
            if (speed.atLeast) Quiet(stringResource(R.string.speed_at_least), Modifier.padding(top = 8.dp))
            Quiet(stringResource(R.string.speed_used, Format.bytes(speed.usedBytes)), Modifier.padding(top = 8.dp))
        }
    }
    state.failed?.let { Text(stringResource(it), Modifier.padding(top = 12.dp).align(Alignment.CenterHorizontally).semantics { liveRegion = LiveRegionMode.Polite }, color = Quality.Weak.color(), style = MaterialTheme.typography.titleSmall) }
    if (state.running) {
        OutlinedButton(actions.stop, Modifier.padding(top = 20.dp).fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.stop)) }
    } else {
        val effort = state.effort ?: if (line == Target.Wifi) Effort.Precise else Effort.Light
        MainButton(stringResource(R.string.start_speed), Modifier.padding(top = 20.dp), enabled = lines.isNotEmpty()) { actions.start(line) }
        // الكلفة تُعرف قبل الضغط: الباقة محدودة. وخط بطيء يستهلك أقل بكثير من السقف.
        Quiet(stringResource(R.string.speed_cost, Format.bytes(effort.limit * 2)), Modifier.padding(top = 8.dp).align(Alignment.CenterHorizontally))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Effort.entries.forEachIndexed { index, item ->
                SegmentedButton(item == effort, { actions.effort(item) }, SegmentedButtonDefaults.itemShape(index, Effort.entries.size), Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (item == Effort.Light) R.string.speed_light else R.string.speed_precise))
                }
            }
        }
    }
    if (sim != null && Trials.modes(sim).size > 1) Compare(state, sim, actions)
    if (state.past.isNotEmpty() && !state.running) {
        Heading(stringResource(R.string.past_speeds), Modifier.padding(top = 28.dp, bottom = 4.dp))
        state.past.forEach { past ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(if (past.wifi) R.drawable.ic_wifi else R.drawable.ic_cell_tower), stringResource(if (past.wifi) R.string.wifi else R.string.mobile_data), Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    if (past.label.isNotEmpty()) Text(past.label, style = MaterialTheme.typography.bodyMedium)
                    Quiet(Format.moment(past.at))
                }
                Text(ltr(Format.mbps(past.down) + (past.up?.let { " / " + Format.mbps(it) }.orEmpty())), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** أي وضع أسرع هنا؟ الجواب بالقياس لا بالاسم: 4G فارغة قد تسبق 5G مزدحمة. */
@Composable
private fun Compare(state: SpeedState, sim: Sim, actions: SpeedActions) {
    val rows = if (state.trialOf == sim.subId) state.trial else emptyList()
    val trying = state.trying != null && state.trialOf == sim.subId
    if (state.running && !trying) return
    HorizontalDivider(Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
    Heading(stringResource(R.string.compare_title))
    val top = rows.maxOfOrNull { it.down ?: 0.0 } ?: 0.0
    val best = if (trying) null else Trials.best(rows)
    rows.forEach { row ->
        Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(modeName(row.mode), style = MaterialTheme.typography.titleSmall)
                if (row.mode == NetMode.Auto && row.label.isNotEmpty()) Quiet(ltr(row.label))
                Text(
                    if (row.down == null) stringResource(R.string.compare_none) else ltr("${Format.mbps(row.down)} Mbps"),
                    Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.titleSmall,
                    color = if (row == best) Quality.Good.color() else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (row.down != null && top > 0) LinearProgressIndicator(
                progress = { (row.down / top).toFloat() }, Modifier.fillMaxWidth().padding(top = 6.dp), drawStopIndicator = {},
                color = if (row == best) Quality.Good.color() else MaterialTheme.colorScheme.outline, trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            if (row.down != null) Quiet(ltr(listOfNotNull(row.up?.let { "↑ ${Format.mbps(it)}" }, row.ms?.let { "$it ms" }).joinToString(" · ")), Modifier.padding(top = 4.dp))
        }
    }
    if (trying) {
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(modeName(state.trying!!), style = MaterialTheme.typography.titleSmall)
        }
        return
    }
    if (best != null && best.mode != sim.mode) {
        MainButton(stringResource(R.string.compare_pick, modeName(best.mode)), Modifier.padding(top = 16.dp)) { actions.pick(sim, best.mode) }
        if (best.mode.risksCalls) Quiet(stringResource(R.string.calls_warning), Modifier.padding(top = 8.dp), color = Quality.Fair.color())
    } else if (rows.count { it.down != null } > 1) {
        Quiet(stringResource(if (best == null) R.string.compare_close else R.string.compare_kept), Modifier.padding(top = 12.dp), color = Quality.Good.color())
    }
    TextButton({ actions.compare(sim) }, Modifier.padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(if (rows.isEmpty()) R.string.compare_start else R.string.compare_again)) }
    Quiet(stringResource(R.string.compare_cost, Format.bytes(Trials.LIMIT * 2 * Trials.modes(sim).size)))
}

@Composable
private fun Number(name: String, value: String?, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Quiet(name)
        Text(ltr(value ?: "–"), style = MaterialTheme.typography.titleLarge)
    }
}

/** قوس بمقياس لوغاريتمي: من 1 إلى 1000 ميغابت تُقرأ كلها على وجه واحد. */
@Composable
private fun Dial(value: Double?, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val part by animateFloatAsState(if (value == null) 0f else (ln(1 + value) / ln(1001.0)).toFloat().coerceIn(0f, 1f), label = "dial")
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val fill = MaterialTheme.colorScheme.primary
    Box(modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(1.2f), Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val width = 14.dp.toPx()
            val side = size.width - width
            val stroke = Stroke(width, cap = StrokeCap.Round)
            drawArc(track, 150f, 240f, false, Offset(width / 2, width / 2), Size(side, side), style = stroke)
            // يمتلئ من اليمين: اتجاه القراءة.
            if (part > 0) drawArc(fill, 30f, -240f * part, false, Offset(width / 2, width / 2), Size(side, side), style = stroke)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}
