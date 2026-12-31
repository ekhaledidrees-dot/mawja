package com.khaled.mawja.router

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.khaled.mawja.Fact
import com.khaled.mawja.Format
import com.khaled.mawja.Heading
import com.khaled.mawja.MainButton
import com.khaled.mawja.Quality
import com.khaled.mawja.Quiet
import com.khaled.mawja.R
import com.khaled.mawja.color
import com.khaled.mawja.devices.DeviceType
import com.khaled.mawja.devices.Guess
import com.khaled.mawja.Toggle
import com.khaled.mawja.ltr

class RouterActions(
    val enter: (String, String) -> Unit = { _, _ -> },
    /** null: العنوان الذي يعطيه الواي فاي. */
    val retry: (String?) -> Unit = {},
    val vpn: () -> Unit = {},
    /** ثم كلمة سر الواي فاي الجديدة وكلمة سر الراوتر الجديدة إن كانتا بين الإصلاحات. */
    val fix: (List<Finding>, List<Change>, String?, String?) -> Unit = { _, _, _, _ -> },
    val set: (Change) -> Unit = {},
    val undo: () -> Unit = {},
    /** يقود المستخدم في صفحة راوتر لا نعرف نوعه. */
    val guide: (List<Hint>) -> Unit = {},
    /** كلمة سر جديدة للوحة الراوتر. */
    val gate: (String) -> Unit = {},
    val speed: (Device, Int?) -> Unit = { _, _ -> },
    val byPage: () -> Unit = {},
    val report: () -> Unit = {},
    val family: (Boolean) -> Unit = {},
    val watch: (Boolean) -> Unit = {},
    val channel: (RouterWifi, Int) -> Unit = { _, _ -> },
    val wifiPanel: () -> Unit = {},
    val page: () -> Unit = {},
    /** الشبكة، والاسم الجديد، وكلمة السر الجديدة. */
    val wifi: (RouterWifi, String?, String?) -> Unit = { _, _, _ -> },
    val remembered: () -> Unit = {},
    val limit: (RouterWifi, Int?) -> Unit = { _, _ -> },
    val rename: (Device, String) -> Unit = { _, _ -> },
    val block: (Device, Boolean) -> Unit = { _, _ -> },
    val reserve: (Device) -> Unit = {},
    val reboot: () -> Unit = {},
    val forget: () -> Unit = {},
)

private sealed interface Ask {
    data class Name(val wifi: RouterWifi) : Ask
    data class Password(val wifi: RouterWifi) : Ask
    data class Limit(val wifi: RouterWifi) : Ask
    data object Fix : Ask
    data object Gate : Ask
    data object Reboot : Ask
    data object Forget : Ask
}

