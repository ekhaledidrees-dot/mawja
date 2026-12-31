package com.khaled.mawja

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** أفعال الشاشة. إن لم يكن التحكم مفعّلًا يقرر المستدعي البديل. */
class NetworkActions(
    val wifi: () -> Unit = {},
    val data: () -> Unit = {},
    val refresh: () -> Unit = {},
    val mode: (Sim, NetMode) -> Unit = { _, _ -> },
    val dataSim: (Sim) -> Unit = {},
    val speed: (Sim) -> Unit = {},
    val allowPhone: () -> Unit = {},
)

@Composable
fun ColumnScope.NetworkScreen(net: NetState, actions: NetworkActions, check: @Composable ColumnScope.() -> Unit = {}) {
    if (!net.loaded) return
    Hero(net)
    val refreshName = stringResource(if (net.refreshing) R.string.refreshing else R.string.refresh)
    if (LocalDensity.current.fontScale > 1.3f) {
        // الخط الكبير: أزرار بعرض الشاشة بدل ثلاثة أعمدة تنكسر فيها الكلمات.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickTile(R.drawable.ic_wifi, stringResource(R.string.wifi), net.wifiOn, actions.wifi, Modifier.fillMaxWidth(), line = true)
            if (net.hasPhone) {
                QuickTile(R.drawable.ic_swap_vert, stringResource(R.string.mobile_data), net.dataOn, actions.data, Modifier.fillMaxWidth(), line = true)
            }
            QuickTile(R.drawable.ic_autorenew, refreshName, null, actions.refresh, Modifier.fillMaxWidth(), net.refreshing, line = true)
        }
    } else {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val tile = Modifier.weight(1f).fillMaxHeight()
            QuickTile(R.drawable.ic_wifi, stringResource(R.string.wifi), net.wifiOn, actions.wifi, tile)
            if (net.hasPhone) QuickTile(R.drawable.ic_swap_vert, stringResource(R.string.mobile_data), net.dataOn, actions.data, tile)
            QuickTile(R.drawable.ic_autorenew, refreshName, null, actions.refresh, tile, net.refreshing)
        }
    }
    // على بيانات الهاتف نوع الشبكة هو الأهم، وعلى الواي فاي الفحص.
    if (net.onWifi) check()
    Sims(net, actions)
    if (!net.onWifi) check()
}

