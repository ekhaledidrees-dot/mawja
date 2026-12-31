package com.khaled.mawja.router

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.khaled.mawja.Fact
import com.khaled.mawja.Format
import com.khaled.mawja.Heading
import com.khaled.mawja.Quality
import com.khaled.mawja.Quiet
import com.khaled.mawja.R
import com.khaled.mawja.color
import com.khaled.mawja.ltr

private fun mega(kilobits: Int) = ltr("${Format.mbps(kilobits / 1000.0)} Mbps")

/** «هل يمكن رفع السرعة؟»: الآن، وما يحتمله الخط، والديسيبل الحالي والمطلوب، ثم ما العمل. */
@Composable
internal fun RaiseCard(line: Line, speed: Double?) {
    if (!line.up) return
    val ceiling = Raising.of(line, speed)
    Surface(Modifier.fillMaxWidth().padding(top = 16.dp), color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Heading(stringResource(R.string.raise))
            if (ceiling != null) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Quiet(stringResource(R.string.raise_now))
                        Text(mega(ceiling.now), style = MaterialTheme.typography.headlineSmall)
                    }
                    Column(Modifier.weight(1f)) {
                        Quiet(stringResource(if (ceiling.measured) R.string.raise_reach else R.string.raise_guess))
                        Text(mega(ceiling.reach), style = MaterialTheme.typography.headlineSmall, color = if (ceiling.room) Quality.Good.color() else MaterialTheme.colorScheme.onSurface)
                    }
                }
                LinearProgressIndicator(
                    progress = { ceiling.now.toFloat() / ceiling.reach }, modifier = Modifier.fillMaxWidth(),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh, drawStopIndicator = {},
                )
            }
            line.downMargin?.let { Decibel(stringResource(R.string.line_margin), it, stringResource(R.string.db_above, ltr("${Raising.CALM.toInt()}")), if (it < Raising.MARGIN) Quality.Weak else if (it < Raising.CALM) Quality.Fair else Quality.Good) }
            line.downLoss?.let { Decibel(stringResource(R.string.line_loss), it, stringResource(R.string.db_below, ltr("${Raising.LOSS.toInt()}")), if (it > Raising.LOSS) Quality.Weak else if (it > 35) Quality.Fair else Quality.Good) }
            ceiling?.todo?.forEach { step ->
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(painterResource(if (step == Raise.Best) R.drawable.ic_check else R.drawable.ic_swap_vert), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(step.text, mega(ceiling.reach)), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** القيمة الآن وبجانبها المطلوب. */
@Composable
private fun Decibel(name: String, now: Double, wanted: String, quality: Quality) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Quiet(wanted)
        }
        Text(ltr("${Format.mbps(now)} dB"), style = MaterialTheme.typography.titleMedium, color = quality.color())
    }
}

private val Raise.text: Int
    get() = when (this) {
        Raise.AskPlan -> R.string.raise_plan
        Raise.Clean -> R.string.raise_clean
        Raise.FastMode -> R.string.raise_mode
        Raise.Wifi -> R.string.raise_wifi
        Raise.Long -> R.string.raise_long
        Raise.Best -> R.string.raise_best
    }

/** كل إعداد قرأناه وقيمته، وما يحتاج تغييرًا أولًا وبجانبه الأفضل. */
@Composable
internal fun SettingsList(tips: List<Tip>, wifi: List<RouterWifi>, enabled: Boolean, onSet: (Change) -> Unit, byHand: (Tip) -> Unit) {
    if (tips.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    val (better, fine) = tips.partition { it.better != null }
    Row(Modifier.padding(top = 24.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Heading(stringResource(R.string.settings_all), Modifier.weight(1f))
        Quiet(ltr("${tips.size}"))
    }
    if (better.isEmpty()) Quiet(stringResource(R.string.settings_fine))
    better.forEach { tip ->
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(painterResource(R.drawable.ic_alert), null, Modifier.size(22.dp), tint = Quality.Fair.color())
            Column(Modifier.weight(1f)) {
                Text(title(tip.setting, wifi), style = MaterialTheme.typography.bodyLarge)
                Quiet(stringResource(R.string.setting_better, shown(tip.setting.knob, tip.setting.value), shown(tip.setting.knob, tip.better!!)))
            }
            val change = tip.change
            if (change != null) TextButton({ onSet(change) }, enabled = enabled) { Text(stringResource(R.string.setting_apply)) }
            else TextButton({ byHand(tip) }, enabled = enabled) { Text(stringResource(R.string.change)) }
        }
    }
    if (fine.isNotEmpty()) {
        TextButton({ all = !all }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(if (all) R.string.inspect_hide else R.string.inspect_show, ltr("${fine.size}"))) }
        if (all) fine.forEach { Fact(title(it.setting, wifi), shown(it.setting.knob, it.setting.value)) }
    }
}