@Composable
fun ColumnScope.RouterScreen(state: RouterState, actions: RouterActions, audit: Audit = Audit(), speed: Double? = null) {
    when (state.phase) {
        Phase.Searching, Phase.Entering -> Row(
            Modifier.fillMaxWidth().padding(vertical = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
            Text(stringResource(if (state.phase == Phase.Entering) R.string.router_entering else R.string.router_searching), style = MaterialTheme.typography.titleMedium)
        }
        Phase.NoWifi -> Empty(R.string.router_no_wifi, R.string.open_wifi, actions.wifiPanel)
        Phase.Vpn -> Empty(R.string.router_vpn, R.string.stop_vpn, actions.vpn)
        Phase.NoRouter -> NoAnswer(state, actions)
        Phase.Unknown -> {
            Title(state)
            LoginForm(state, actions)
            People(state, actions)
        }
        Phase.NeedsLogin -> {
            Title(state)
            LoginForm(state, actions)
            People(state, actions)
        }
        Phase.Ready -> Panel(state, actions, audit, speed)
    }
}

@Composable
private fun Empty(text: Int, button: Int, onClick: () -> Unit) {
    Text(stringResource(text), Modifier.padding(vertical = 24.dp), style = MaterialTheme.typography.titleMedium)
    MainButton(stringResource(button), onClick = onClick)
}

/** من على الشبكة. من الراوتر إن دخلناه، وإلا فما وجده الهاتف بنفسه. */
@Composable
private fun People(state: RouterState, actions: RouterActions) {
    var chosen by remember { mutableStateOf<String?>(null) }
    val everyone = state.everyone
    val loading = state.loadingDevices || (state.scanning && everyone.isEmpty())
    if (everyone.isEmpty() && !loading) return
    Row(Modifier.padding(top = 28.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Heading(stringResource(R.string.connected_devices), Modifier.weight(1f))
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else Text(ltr("${everyone.count { it.online && !it.blocked }}"), style = MaterialTheme.typography.titleMedium)
    }
    everyone.sortedWith(compareBy({ it.blocked }, { !it.online }, { -(it.bytes ?: 0) })).forEach { device ->
        key(device.mac) { DeviceRow(device, state, actions) { chosen = device.mac } }
    }
    everyone.firstOrNull { it.mac == chosen }?.let { DeviceAsk(it, state, actions) { chosen = null } }
}

val DeviceType.icon: Int
    get() = when (this) {
        DeviceType.Phone -> R.drawable.ic_smartphone
        DeviceType.Tablet -> R.drawable.ic_tablet
        DeviceType.Computer -> R.drawable.ic_computer
        DeviceType.Tv -> R.drawable.ic_tv
        DeviceType.Streamer -> R.drawable.ic_streamer
        DeviceType.Speaker -> R.drawable.ic_speaker
        DeviceType.Printer -> R.drawable.ic_printer
        DeviceType.Camera -> R.drawable.ic_camera
        DeviceType.Console -> R.drawable.ic_console
        DeviceType.Watch -> R.drawable.ic_watch
        DeviceType.Router -> R.drawable.ic_router
        DeviceType.Smart -> R.drawable.ic_smart
        DeviceType.Unknown -> R.drawable.ic_device
    }

val DeviceType.label: Int
    get() = when (this) {
        DeviceType.Phone -> R.string.type_phone
        DeviceType.Tablet -> R.string.type_tablet
        DeviceType.Computer -> R.string.type_computer
        DeviceType.Tv -> R.string.type_tv
        DeviceType.Streamer -> R.string.type_streamer
        DeviceType.Speaker -> R.string.type_speaker
        DeviceType.Printer -> R.string.type_printer
        DeviceType.Camera -> R.string.type_camera
        DeviceType.Console -> R.string.type_console
        DeviceType.Watch -> R.string.type_watch
        DeviceType.Router -> R.string.type_router
        DeviceType.Smart -> R.string.type_smart
        DeviceType.Unknown -> R.string.type_unknown
    }

/** «هاتف Samsung»، أو «على الأغلب هاتف» حين لا يؤكده إلا دليل واحد ضعيف. */
@Composable
internal fun kindOf(guess: Guess): String {
    val type = stringResource(guess.type.label)
    val made = listOfNotNull(guess.maker, guess.model?.takeIf { it != guess.maker }).joinToString(" ")
    return when {
        guess.type == DeviceType.Unknown -> if (made.isEmpty()) type else stringResource(R.string.type_made, ltr(made))
        !guess.sure -> stringResource(R.string.type_maybe, type) + if (made.isEmpty()) "" else " " + ltr(made)
        else -> if (made.isEmpty()) type else type + " " + ltr(made)
    }
}

/** ما وُجد أولًا، والسليم مطوي خلف عدده. */
@Composable
fun AuditList(audit: Audit, fix: (Finding) -> (() -> Unit)? = { null }) {
    var all by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.padding(top = 24.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Heading(stringResource(R.string.inspect), Modifier.weight(1f))
        Quiet(pluralStringResource(R.plurals.inspect_count, audit.size, ltr("${audit.size}")))
    }
    audit.findings.forEach { found ->
        val action = fix(found)
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_alert), null, Modifier.size(22.dp), tint = Quality.Fair.color())
            Text(stringResource(found.kind.text, ltr(found.value.orEmpty())), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            if (action != null) TextButton(action) { Text(stringResource(R.string.change)) }
        }
    }
    if (audit.fine.isNotEmpty()) {
        TextButton({ all = !all }, Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (all) R.string.inspect_hide else R.string.inspect_show, ltr("${audit.fine.size}")))
        }
        if (all) audit.fine.forEach { kind ->
            Row(Modifier.heightIn(min = 40.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(22.dp), tint = Quality.Good.color())
                Text(stringResource(kind.fine), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** العنوان ظاهر وقابل للتغيير: قد يكون الراوتر الأصلي خلف راوتر ثانٍ. */
@Composable
private fun NoAnswer(state: RouterState, actions: RouterActions) {
    var address by rememberSaveable(state.address) { mutableStateOf(state.address.orEmpty()) }
    Text(stringResource(R.string.router_none), Modifier.padding(vertical = 24.dp), style = MaterialTheme.typography.titleMedium)
    LatinField(address, { address = it.trim() }, stringResource(R.string.router_address))
    MainButton(stringResource(R.string.retry), Modifier.padding(top = 20.dp), enabled = Web.isHome(address)) { actions.retry(address) }
    ReportButton(actions)
}

@Composable
private fun ReportButton(actions: RouterActions) =
    TextButton(actions.report, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.report)) }

@Composable
private fun Title(state: RouterState) {
    Text(state.model?.let { ltr(it) } ?: stringResource(R.string.router), style = MaterialTheme.typography.headlineSmall)
}

@Composable
private fun LoginForm(state: RouterState, actions: RouterActions) {
    var user by rememberSaveable(state.address) { mutableStateOf(state.user) }
    var password by remember(state.address) { mutableStateOf("") } // لا تُحفظ في حالة الشاشة: أندرويد يكتبها على القرص.
    if (state.remembered) {
        MainButton(stringResource(R.string.router_enter_saved), Modifier.padding(top = 20.dp, bottom = 12.dp), onClick = actions.remembered)
    }
    Quiet(stringResource(R.string.router_login_where), Modifier.padding(top = 4.dp, bottom = 16.dp))
    LatinField(user, { user = it }, stringResource(R.string.user_name))
    SecretField(password, { password = it }, stringResource(R.string.router_password), Modifier.padding(top = 12.dp)) { if (password.isNotEmpty()) actions.enter(user.trim(), password) }
    when (val refused = state.refused) {
        is Login.Wrong -> Problem(
            stringResource(R.string.router_wrong) + refused.left?.let { " " + pluralStringResource(R.plurals.router_left, it, ltr("$it")) }.orEmpty(),
        )
        is Login.Locked -> Problem(
            refused.seconds?.let { stringResource(R.string.router_locked_for, ltr("${(it + 59) / 60}")) } ?: stringResource(R.string.router_locked),
        )
        Login.Busy -> Problem(stringResource(R.string.router_busy))
        Login.Failed -> Problem(stringResource(R.string.router_failed))
        else -> Unit
    }
    // النوع قد يختلف قليلًا عمّا نعرف، فرفضه لنا ليس دليلًا أن كلمة السر خاطئة. صفحته هي الحكم.
    if (state.refused is Login.Wrong) {
        OutlinedButton(actions.byPage, Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp)) { Text(stringResource(R.string.router_by_page)) }
    }
    MainButton(stringResource(R.string.router_enter), Modifier.padding(top = 20.dp), enabled = password.isNotEmpty()) { actions.enter(user.trim(), password) }
    TextButton(actions.page, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.router_page)) }
    if (state.refused != null) ReportButton(actions)
}