@Composable
private fun Sims(net: NetState, actions: NetworkActions) {
    when {
        !net.hasPhone -> Unit
        !net.phoneAllowed -> Ask(
            R.drawable.ic_sim_card, stringResource(R.string.allow_phone), stringResource(R.string.allow_phone_why),
            onClick = actions.allowPhone,
        )
        net.sims.isEmpty() -> Quiet(stringResource(R.string.no_sim), Modifier.padding(top = 24.dp))
        else -> net.sims.forEachIndexed { index, sim ->
            if (index > 0) HorizontalDivider(Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
            SimSection(sim, net.sims.size > 1, net.wanted[sim.subId], net.outcomes[sim.subId], net.undo[sim.subId], actions, net.hold[sim.subId])
        }
    }
}

fun offlineReason(net: NetState): Int = when {
    net.airplane && !net.wifiOn -> R.string.offline_airplane
    net.wifiOn -> R.string.offline
    net.hasPhone && !net.dataOn -> R.string.offline_data
    net.phoneAllowed && net.hasPhone && net.sims.isEmpty() -> R.string.no_sim
    else -> R.string.offline
}

@Composable
private fun Hero(net: NetState) {
    val sim = net.sims.firstOrNull(Sim::usesData) ?: net.sims.firstOrNull()
    val link = net.link.takeIf { net.onWifi }
    val name: String
    val quality: Quality
    val detail: String
    when {
        net.onWifi -> {
            name = link?.ssid ?: stringResource(R.string.wifi_unknown)
            quality = link?.quality ?: Quality.None
            detail = link?.let { ltr("${Channels.bandLabel(it.frequency)} · ${it.dbm} dBm") }.orEmpty()
        }
        net.onCell && sim != null -> {
            name = sim.name
            quality = sim.quality
            detail = ltr(listOfNotNull(sim.label.ifEmpty { null }, sim.band, sim.dbm?.let { "$it dBm" }).joinToString("\u00A0· "))
        }
        net.onCell -> {
            name = stringResource(R.string.mobile_data)
            quality = Quality.None
            detail = ""
        }
        else -> {
            // السبب لا العَرَض: من انقطع عنه النت يحتاج أن يعرف ماذا يشغّل.
            name = stringResource(offlineReason(net))
            quality = Quality.None
            detail = ""
        }
    }
    val known = quality != Quality.None
    Column(Modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        Text(name, style = MaterialTheme.typography.headlineMedium)
        // ارتفاع ثابت أدنى كي لا تقفز الأزرار تحت الإصبع عند انقطاع الاتصال.
        Row(
            Modifier.heightIn(min = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (known) {
                Text(
                    stringResource(R.string.signal_is, stringResource(quality.label)),
                    style = MaterialTheme.typography.titleMedium,
                    color = quality.color(),
                )
            }
            if (detail.isNotEmpty()) Quiet(detail)
        }
        Wave(quality, Modifier.fillMaxWidth().padding(top = 8.dp).height(88.dp))
    }
}

@Composable
private fun QuickTile(
    @DrawableRes icon: Int,
    name: String,
    on: Boolean?,
    onClick: () -> Unit,
    modifier: Modifier,
    busy: Boolean = false,
    /** سطر واحد بعرض الشاشة: الخط الكبير يحتاج المكان. */
    line: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val state = on?.let { stringResource(if (it) R.string.on else R.string.off) }
    Surface(
        onClick = onClick,
        enabled = !busy,
        modifier = modifier.semantics {
            role = if (on == null) Role.Button else Role.Switch
            if (state != null) stateDescription = state
        },
        shape = RoundedCornerShape(20.dp),
        color = if (on == true) scheme.primary else scheme.surfaceContainer,
        contentColor = if (on == true) scheme.onPrimary else scheme.onSurface,
    ) {
        val parts = @Composable {
            if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else Icon(painterResource(icon), null)
            Text(name, style = MaterialTheme.typography.labelLarge)
        }
        if (line) Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { parts() }
        else Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp)) { parts() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SimSection(sim: Sim, several: Boolean, wanted: NetMode?, outcome: SwitchResult?, undo: NetMode?, actions: NetworkActions, hold: HoldLine?) {
    var more by rememberSaveable(sim.subId) { mutableStateOf(false) }
    val mode = wanted ?: sim.mode
    Column(Modifier.fillMaxWidth().padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Heading(sim.name)
                val line = ltr(listOfNotNull(sim.label.ifEmpty { null }, sim.dbm?.takeIf { sim.inService }?.let { "$it dBm" }).joinToString("\u00A0· "))
                val slot = stringResource(R.string.sim_number, ltr("${sim.slot + 1}"))
                Quiet(if (line.length > 2) "$slot\u00A0· $line" else "$slot\u00A0· ${stringResource(R.string.q_none)}")
            }
            if (several && sim.usesData) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp)) {
                    Text(
                        stringResource(R.string.uses_data),
                        Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Bars(sim.quality)
        }
        val modes = sim.modes.ifEmpty { NetMode.entries }
        // الخيار المختار يبقى ظاهرًا ولو كان من المجموعة المطوية.
        val shown = modes.filter { it.primary || more || it == mode }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shown.forEach { choice ->
                FilterChip(
                    selected = mode == choice,
                    onClick = { actions.mode(sim, choice) },
                    label = { Text(modeName(choice), Modifier.padding(vertical = 10.dp), style = MaterialTheme.typography.titleSmall) },
                )
            }
            if (!more && modes.any { !it.primary && it != mode }) {
                TextButton(onClick = { more = true }) { Text(stringResource(R.string.more)) }
            }
        }
        // النتيجة والتحذير و«تراجع» تحت الأزرار، وقد يخفيها الشريط السفلي.
        val view = remember { BringIntoViewRequester() }
        LaunchedEffect(wanted, outcome) {
            if (wanted == null && outcome == null) return@LaunchedEffect
            delay(150) // حتى يأخذ السطر الجديد مكانه.
            view.bringIntoView()
        }
        Column(Modifier.bringIntoViewRequester(view), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (mode?.risksCalls == true) Quiet(stringResource(R.string.calls_warning), color = Quality.Fair.color())
            if (wanted != null) {
                Row(
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Quiet(stringResource(R.string.verifying))
                }
            } else {
                // سطر واحد: حال التثبيت أحدث من نتيجة الاختيار، إلا إن فشل الاختيار.
                val live = hold?.takeIf { outcome != SwitchResult.Reverted && outcome != SwitchResult.Stuck }
                val auto = outcome == SwitchResult.Applied && sim.mode == NetMode.Auto
                val line = live?.text(sim.mode) ?: outcome?.let { stringResource(if (auto) R.string.out_auto else it.text) }
                if (line != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        line,
                        Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.titleSmall,
                        color = (live?.quality ?: outcome?.quality ?: Quality.None).color(),
                    )
                    if (live is HoldLine.Off) {
                        TextButton(onClick = { actions.mode(sim, live.mode) }) { Text(stringResource(R.string.hold_resume)) }
                    } else if (outcome != null && undo != null && undo != sim.mode) {
                        TextButton(onClick = { actions.mode(sim, undo) }) { Text(stringResource(R.string.undo)) }
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canMeasure(sim, several)) OutlinedButton(onClick = { actions.speed(sim) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.start_speed)) }
            if (several && !sim.usesData) {
                OutlinedButton(onClick = { actions.dataSim(sim) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.use_for_data)) }
            }
        }
    }
}

