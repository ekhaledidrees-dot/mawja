package com.khaled.mawja

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import com.khaled.mawja.router.Audit
import com.khaled.mawja.router.AuditList
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

class CheckActions(
    val improve: () -> Unit = {},
    val more: () -> Unit = {},
    val router: () -> Unit = {},
    val vpn: () -> Unit = {},
    val speed: () -> Unit = {},
    val refresh: () -> Unit = {},
    val networks: () -> Unit = {},
    val portal: () -> Unit = {},
    val dns: () -> Unit = {},
    val log: (Boolean) -> Unit = {},
    val share: () -> Unit = {},
)

/** audit: ما فُحص غير السرعة. inside: دخلنا الراوتر، فالفحص يشمل إعداداته. */
@Composable
fun ColumnScope.QuickCheck(check: CheckState, onWifi: Boolean, actions: CheckActions, audit: Audit? = null, inside: Boolean = false) {
    val result = check.result
    val verdict = result?.let(Diagnosis::verdict)
    if (result == null && !check.checking) {
        MainButton(stringResource(R.string.improve), Modifier.padding(top = 16.dp), onClick = actions.improve)
        More(actions)
        return
    }
    Path(result, wifi = result?.wifi ?: onWifi)
    if (verdict != null) {
        // النتيجة قد تظهر تحت حافة الشاشة، وخصوصًا بالخط الكبير.
        val view = remember { BringIntoViewRequester() }
        LaunchedEffect(result) { if (check.improvement != null) view.bringIntoView() }
        Column(
            Modifier.fillMaxWidth().bringIntoViewRequester(view).padding(top = 24.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                when {
                    verdict == Verdict.Provider && !result.wifi -> stringResource(R.string.v_provider_cell)
                    verdict == Verdict.Crawl -> stringResource(R.string.v_crawl, ltr(Format.mbps(result.mbps ?: 0.0)))
                    verdict == Verdict.Good && result.mbps != null -> stringResource(R.string.v_good_speed, ltr(Format.mbps(result.mbps)))
                    else -> stringResource(verdict.title)
                },
                style = MaterialTheme.typography.headlineSmall,
                color = verdict.quality.color(),
                textAlign = TextAlign.Center,
            )
            verdict.advice(result.wifi)?.let { Quiet(stringResource(it), Modifier.padding(top = 4.dp)) }
            when (verdict) {
                Verdict.NoNetwork -> R.string.fix_no_network to actions.networks
                Verdict.Portal -> R.string.fix_portal to actions.portal
                Verdict.Dns -> R.string.fix_dns to actions.dns
                Verdict.Vpn -> R.string.stop_vpn to actions.vpn
                Verdict.Router -> R.string.router to actions.router
                Verdict.Crawl -> R.string.who_is_on to actions.router
                Verdict.Provider, Verdict.Unstable, Verdict.Slow -> R.string.refresh to actions.refresh
                else -> null
            }?.let { (name, action) ->
                OutlinedButton(action, Modifier.padding(top = 12.dp).heightIn(min = 48.dp)) { Text(stringResource(name)) }
            }
        }
    }
    check.improvement?.let { Improved(it) }
    // الفحص من الخارج لا يرى خط الهاتف ولا الإعدادات، فنعرض الدخول.
    if (result?.wifi == true && !check.checking) {
        if (audit != null && audit.size > 0) AuditList(audit)
        if (verdict != Verdict.Router && verdict != Verdict.Vpn && (!inside || audit?.findings?.isNotEmpty() == true)) {
            OutlinedButton(actions.router, Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 52.dp)) {
                Text(stringResource(if (inside) R.string.inspect_fix else R.string.inspect_router))
            }
        }
    }
    if (check.checking) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 24.dp))
        check.stage?.let { Quiet(stringResource(it), Modifier.padding(top = 8.dp).align(Alignment.CenterHorizontally)) }
    }
    MainButton(
        stringResource(R.string.improve), Modifier.padding(top = 24.dp),
        enabled = !check.checking, onClick = actions.improve,
    )
    More(actions)
}

/** سجل الانقطاع: خلف الفحص السريع، لمن يريد أكثر. */
@Composable
fun ColumnScope.CheckMore(actions: CheckActions, logging: Boolean, outages: List<Outage>) {
    OutagePart(logging, outages, actions.log, actions.share)
}