@Composable
private fun Problem(text: String) = Text(text, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ColumnScope.Panel(state: RouterState, actions: RouterActions, audit: Audit, speed: Double?) {
    var ask by remember { mutableStateOf<Ask?>(null) }
    var network by rememberSaveable { mutableStateOf(false) }
    Title(state)
    if (state.readOnly) Quiet(stringResource(R.string.router_read_only), Modifier.padding(top = 4.dp))
    if (state.busy || state.fixing) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 16.dp))
        Quiet(stringResource(if (state.fixing) R.string.router_fixing else R.string.router_changing), Modifier.padding(top = 8.dp))
    }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        listOf(R.string.router_tune, R.string.router_network).forEachIndexed { index, name ->
            SegmentedButton(network == (index == 1), { network = index == 1 }, SegmentedButtonDefaults.itemShape(index, 2), Modifier.heightIn(min = 48.dp)) { Text(stringResource(name)) }
        }
    }
    if (network) NetworkPart(state, actions) { ask = it } else TunePart(state, actions, audit, speed) { ask = it }
    Dialogs(ask, state, actions, audit) { ask = null }
}

/** ما يُفحص ويُصلح. */
@Composable
private fun TunePart(state: RouterState, actions: RouterActions, audit: Audit, speed: Double?, onAsk: (Ask) -> Unit) {
    val idle = !state.busy && !state.fixing
    val fixes = audit.findings.filter { fixable(it, state.skills, state.parts) }
    val tips = tips(state)
    state.line?.let {
        LineFacts(it)
        RaiseCard(it, speed)
    }
    Compared(state, actions.undo)
    if (state.wifi.isNotEmpty() && !state.loadingDevices) AuditList(audit) { found ->
        when {
            !idle -> null
            found.kind == Kind.FactoryLogin && Skill.Login in state.skills -> ({ onAsk(Ask.Gate) })
            fixable(found, state.skills, state.parts) -> null
            found.kind == Kind.Full && Skill.Limit in state.skills -> ({ onAsk(Ask.Limit(found.wifi!!)) })
            found.kind in BY_HAND -> actions.page
            else -> null
        }
    }
    SettingsList(tips, state.wifi, idle, actions.set) { tip -> hints(state, emptyList(), listOf(tip)).takeIf { it.isNotEmpty() }?.let(actions.guide) ?: actions.page() }
    val hints = hints(state, audit.findings, tips)
    if (hints.isNotEmpty()) {
        MainButton(stringResource(R.string.guide_start), Modifier.padding(vertical = 12.dp), enabled = idle) { actions.guide(hints) }
    }
    if (fixes.isNotEmpty() || tips.any { it.change != null }) {
        MainButton(stringResource(R.string.fix_all), Modifier.padding(vertical = 12.dp), enabled = idle) { onAsk(Ask.Fix) }
    }
}