@Composable
private fun HoldLine.text(mode: NetMode?): String {
    val fifth = mode?.floor == 5
    val name = ltr(if (fifth) "5G" else "4G")
    return when (this) {
        HoldLine.Now -> stringResource(R.string.hold_now, name)
        is HoldLine.Back -> if (minutes == 0) stringResource(R.string.hold_back_now, name) else pluralStringResource(R.plurals.hold_back, minutes, name, ltr("$minutes"))
        // قفل 5G وحدها يفشل غالبًا لأن الشركة تعتمد على 4G، لا لضعف الإشارة.
        is HoldLine.Retry -> pluralStringResource(if (fifth) R.plurals.hold_retry5 else R.plurals.hold_retry, minutes, name, ltr("$minutes"))
        is HoldLine.Off -> stringResource(R.string.hold_off)
        HoldLine.Kept -> stringResource(R.string.hold_kept)
        HoldLine.Refused -> stringResource(R.string.hold_refused)
    }
}

private val HoldLine.quality: Quality
    get() = when (this) {
        is HoldLine.Back, HoldLine.Kept -> Quality.Good
        HoldLine.Now -> Quality.None
        else -> Quality.Fair
    }

private val SwitchResult.text: Int
    get() = when (this) {
        SwitchResult.Applied -> R.string.out_applied
        SwitchResult.Unverified -> R.string.out_unverified
        SwitchResult.Reverted -> R.string.out_reverted
        SwitchResult.Stuck -> R.string.out_stuck
        SwitchResult.NotChanged -> R.string.out_not_changed
        SwitchResult.Failed -> R.string.msg_failed
    }

private val SwitchResult.quality: Quality
    get() = when (this) {
        SwitchResult.Applied -> Quality.Good
        SwitchResult.Stuck, SwitchResult.Failed -> Quality.Weak
        else -> Quality.Fair
    }

@Composable
fun modeName(mode: NetMode): String = mode.title(LocalContext.current)

/** الاسم نفسه في الشاشة وفي الإشعار. */
fun NetMode.title(context: Context): String = when (this) {
    NetMode.Auto -> context.getString(R.string.mode_auto)
    NetMode.Keep54 -> context.getString(R.string.mode_keep, ltr("5G/4G"))
    NetMode.Keep4 -> context.getString(R.string.mode_keep, ltr("4G"))
    NetMode.Keep53 -> context.getString(R.string.mode_keep, ltr("5G"))
    NetMode.Only5 -> context.getString(R.string.mode_only5)
    NetMode.Only4 -> context.getString(R.string.mode_only, ltr("4G"))
    NetMode.Only3 -> context.getString(R.string.mode_only, ltr("3G"))
    NetMode.Only2 -> context.getString(R.string.mode_only, ltr("2G"))
    NetMode.Fast -> context.getString(R.string.mode_fast)
    NetMode.No5 -> context.getString(R.string.mode_no5)
}
