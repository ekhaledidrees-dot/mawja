package com.khaled.mawja.house

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.khaled.mawja.Format
import com.khaled.mawja.Heading
import com.khaled.mawja.MainButton
import com.khaled.mawja.PlanRules
import com.khaled.mawja.Quality
import com.khaled.mawja.Quiet
import com.khaled.mawja.R
import com.khaled.mawja.Toggle
import com.khaled.mawja.color
import com.khaled.mawja.ltr
import com.khaled.mawja.router.Phase
import com.khaled.mawja.router.RouterState
import com.khaled.mawja.router.Skill
import com.khaled.mawja.router.icon
import com.khaled.mawja.router.kindOf
import java.time.LocalDate
import java.time.LocalTime

class HouseActions(
    val router: () -> Unit = {},
    val save: (Person) -> Unit = {},
    val remove: (Person) -> Unit = {},
    /** الباقة، ويوم التجدد، وما استُهلك منها. */
    val plan: (Long, Int, Long) -> Unit = { _, _, _ -> },
    /** راوتر جديد في البيت: نبدأ العدّ منه. */
    val adopt: () -> Unit = {},
    val phones: () -> Unit = {},
)

/** جهاز في قائمة البيت: من الراوتر، أو هاتف يشارك عدّاده. */
private data class Item(val key: String, val name: String, val icon: Int, val month: Long, val today: Long, val online: Boolean)

@Composable
fun ColumnScope.HouseScreen(house: House, state: RouterState, routerKey: String, actions: HouseActions, today: LocalDate = LocalDate.now(), minute: Int = LocalTime.now().let { it.hour * 60 + it.minute }) {
    var editing by remember { mutableStateOf<Person?>(null) }
    var plan by remember { mutableStateOf(false) }
    val ready = state.phase == Phase.Ready && !state.readOnly
    val start = Rules.start(Every.Month, today, house.renews)
    val items = items(house, state, start, today)
    val counted = house.tracks.isNotEmpty()
    // القطع يحتاج راوترًا دخلناه ويقبل المنع.
    val canCut = if (ready) Skill.Block in state.skills else house.router.isNotEmpty()

    if (ready && house.router.isNotEmpty() && house.router != routerKey) {
        Notice(stringResource(R.string.house_other), stringResource(R.string.house_adopt), actions.adopt)
    } else if (!ready && house.linked.isEmpty()) {
        Notice(stringResource(R.string.house_enter), stringResource(R.string.house_login), actions.router)
    }

    PlanCard(house, start, today) { plan = true }

    Row(Modifier.padding(top = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Heading(stringResource(R.string.house_people), Modifier.weight(1f))
        TextButton({ editing = Person("", "") }) { Text(stringResource(R.string.house_add)) }
    }
    house.people.forEach { person -> key(person.id) { PersonRow(house, person, today, minute, canCut, actions) { editing = person } } }

    val free = items.filter { house.owner(it.key) == null }
    if (free.isNotEmpty()) {
        Heading(stringResource(if (house.people.isEmpty()) R.string.house_devices else R.string.house_free), Modifier.padding(top = 24.dp, bottom = 4.dp))
        free.forEach { item ->
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { editing = Person("", item.name.takeIf { house.people.none { person -> person.name == it } }.orEmpty(), setOf(item.key)) }.heightIn(min = 60.dp).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(item.icon), null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(item.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                if (counted) Quiet(Format.quota(item.month))
            }
        }
    }
    // راوتر لا يعدّ كل جهاز: عدّاد كل هاتف من الهاتف نفسه.
    if (ready && state.devices.isNotEmpty() && state.devices.none { it.bytes != null }) {
        Quiet(stringResource(R.string.house_no_counter), Modifier.padding(top = 20.dp))
    }
    OutlinedButton(actions.phones, Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp)) { Text(stringResource(R.string.house_phones)) }
    if (house.at > 0) Quiet(stringResource(R.string.house_round), Modifier.padding(top = 12.dp))

    if (plan) PlanAsk(house, start, { plan = false }, actions.plan)
    editing?.let { person ->
        PersonAsk(
            person, items.filter { house.owner(it.key).let { owner -> owner == null || owner.id == person.id } }, canCut = canCut,
            start = Rules.start(person.every, today, house.renews), onClose = { editing = null }, onSave = actions.save, onRemove = actions.remove,
        )
    }
}