internal fun tips(state: RouterState) = Advice.of(state.settings, state.line, state.mtu, state.devices.count { it.online }, state.devices.any { it.cap != null })

/** الاسم وكلمة السر والمتصلون وما يخص الراوتر نفسه. */
@Composable
private fun NetworkPart(state: RouterState, actions: RouterActions, onAsk: (Ask) -> Unit) {
    if (state.family != null) {
        Toggle(stringResource(R.string.family), stringResource(R.string.family_note), state.family, !state.busy, big = true, onChange = actions.family)
    }
    Toggle(stringResource(R.string.router_watch), null, state.watch, true, big = true, onChange = actions.watch)
    if (state.wifi.isNotEmpty() && Skill.Name in state.skills) {
        state.wifi.forEach { wifi ->
            key(wifi.id) {
                Column(Modifier.padding(top = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Heading(wifi.ssid, Modifier.weight(1f))
                        Quiet(ltr(if (wifi.fiveGhz) "5 GHz" else "2.4 GHz"))
                    }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ onAsk(Ask.Password(wifi)) }, Modifier.weight(1f).heightIn(min = 52.dp), enabled = !state.busy) {
                            Text(stringResource(R.string.wifi_password))
                        }
                        OutlinedButton({ onAsk(Ask.Name(wifi)) }, Modifier.weight(1f).heightIn(min = 52.dp), enabled = !state.busy) {
                            Text(stringResource(R.string.change_name))
                        }
                    }
                    if (Skill.Limit in state.skills) {
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !state.busy, role = Role.Button) { onAsk(Ask.Limit(wifi)) }.heightIn(min = 52.dp).padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.client_limit), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text(wifi.limit?.takeIf { it < 32 }?.let { ltr("$it") } ?: stringResource(R.string.no_limit), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
    }

    People(state, actions)

    HorizontalDivider(Modifier.padding(vertical = 20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
    if (Skill.Reboot in state.skills) {
        OutlinedButton({ onAsk(Ask.Reboot) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !state.busy) { Text(stringResource(R.string.router_reboot)) }
    }
    if (Skill.Login in state.skills) {
        OutlinedButton({ onAsk(Ask.Gate) }, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp), enabled = !state.busy) { Text(stringResource(R.string.gate_change)) }
    }
    TextButton(actions.page, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.router_page)) }
    ReportButton(actions)
    TextButton({ onAsk(Ask.Forget) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.router_forget)) }

}

