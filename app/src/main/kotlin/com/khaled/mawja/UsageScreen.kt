package com.khaled.mawja

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

class UsageActions(
    val period: (Period) -> Unit = {},
    val allow: () -> Unit = {},
    val appPage: () -> Unit = {},
    /** اسم الحزمة، والسماح بالإنترنت. */
    val internet: (String, Boolean) -> Unit = { _, _ -> },
    /** بالبايت. صفر: بلا حد. */
    val limit: (Long) -> Unit = {},
    val data: () -> Unit = {},
    val only: (Boolean) -> Unit = {},
    val pick: () -> Unit = {},
)

/** حالة القطع كما هي فعلًا، لا كما حُفظت. */
private enum class Cut { Hidden, Open, Active, Lost }

@Composable
fun ColumnScope.UsageScreen(
    usage: UsageState,
    blocked: Set<String>,
    ready: Boolean,
    /** إصدار أندرويد قد يدعم القطع. يُعرف يقينًا بعد تفعيل التحكم. */
    mayBlock: Boolean,
    actions: UsageActions,
    /** اسم خيار فك الحظر كما يظهر على هذا الهاتف. null: لا حظر ممكن هنا. */
    unblockLabel: String? = null,
    plan: Plan = Plan(),
    dataOn: Boolean = true,
    only: Only = Only(),
    busy: Boolean = false,
) {
    if (!usage.loaded) return
    fun cut(app: AppUsage) = when {
        app.packageName in blocked -> if (ready && usage.canBlock) Cut.Active else Cut.Lost
        app.packageName in only.cut && ready && usage.canBlock -> Cut.Active
        app.blockable && (if (ready) usage.canBlock else mayBlock) -> Cut.Open
        else -> Cut.Hidden
    }
    if (!usage.allowed) {
        Ask(R.drawable.ic_data_usage, stringResource(R.string.allow_usage), null, onClick = actions.allow)
        if (unblockLabel != null) Restricted(unblockLabel, actions.appPage)
        if (only.on) OnlyPart(only, busy, actions)
        usage.blocked.filter { it.packageName in blocked }.forEach { AppRow(it, 0, 1, cut(it), actions.internet) }
        return
    }
    PlanPart(plan, usage.today, usage.day, stopped = plan.cut != 0L && !dataOn, ready, actions)
    var wifi by rememberSaveable { mutableStateOf(false) }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Period.entries.forEachIndexed { index, period ->
            SegmentedButton(
                selected = usage.period == period,
                onClick = { actions.period(period) },
                shape = SegmentedButtonDefaults.itemShape(index, Period.entries.size),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(if (period == Period.Today) R.string.today else R.string.month)) }
        }
    }
    val report = usage.report
    if (report == null) {
        CircularProgressIndicator(Modifier.padding(top = 40.dp).align(Alignment.CenterHorizontally))
        return
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Total(stringResource(R.string.mobile_data), report.mobile, selected = !wifi) { wifi = false }
        Total(stringResource(R.string.wifi), report.wifi, selected = wifi) { wifi = true }
    }
    // وهو يعمل يبقى مفتاحه ظاهرًا ولو توقف التحكم، كي لا يعلق المستخدم فيه.
    if (usage.canBlock || only.on) OnlyPart(only, busy, actions)
    fun amount(app: AppUsage) = if (wifi) app.wifi else app.mobile
    val used = report.apps.filter { amount(it) > 0 }.sortedByDescending(::amount)
    val names = used.map { it.packageName }
    val apps = used + usage.blocked.filter { it.packageName in blocked && it.packageName !in names }
    if (apps.isEmpty() && (if (wifi) report.wifi else report.mobile) != null) Quiet(stringResource(R.string.no_usage))
    val top = used.maxOfOrNull(::amount) ?: 1
    apps.forEach { app -> key(app.uid) { AppRow(app, amount(app), top, cut(app), actions.internet) } }
}

/** أندرويد 13 فأحدث يحظر هذا الإذن على ما ثُبّت من خارج المتجر، ولا يقول للمستخدم أين يُفك الحظر. */
@Composable
private fun Restricted(label: String, onOpen: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Heading(stringResource(R.string.restricted_title))
            listOf(stringResource(R.string.restricted_1), stringResource(R.string.restricted_2, label), stringResource(R.string.restricted_3))
                .forEachIndexed { index, step -> Text("${ltr("${index + 1}")}. $step", style = MaterialTheme.typography.bodyLarge) }
            OutlinedButton(onOpen, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.open_app_page)) }
        }
    }
}

/** المجموع هو نفسه زر الفرز: يعرض استهلاك التطبيقات من هذا الطريق وحده. */
@Composable
private fun RowScope.Total(name: String, bytes: Long?, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.weight(1f).semantics { role = Role.Tab },
        shape = RoundedCornerShape(20.dp),
        color = if (selected) scheme.secondaryContainer else scheme.surfaceContainer,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            Text(bytes?.let(Format::bytes) ?: "–", style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun AppRow(app: AppUsage, bytes: Long, top: Long, cut: Cut, onInternet: (String, Boolean) -> Unit) {
    val name = app.packageName
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(app.label ?: stringResource(R.string.other_apps), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                if (cut == Cut.Active) Quiet(stringResource(R.string.blocked), color = Quality.Weak.color())
                Quiet(Format.bytes(bytes))
            }
            LinearProgressIndicator(
                progress = { bytes.toFloat() / top },
                modifier = Modifier.fillMaxWidth(),
                trackColor = MaterialTheme.colorScheme.surfaceContainer,
                drawStopIndicator = {},
            )
        }
        if (name != null && cut != Cut.Hidden) {
            TextButton(onClick = { onInternet(name, cut == Cut.Active) }) {
                Text(
                    stringResource(
                        when (cut) {
                            Cut.Active -> R.string.restore
                            Cut.Lost -> R.string.cut_again
                            else -> R.string.cut
                        },
                    ),
                )
            }
        }
    }
}