@Composable
private fun items(house: House, state: RouterState, start: Long, today: LocalDate): List<Item> {
    fun used(key: String) = house.used(key, start) to house.used(key, today.toEpochDay())
    val seen = state.everyone.filter { it.ip == null || (it.ip != state.address) }.map { device ->
        val key = house.key(device.mac)
        val (month, day) = used(key)
        val guess = state.guessOf(device)
        val mine = device.ip != null && device.ip == state.myIp
        Item(key, if (mine) stringResource(R.string.this_phone) else state.nameOf(device) ?: house.names[key] ?: guess?.let { kindOf(it) } ?: stringResource(R.string.unnamed_device), (guess?.type ?: com.khaled.mawja.devices.DeviceType.Unknown).icon, month, day, device.online)
    }
    // من ليس في البيت الآن يبقى ظاهرًا ما دام له استهلاك أو صاحب.
    val absent = (house.tracks.keys + house.people.flatMap { it.devices } + house.linked.map { it.id }).filter { key -> key != Track.HOUSE && house.key(key) == key && seen.none { it.key == key } && (used(key).first > 0 || house.owner(key) != null || house.linked.any { it.id == key }) }
        .distinct().map { key -> Item(key, house.names[key] ?: stringResource(R.string.unnamed_device), R.drawable.ic_smartphone, used(key).first, used(key).second, false) }
    return (seen.filter { it.key != Track.HOUSE } + absent).distinctBy { it.key }.sortedByDescending { it.month }
}

@Composable
private fun Notice(text: String, button: String, onClick: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(bottom = 16.dp), color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            MainButton(button, onClick = onClick)
        }
    }
}

/** باقة البيت: كم ذهب منها، ومتى تنتهي بهذه السرعة. */
@Composable
private fun PlanCard(house: House, start: Long, today: LocalDate, onEdit: () -> Unit) {
    val used = Rules.whole(house, start)
    if (house.plan == 0L && used == 0L) {
        OutlinedButton(onEdit, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.house_plan_set)) }
        return
    }
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Heading(stringResource(R.string.house_plan), Modifier.weight(1f))
                TextButton(onEdit) { Text(stringResource(if (house.plan == 0L) R.string.house_plan_limit else R.string.plan_change)) }
            }
            if (house.plan == 0L) Text(Format.quota(used), style = MaterialTheme.typography.headlineSmall)
            else {
                Text(stringResource(R.string.plan_used, Format.quota(used), Format.quota(house.plan)), style = MaterialTheme.typography.bodyLarge)
                Meter(used, house.plan)
                val out = Rules.runsOut(house, today)
                val next = Rules.next(today, house.renews)
                Quiet(
                    if (out != null) stringResource(R.string.house_out, day(out)) else stringResource(R.string.house_renews, day(next)),
                    color = if (out != null) Quality.Fair.color() else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val rest = used - Rules.known(house, start) - if (house.spentFrom == start) house.spent else 0
            // أجهزة لا يعرفها الراوتر بالاسم، أو سحبت قبل أن نراها.
            if (house.used(Track.HOUSE, start) > 0 && rest > 1_000_000_000) Quiet(stringResource(R.string.house_rest, Format.quota(rest)))
        }
    }
}

private fun day(date: LocalDate) = ltr("${date.dayOfMonth}/${date.monthValue}")

@Composable
private fun Meter(used: Long, limit: Long) = LinearProgressIndicator(
    progress = { if (limit <= 0) 0f else (used.toFloat() / limit).coerceAtMost(1f) },
    modifier = Modifier.fillMaxWidth(),
    color = if (used >= limit) Quality.Weak.color() else if (used * 10 >= limit * 8) Quality.Fair.color() else MaterialTheme.colorScheme.primary,
    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh, drawStopIndicator = {},
)

@Composable
private fun PersonRow(house: House, person: Person, today: LocalDate, minute: Int, canCut: Boolean, actions: HouseActions, onEdit: () -> Unit) {
    val start = Rules.start(person.every, today, house.renews)
    val used = house.used(person, today)
    val why = if (canCut) Rules.why(person, used, start, minute) else null
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onEdit).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(person.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                // بلا جهاز لا شيء يُعدّ، و«0 من 50» يوهم أن الحد يعمل.
                if (person.devices.isEmpty()) Quiet(stringResource(R.string.house_no_device), color = Quality.Fair.color())
                else Quiet(
                    when {
                        why == Why.Paused -> stringResource(R.string.house_paused)
                        why == Why.Sleep -> stringResource(R.string.house_asleep)
                        person.limit > 0 -> stringResource(R.string.plan_used, Format.quota(used), Format.quota(person.allowance(start))) + " · " + stringResource(person.every.label)
                        else -> Format.quota(used) + " · " + stringResource(person.every.label)
                    },
                    color = if (why != null) Quality.Weak.color() else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                why == Why.Over || (person.limit > 0 && used >= person.allowance(start)) ->
                    TextButton({ actions.save(person.copy(extra = (if (person.extraFrom == start) person.extra else 0) + MORE, extraFrom = start)) }) { Text(stringResource(R.string.house_more, Format.whole(MORE))) }
                canCut -> TextButton({ actions.save(person.copy(paused = !person.paused)) }) { Text(stringResource(if (person.paused) R.string.house_resume else R.string.house_pause)) }
            }
        }
        if (person.limit > 0 && person.devices.isNotEmpty()) Meter(used, person.allowance(start))
    }
}

private const val MORE = 5_000_000_000L
private const val GB = 1_000_000_000L

private val Every.label: Int
    get() = when (this) {
        Every.Day -> R.string.every_day
        Every.Week -> R.string.every_week
        Every.Month -> R.string.every_month
    }