@Composable
private fun Dialogs(ask: Ask?, state: RouterState, actions: RouterActions, audit: Audit, onClose: () -> Unit) {
    when (val now = ask) {
        null -> Unit
        is Ask.Name -> TextAsk(stringResource(R.string.change_name), stringResource(R.string.wifi_name), now.wifi.ssid, { it.isNotBlank() && it.toByteArray().size <= 32 && it != now.wifi.ssid }, onClose) {
            actions.wifi(now.wifi, it, null)
        }
        is Ask.Password -> PasswordAsk(now.wifi, onClose) { actions.wifi(now.wifi, null, it) }
        is Ask.Limit -> LimitAsk(now.wifi, state.devices.count { it.online && !it.blocked }, onClose) { actions.limit(now.wifi, it) }
        Ask.Gate -> GateAsk(onClose, actions.gate)
        Ask.Fix -> {
            val fixes = audit.findings.filter { fixable(it, state.skills, state.parts) }
            val changes = tips(state).filter { it.change != null }
            FixAsk(fixes, changes, state.wifi, onClose) { key, gate -> actions.fix(fixes, changes.mapNotNull { it.change }, key, gate) }
        }
        Ask.Reboot -> Confirm(R.string.router_reboot, R.string.router_reboot_ask, R.string.router_reboot_yes, onClose, actions.reboot)
        Ask.Forget -> Confirm(R.string.router_forget, R.string.router_forget_ask, R.string.router_forget_yes, onClose, actions.forget)
    }
}

@Composable
private fun LineFacts(line: Line) {
    val quality = when {
        !line.up -> Quality.VeryWeak
        line.downMargin == null -> Quality.Good
        line.downMargin < 6 -> Quality.Weak
        line.downMargin < 10 -> Quality.Fair
        else -> Quality.Good
    }
    Text(
        stringResource(
            when {
                !line.up -> R.string.line_down
                quality == Quality.Weak -> R.string.line_noisy
                quality == Quality.Fair -> R.string.line_fair
                else -> R.string.line_good
            },
        ),
        Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium, color = quality.color(),
    )
    if (line.up && line.downRate != null) {
        Fact(stringResource(R.string.line_speed), ltr("${Format.mbps(line.downRate / 1000.0)} / ${Format.mbps((line.upRate ?: 0) / 1000.0)} Mbps"))
    }
    if (line.up && line.modulation != null) Fact(stringResource(R.string.line_mode), ltr(when (line.modulation) { Modulation.Adsl2Plus -> "ADSL2+"; Modulation.Adsl2 -> "ADSL2"; Modulation.GDmt -> "G.DMT"; Modulation.Auto -> "ADSL" }))
}