/** ما تغيّر فعلًا، بأسمائه، والقياس قبله وبعده. بلا أي ادعاء إن لم يتغيّر شيء. */
@Composable
private fun Improved(result: Improvement) {
    Column(Modifier.fillMaxWidth().padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        result.steps.forEach { step ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(if (step.done) R.drawable.ic_check else R.drawable.ic_wifi), null, Modifier.size(22.dp),
                    tint = if (step.done) Quality.Good.color() else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(if (step.value != null) stringResource(step.text, ltr(step.value)) else stringResource(step.text), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (result.steps.none { it.done }) Quiet(stringResource(R.string.nothing_changed), Modifier.align(Alignment.CenterHorizontally))
        if (result.steps.any { it.done }) {
            Change(stringResource(R.string.latency), result.before.internetMs, result.after.internetMs)
        }
    }
}

@Composable
private fun Change(name: String, before: Int?, after: Int?) {
    if (before == after || after == null) return
    val was = before?.let { "$it" } ?: "✕"
    Fact(name, ltr("$was → $after ms"))
}

/** الطريق من الهاتف إلى الإنترنت: الحلقة المعطوبة تُرى مكانها. */
@Composable
private fun Path(result: CheckResult?, wifi: Boolean) {
    val idle = MaterialTheme.colorScheme.surfaceContainerHigh
    val good = Quality.Good.color()
    val bad = Quality.Weak.color()
    val cut = stringResource(R.string.no_reply)
    // الراوتر الذي لا يجيب ليس معطوبًا ما دام الإنترنت يصل عبره.
    val middleOk = result?.takeUnless { it.vpn && it.routerMs == null && it.internetMs == null }?.let { it.online && (it.internetMs != null || it.routerMs != null || (!it.wifi && it.quality > Quality.Weak)) }
    val internetOk = result?.let { it.internetMs != null }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.Top) {
        Stop(R.drawable.ic_smartphone, stringResource(R.string.phone), "", if (result == null) idle else good, result != null)
        Link(middleOk, idle, good, bad)
        Stop(
            if (wifi) R.drawable.ic_router else R.drawable.ic_cell_tower,
            stringResource(if (wifi) R.string.router else R.string.tower),
            when {
                result == null || !result.online -> ""
                result.routerMs != null -> ltr("${result.routerMs} ms")
                middleOk == false && result.wifi -> cut
                else -> ""
            },
            when (middleOk) { null -> idle; true -> good; false -> bad },
            middleOk != null,
        )
        Link(internetOk, idle, good, bad)
        Stop(
            R.drawable.ic_public,
            stringResource(R.string.internet),
            when {
                result == null || !result.online -> ""
                result.internetMs == null -> cut
                result.lossPercent > 0 -> ltr("${result.internetMs} ms") + "\n" + stringResource(R.string.lost, ltr("${result.lossPercent}%"))
                else -> ltr("${result.internetMs} ms")
            },
            when (internetOk) { null -> idle; true -> good; false -> bad },
            internetOk != null,
        )
    }
}

@Composable
private fun Stop(@DrawableRes icon: Int, name: String, value: String, color: Color, known: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(shape = CircleShape, color = color, modifier = Modifier.size(64.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painterResource(icon), null, Modifier.size(30.dp),
                    tint = if (known) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(name, style = MaterialTheme.typography.titleSmall)
        if (value.isNotEmpty()) Quiet(value)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Link(ok: Boolean?, idle: Color, good: Color, bad: Color) {
    HorizontalDivider(
        Modifier.weight(1f).padding(top = 31.dp, start = 6.dp, end = 6.dp),
        thickness = 3.dp,
        color = when (ok) { null -> idle; true -> good; false -> bad },
    )
}

private val Verdict.title: Int
    get() = when (this) {
        Verdict.NoNetwork -> R.string.v_no_network
        Verdict.Portal -> R.string.v_portal
        Verdict.WeakSignal -> R.string.v_weak
        Verdict.Vpn -> R.string.v_vpn
        Verdict.Router -> R.string.v_router
        Verdict.LineDown -> R.string.v_line_down
        Verdict.LineNoisy -> R.string.v_line_noisy
        Verdict.Provider -> R.string.v_provider
        Verdict.Dns -> R.string.v_dns
        Verdict.Unstable -> R.string.v_unstable
        Verdict.Slow -> R.string.v_slow
        Verdict.Crawl -> R.string.v_crawl
        Verdict.Good -> R.string.v_good
    }

private val Verdict.quality: Quality
    get() = when (this) {
        Verdict.Good -> Quality.Good
        Verdict.Slow, Verdict.Crawl, Verdict.Unstable, Verdict.Portal, Verdict.Vpn -> Quality.Fair
        else -> Quality.Weak
    }

private fun Verdict.advice(wifi: Boolean): Int? = when (this) {
    Verdict.WeakSignal -> if (wifi) R.string.fix_weak_wifi else R.string.fix_weak_cell
    Verdict.Router -> R.string.fix_router
    Verdict.LineDown, Verdict.LineNoisy -> R.string.tip_line
    else -> null
}

@Composable
private fun More(actions: CheckActions) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(8.dp)) {
        TextButton(actions.speed, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.start_speed)) }
        TextButton(actions.more, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.check_more)) }
    }
}