/** اسم الشبكة مع الإعداد حين يكون في الراوتر أكثر من شبكة. */
@Composable
internal fun title(setting: Setting, wifi: List<RouterWifi>): String {
    val name = stringResource(setting.knob.label)
    val network = wifi.firstOrNull { it.id == setting.wifi }?.takeIf { wifi.size > 1 } ?: return name
    return "$name · " + ltr(if (network.fiveGhz) "5 GHz" else "2.4 GHz")
}

@Composable
internal fun shown(knob: Knob, value: String): String = when {
    value == "on" -> stringResource(R.string.on)
    value == "off" -> stringResource(if (knob == Knob.Cap) R.string.no_limit else R.string.off)
    knob == Knob.Power -> ltr("$value%")
    knob == Knob.Beacon -> ltr("$value ms")
    knob == Knob.Cap -> value.toIntOrNull()?.let(::mega) ?: ltr(value)
    knob == Knob.Dial -> stringResource(when (value) { "always" -> R.string.dial_always; "demand" -> R.string.dial_demand; else -> R.string.dial_manual })
    knob == Knob.Lease || knob == Knob.Uptime -> value.toLongOrNull()?.let { long(it) } ?: ltr(value)
    else -> ltr(value)
}

@Composable
private fun long(seconds: Long): String = when {
    seconds >= 172_800 -> stringResource(R.string.days, ltr("${seconds / 86_400}"))
    seconds >= 3_600 -> stringResource(R.string.hours, ltr("${seconds / 3_600}"))
    else -> stringResource(R.string.minutes, ltr("${seconds / 60}"))
}

/** اسم الإعداد وقيمته كما نقولها للمستخدم وهو في صفحة الراوتر. */
@Composable
internal fun told(hint: Hint): String = when (val what = hint.spot.what) {
    is Knob -> stringResource(what.label) + ": " + shown(what, hint.value)
    Extra.Channel -> stringResource(R.string.fix_channel, ltr(hint.value))
    Extra.Width -> stringResource(R.string.fix_width)
    Extra.Cipher -> stringResource(R.string.fix_cipher)
    Extra.Mode -> stringResource(R.string.fix_modern)
    Extra.Hidden -> stringResource(R.string.fix_show)
    Extra.Wps -> stringResource(R.string.fix_wps)
    else -> stringResource(if (hint.value == Modulation.GDmt.name) R.string.fix_stable else R.string.fix_faster)
}

internal val Knob.label: Int
    get() = when (this) {
        Knob.Power -> R.string.knob_power
        Knob.Wmm -> R.string.knob_wmm
        Knob.ShortGi -> R.string.knob_gi
        Knob.Beacon -> R.string.knob_beacon
        Knob.Rts -> R.string.knob_rts
        Knob.Fragment -> R.string.knob_fragment
        Knob.Dtim -> R.string.knob_dtim
        Knob.Isolation -> R.string.knob_isolation
        Knob.Mtu -> R.string.knob_mtu
        Knob.Dial -> R.string.knob_dial
        Knob.Cap -> R.string.knob_cap
        Knob.Qos -> R.string.knob_qos
        Knob.Bitswap -> R.string.knob_bitswap
        Knob.Sra -> R.string.knob_sra
        Knob.Pool -> R.string.knob_pool
        Knob.Lease -> R.string.knob_lease
        Knob.Upnp -> R.string.knob_upnp
        Knob.Firewall -> R.string.knob_firewall
        Knob.Dmz -> R.string.knob_dmz
        Knob.Ping -> R.string.knob_ping
        Knob.Uptime -> R.string.knob_uptime
        Knob.Statistics -> R.string.knob_statistics
    }

/** القياس قبل الإصلاح وبعده، ومعه زر الإرجاع. */
@Composable
internal fun Compared(state: RouterState, onUndo: () -> Unit) {
    val before = state.before
    val after = state.after
    if (before != null && after != null && !state.fixing) {
        Surface(Modifier.fillMaxWidth().padding(top = 16.dp), color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Heading(stringResource(R.string.compared))
                if (before.mbps != null && after.mbps != null) Fact(stringResource(R.string.compared_speed), ltr("${Format.mbps(before.mbps)} → ${Format.mbps(after.mbps)} Mbps"))
                if (before.ms != null && after.ms != null) Fact(stringResource(R.string.latency), ltr("${before.ms} → ${after.ms} ms"))
                if (before.loss > 0 || after.loss > 0) Fact(stringResource(R.string.compared_loss), ltr("${before.loss}% → ${after.loss}%"))
            }
        }
    }
    if (state.canUndo) TextButton(onUndo, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp), enabled = !state.busy && !state.fixing) { Text(stringResource(R.string.undo_all)) }
}