/** ما يُغيَّر من صفحة الراوتر حين لا يستطيع التطبيق. */
private val BY_HAND = setOf(Kind.Open, Kind.EasyKey, Kind.WeakCipher, Kind.FactoryLogin, Kind.Remote, Kind.Wps, Kind.Crowded, Kind.Wide, Kind.Legacy, Kind.Hidden, Kind.Full)

/** ما سيتغيّر بالضبط، قبل أن يتغيّر. */
@Composable
private fun FixAsk(fixes: List<Finding>, changes: List<Tip>, wifi: List<RouterWifi>, onClose: () -> Unit, onFix: (String?, String?) -> Unit) {
    val newKey = fixes.any { it.kind == Kind.EasyKey || it.kind == Kind.Open }
    val newGate = fixes.any { it.kind == Kind.FactoryLogin }
    var key by remember { mutableStateOf(Inspect.freshKey()) }
    var gate by remember { mutableStateOf(Inspect.freshGate()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.fix_all)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { FixPlan(fixes, key, changes, wifi, gate, { gate = it }) { key = it } } },
        confirmButton = {
            TextButton({ onFix(key.takeIf { newKey }, gate.takeIf { newGate }); onClose() }, enabled = (!newKey || validKey(key)) && (!newGate || validGate(gate))) { Text(stringResource(R.string.fix)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun FixPlan(fixes: List<Finding>, key: String, changes: List<Tip> = emptyList(), wifi: List<RouterWifi> = emptyList(), gate: String = "", onGate: (String) -> Unit = {}, onKey: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val lines = fixes.mapNotNull { found ->
            when (found.kind) {
                Kind.Crowded -> stringResource(R.string.fix_channel, ltr(found.value.orEmpty()))
                Kind.Wide -> stringResource(R.string.fix_width)
                Kind.WeakCipher -> stringResource(R.string.fix_cipher)
                Kind.Legacy -> stringResource(R.string.fix_modern)
                Kind.Hidden -> stringResource(R.string.fix_show)
                Kind.Wps -> stringResource(R.string.fix_wps)
                Kind.Stable -> stringResource(R.string.fix_stable)
                Kind.Faster -> stringResource(R.string.fix_faster)
                else -> null
            }
        }.distinct() + changes.map { tip -> title(tip.setting, wifi) + ": " + shown(tip.setting.knob, tip.better!!) }
        lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                Text(line)
            }
        }
        if (lines.isNotEmpty()) Quiet(stringResource(if (fixes.any { it.kind == Kind.Stable || it.kind == Kind.Faster } || changes.any { it.setting.knob in Advice.RISKY }) R.string.fix_time_line else R.string.fix_time))
        if (fixes.any { it.kind == Kind.FactoryLogin }) {
            LatinField(gate, onGate, stringResource(R.string.gate_new), help = stringResource(if (validGate(gate)) R.string.gate_note else R.string.gate_rule))
        }
        if (fixes.any { it.kind == Kind.EasyKey || it.kind == Kind.Open }) {
            LatinField(key, onKey, stringResource(R.string.new_password), help = stringResource(if (validKey(key)) R.string.fix_key_note else R.string.password_rule))
        }
    }
}

/** ما تقبله صفحات الراوترات كلها: أحرف وأرقام لاتينية بلا رموز. */
internal fun validGate(text: String) = text.length in 8..15 && text.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }

@Composable
private fun GateAsk(onClose: () -> Unit, onSave: (String) -> Unit) {
    var gate by remember { mutableStateOf(Inspect.freshGate()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.gate_change)) },
        text = { LatinField(gate, { gate = it }, stringResource(R.string.gate_new), help = stringResource(if (validGate(gate)) R.string.gate_note else R.string.gate_rule)) },
        confirmButton = { TextButton({ onSave(gate); onClose() }, enabled = validGate(gate)) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** لا يُعرض المنع إلا حين نعرف أي سطر هو هذا الهاتف: منعه يقطع التطبيق عن الراوتر ولا يبقى طريق للتراجع. */
internal fun canBlock(device: Device, state: RouterState) =
    Skill.Block in state.skills && device.ip != state.myIp && (device.blocked || state.devices.any { it.ip != null && it.ip == state.myIp })

@Composable
private fun DeviceRow(device: Device, state: RouterState, actions: RouterActions, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            val guess = state.guessOf(device)
            val gateway = device.ip != null && device.ip == state.address
            Icon(painterResource((if (gateway) DeviceType.Router else guess?.type ?: DeviceType.Unknown).icon), null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column {
                Text(
                    if (device.ip != null && device.ip == state.myIp) stringResource(R.string.this_phone) else state.nameOf(device) ?: if (gateway) stringResource(R.string.router) else guess?.let { kindOf(it) } ?: stringResource(R.string.unnamed_device),
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                    color = if (device.online) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    device.blocked -> Quiet(stringResource(R.string.device_blocked), color = Quality.Weak.color())
                    device.bytes != null -> Quiet(listOfNotNull(guess?.takeIf { it.type != DeviceType.Unknown && state.nameOf(device) != null }?.let { kindOf(it) }, Format.bytes(device.bytes)).joinToString(" · "))
                    !device.online -> Quiet(stringResource(R.string.device_off))
                    guess != null && state.nameOf(device) != null && (guess.type != DeviceType.Unknown || guess.maker != null) -> Quiet(kindOf(guess))
                    else -> Quiet(ltr(device.ip ?: device.mac))
                }
            }
        }
        if (canBlock(device, state)) {
            TextButton({ actions.block(device, !device.blocked) }, enabled = !state.busy) { Text(stringResource(if (device.blocked) R.string.allow_short else R.string.block_short)) }
        }
    }
}