@Composable
private fun GigaField(text: String, onText: (String) -> Unit, label: String) = OutlinedTextField(
    text, { onText(PlanRules.tidy(it)) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, suffix = { Text("GB") },
    textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
)

private fun giga(bytes: Long) = if (bytes == 0L) "" else java.math.BigDecimal(bytes).divide(java.math.BigDecimal(GB), 2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

private fun bytes(text: String) = ((text.toDoubleOrNull() ?: 0.0) * GB).toLong()

@Composable
private fun PlanAsk(house: House, start: Long, onClose: () -> Unit, onSave: (Long, Int, Long) -> Unit) {
    var size by remember { mutableStateOf(giga(house.plan)) }
    var day by remember { mutableStateOf("${house.renews}") }
    var spent by remember { mutableStateOf(giga(Rules.whole(house, start))) }
    val renews = day.toIntOrNull()?.takeIf { it in 1..31 }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.house_plan)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                GigaField(size, { size = it }, stringResource(R.string.house_plan_size))
                OutlinedTextField(
                    day, { day = PlanRules.tidy(it).filter(Char::isDigit).take(2) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.house_plan_day)) }, singleLine = true, isError = renews == null,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                GigaField(spent, { spent = it }, stringResource(R.string.house_plan_spent))
            }
        },
        confirmButton = { TextButton({ onSave(bytes(size), renews!!, bytes(spent)); onClose() }, enabled = renews != null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PersonAsk(
    person: Person, items: List<Item>, canCut: Boolean, start: Long,
    onClose: () -> Unit, onSave: (Person) -> Unit, onRemove: (Person) -> Unit,
) {
    var draft by remember { mutableStateOf(person) }
    var size by remember { mutableStateOf(giga(person.allowance(start))) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(person.name.ifEmpty { stringResource(R.string.house_add) }) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { PersonForm(draft, size, items.map { Triple(it.key, it.name, it.icon) }, canCut, { draft = it }) { size = it } } },
        confirmButton = {
            TextButton(
                {
                    val limit = bytes(size)
                    // الحصة الجديدة تشمل الزيادة، فلا تُضاف مرتين.
                    onSave(draft.copy(name = draft.name.trim(), limit = limit, extra = 0, extraFrom = 0).let { if (limit == person.allowance(start) && person.limit > 0) it.copy(limit = person.limit, extra = person.extra, extraFrom = person.extraFrom) else it })
                    onClose()
                },
                enabled = draft.name.isNotBlank(),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            if (person.id.isNotEmpty()) TextButton({ onRemove(person); onClose() }) { Text(stringResource(R.string.house_remove), color = MaterialTheme.colorScheme.error) }
            TextButton(onClose) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PersonForm(person: Person, size: String, items: List<Triple<String, String, Int>>, canCut: Boolean, onPerson: (Person) -> Unit, onSize: (String) -> Unit) {
    var asking by remember { mutableStateOf<Boolean?>(null) } // true: بداية النوم، false: نهايته.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(person.name, { onPerson(person.copy(name = it.take(30))) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.house_name)) }, singleLine = true)
        GigaField(size, onSize, stringResource(R.string.house_quota))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Every.entries.forEach { every -> FilterChip(person.every == every, { onPerson(person.copy(every = every)) }, { Text(stringResource(every.label)) }) }
        }
        if (canCut) {
            if (size.isNotEmpty()) Toggle(stringResource(R.string.house_cut), null, person.cut, true, onChange = { onPerson(person.copy(cut = it)) })
            Toggle(stringResource(R.string.house_sleep), null, person.sleep != null, true, onChange = { onPerson(person.copy(sleep = if (it) 23 * 60 to 7 * 60 else null)) })
            person.sleep?.let { (from, to) ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ asking = true }, Modifier.weight(1f)) { Text(stringResource(R.string.house_from, clock(from))) }
                    OutlinedButton({ asking = false }, Modifier.weight(1f)) { Text(stringResource(R.string.house_to, clock(to))) }
                }
            }
        }
        if (items.isNotEmpty()) Heading(stringResource(R.string.house_his_devices), Modifier.padding(top = 8.dp))
        items.forEach { (key, name, icon) ->
            val on = key in person.devices
            fun flip() = onPerson(person.copy(devices = if (on) person.devices - key else person.devices + key))
            Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { flip() }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                Checkbox(on, null)
            }
        }
    }
    asking?.let { first ->
        val sleep = person.sleep ?: return@let
        ClockAsk(if (first) sleep.first else sleep.second, { asking = null }) { onPerson(person.copy(sleep = if (first) it to sleep.second else sleep.first to it)) }
    }
}

private fun clock(minute: Int) = ltr("%d:%02d".format(java.util.Locale.ROOT, minute / 60, minute % 60))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClockAsk(minute: Int, onClose: () -> Unit, onSave: (Int) -> Unit) {
    val state = rememberTimePickerState(minute / 60, minute % 60)
    AlertDialog(
        onDismissRequest = onClose, text = { TimePicker(state) },
        confirmButton = { TextButton({ onSave(state.hour * 60 + state.minute); onClose() }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
