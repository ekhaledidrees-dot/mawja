package com.khaled.mawja

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

class WifiActions(
    val turnOn: () -> Unit = {},
    val settings: () -> Unit = {},
    val pick: () -> Unit = {},
    val allowLocation: () -> Unit = {},
    val openLocation: () -> Unit = {},
    val router: () -> Unit = {},
    val rooms: () -> Unit = {},
    val share: () -> Unit = {},
)

@Composable
fun ColumnScope.WifiScreen(net: NetState, wifi: WifiState, actions: WifiActions, check: @Composable ColumnScope.() -> Unit = {}) {
    val link = net.link
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    link != null -> link.ssid ?: stringResource(R.string.wifi_unknown)
                    net.wifiOn -> stringResource(R.string.wifi_not_connected)
                    else -> stringResource(R.string.wifi_off)
                },
                style = MaterialTheme.typography.headlineSmall,
            )
            if (link != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.signal_is, stringResource(link.quality.label)), style = MaterialTheme.typography.titleMedium, color = link.quality.color())
                    Quiet(ltr("${link.dbm} dBm"))
                }
            }
        }
        if (link != null) Bars(link.quality)
    }
    if (link != null) {
        check()
        Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(actions.rooms, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(stringResource(R.string.rooms)) }
            OutlinedButton(actions.share, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(stringResource(R.string.wifi_share)) }
        }
        Column(Modifier.padding(top = 12.dp)) {
            Fact(stringResource(R.string.link_speed), ltr("${link.speedMbps} Mbps"))
            Fact(stringResource(R.string.band), ltr(Channels.bandLabel(link.frequency)))
            Fact(stringResource(R.string.channel), ltr("${Channels.of(link.frequency)}"))
            if (link.ip != null) Fact(stringResource(R.string.ip), ltr(link.ip))
        }
    }
    if (!net.wifiOn) MainButton(stringResource(R.string.wifi_on), Modifier.padding(top = 16.dp), onClick = actions.turnOn)
    if (link == null && net.wifiOn) {
        OutlinedButton(actions.settings, Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(R.string.wifi_settings))
        }
    }
    when {
        !net.wifiOn -> Unit
        !wifi.allowed -> Ask(
            R.drawable.ic_wifi, stringResource(R.string.show_nearby), stringResource(R.string.location_why),
            onClick = actions.allowLocation,
        )
        !wifi.locationOn -> Ask(
            R.drawable.ic_wifi, stringResource(R.string.turn_on_location), stringResource(R.string.location_why),
            onClick = actions.openLocation,
        )
        else -> Nearby(wifi.points, link?.ssid, actions.pick)
    }
}

@Composable
private fun Nearby(points: List<AccessPoint>, mine: String?, onPick: () -> Unit) {
    // شبكتنا نفسها ليست ازدحامًا.
    Channels.best24(points.filter { mine == null || it.ssid != mine })?.let { best ->
        Surface(
            Modifier.padding(top = 24.dp).fillMaxWidth(),
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(20.dp),
        ) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.best_channel), style = MaterialTheme.typography.titleSmall)
                    Text(ltr("2.4 GHz"), style = MaterialTheme.typography.bodyMedium)
                }
                Text(ltr("$best"), style = MaterialTheme.typography.headlineLarge)
            }
        }
    }
    Heading(stringResource(R.string.nearby), Modifier.padding(top = 28.dp, bottom = 4.dp))
    points.forEach { point ->
        key(point.bssid) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onPick).heightIn(min = 60.dp).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(point.ssid.ifEmpty { stringResource(R.string.hidden_network) }, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                    val channel = stringResource(R.string.channel_short, ltr("${point.channel}"))
                    Quiet("$channel · ${ltr("${Channels.bandLabel(point.frequency)} · ${point.dbm} dBm")}")
                }
                if (point.secured) {
                    Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Quiet(stringResource(R.string.open_network), color = Quality.Fair.color())
                }
                Bars(Signal.wifi(point.dbm))
            }
        }
    }
}