@Composable
private fun DeviceAsk(device: Device, state: RouterState, actions: RouterActions, onClose: () -> Unit) {
    var name by remember { mutableStateOf(state.nameOf(device).orEmpty()) }
    val mine = device.ip != null && device.ip == state.myIp
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (mine) stringResource(R.string.this_phone) else state.nameOf(device) ?: stringResource(R.string.unnamed_device)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(30).replace("=", "") }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.device_name)) }, singleLine = true)
                DeviceOptions(device, state, actions, onClose)
            }
        },
        confirmButton = { TextButton({ if (name != state.nameOf(device).orEmpty()) actions.rename(device, name); onClose() }) { Text(stringResource(R.string.save_name)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.DeviceOptions(device: Device, state: RouterState, actions: RouterActions, onClose: () -> Unit) {
    state.guessOf(device)?.let { guess ->
        Fact(stringResource(R.string.device_kind), kindOf(guess))
        if (guess.private) Quiet(stringResource(R.string.device_private))
    }
    if (device.ip != null) Fact(stringResource(R.string.ip), ltr(device.ip))
    Quiet(ltr(device.mac))
    if (canBlock(device, state)) {
        OutlinedButton({ actions.block(device, !device.blocked); onClose() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.busy) {
            Text(stringResource(if (device.blocked) R.string.device_allow else R.string.device_block))
        }
    }
    if (Skill.Speed in state.skills && device.ip != null) {
        Quiet(stringResource(R.string.speed_cap), Modifier.padding(top = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(null, 512, 1_000, 2_000, 4_000) + device.cap).distinct().sortedBy { it ?: Int.MAX_VALUE }.forEach { cap ->
                FilterChip(
                    device.cap == cap, { actions.speed(device, cap); onClose() }, enabled = !state.busy,
                    label = { Text(if (cap == null) stringResource(R.string.no_limit) else ltr(if (cap < 1_000) "$cap Kbps" else "${Format.mbps(cap / 1000.0)} Mbps")) },
                )
            }
        }
    }
    if (Skill.Reserve in state.skills && device.ip != null) {
        OutlinedButton({ actions.reserve(device); onClose() }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.busy) {
            Text(stringResource(R.string.device_reserve))
        }
    }
}

@Composable
private fun TextAsk(title: String, label: String, start: String, valid: (String) -> Boolean, onClose: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, supportingText = { Text(stringResource(R.string.wifi_drops)) }) },
        confirmButton = { TextButton({ onSave(text.trim()); onClose() }, enabled = valid(text.trim())) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** أحرف لاتينية بين 8 و63: ما يقبله كل راوتر وكل هاتف. */
fun validKey(text: String) = text.length in 8..63 && text.all { it.code in 0x20..0x7E }

@Composable
private fun PasswordAsk(wifi: RouterWifi, onClose: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.wifi_password)) },
        text = {
            Column {
                if (wifi.password != null) Fact(stringResource(R.string.current_password), ltr(wifi.password))
                LatinField(text, { text = it }, stringResource(R.string.new_password), help = stringResource(if (text.isEmpty() || validKey(text)) R.string.wifi_drops else R.string.password_rule))
            }
        },
        confirmButton = { TextButton({ onSave(text); onClose() }, enabled = validKey(text)) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun LimitAsk(wifi: RouterWifi, online: Int, onClose: () -> Unit, onSave: (Int?) -> Unit) {
    // أقل من المتصلين الآن يفصل أحدهم عشوائيًا.
    val least = online.coerceIn(1, 32)
    var count by remember { mutableIntStateOf((wifi.limit ?: 10).coerceIn(least, 32)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.client_limit)) },
        text = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton({ count = (count + 1).coerceAtMost(32) }, Modifier.size(56.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("+") }
                Text(ltr("$count"), Modifier.padding(horizontal = 32.dp), style = MaterialTheme.typography.headlineLarge)
                OutlinedButton({ count = (count - 1).coerceAtLeast(least) }, Modifier.size(56.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("−") }
            }
        },
        confirmButton = { TextButton({ onSave(count); onClose() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton({ onSave(null); onClose() }) { Text(stringResource(R.string.no_limit)) } },
    )
}

@Composable
private fun Confirm(title: Int, text: Int?, yes: Int, onClose: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(title)) },
        text = text?.let { { Text(stringResource(it)) } },
        confirmButton = { TextButton({ onYes(); onClose() }) { Text(stringResource(yes)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun LatinField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, help: String? = null) = OutlinedTextField(
    value, { onChange(latinDigits(it)) }, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
    supportingText = help?.let { { Text(it) } },
)

/** ‏١٢٣٤ من لوحة عربية تصل إلى الراوتر رموزًا أخرى فيرفضها. */
internal fun latinDigits(text: String) = text.map { c -> if (c in '\u0660'..'\u0669') '0' + (c - '\u0660') else if (c in '\u06F0'..'\u06F9') '0' + (c - '\u06F0') else c }.joinToString("")

@Composable
fun SecretField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value, { onChange(latinDigits(it)) }, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (onDone != null) ImeAction.Go else ImeAction.Default),
        keyboardActions = KeyboardActions(onGo = { onDone?.invoke() }),
        // الأحرف مخفية، فلا يرى المستخدم أن لوحة المفاتيح عربية.
        supportingText = if (value.any { it in '\u0621'..'\u064A' }) ({ Text(stringResource(R.string.arabic_keys)) }) else null,
        trailingIcon = {
            IconButton({ shown = !shown }) {
                Icon(painterResource(if (shown) R.drawable.ic_eye_off else R.drawable.ic_eye), stringResource(if (shown) R.string.hide_password else R.string.show_password))
            }
        },
    )
}
