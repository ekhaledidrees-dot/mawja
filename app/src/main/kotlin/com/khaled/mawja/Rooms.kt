package com.khaled.mawja

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.khaled.mawja.router.SecretField

/** إشارة الواي فاي مقيسة في غرفة. lost: نسبة ما ضاع بين الهاتف والراوتر. */
data class Room(val name: String, val dbm: Int, val lost: Int = 0) {
    val quality get() = Signal.wifi(dbm)

    fun write() = "$dbm;$lost;$name"

    companion object {
        fun read(line: String): Room? = line.split(';', limit = 3).takeIf { it.size == 3 }?.let { Room(it[2], it[0].toIntOrNull() ?: return null, it[1].toIntOrNull() ?: return null) }
    }
}

data class RoomsState(val rooms: List<Room> = emptyList(), val measuring: Boolean = false)

/** يمشي المستخدم في البيت ويقيس، فيرى أين تضيع الإشارة. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.RoomsScreen(state: RoomsState, connected: Boolean, onMeasure: (String) -> Unit, onClear: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(R.string.room_living, R.string.room_bed, R.string.room_kids, R.string.room_kitchen, R.string.room_roof).map { stringResource(it) }.forEach { room ->
            FilterChip(name == room, { name = room }, { Text(room) })
        }
    }
    OutlinedTextField(name, { name = it.take(24).replace("\n", "") }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text(stringResource(R.string.room_name)) }, singleLine = true)
    MainButton(stringResource(if (state.measuring) R.string.room_measuring else R.string.room_measure), Modifier.padding(top = 16.dp), enabled = connected && !state.measuring && name.isNotBlank()) { onMeasure(name.trim()) }
    if (!connected) Quiet(stringResource(R.string.router_no_wifi), Modifier.padding(top = 8.dp))
    if (state.measuring) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
    if (state.rooms.isEmpty()) return
    val rooms = state.rooms.sortedByDescending { it.dbm }
    Column(Modifier.padding(top = 20.dp)) {
        rooms.forEach { room ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(room.name, style = MaterialTheme.typography.bodyLarge)
                    Quiet(ltr("${room.dbm} dBm") + if (room.lost > 0) " · " + stringResource(R.string.lost, ltr("${room.lost}%")) else "")
                }
                Text(stringResource(R.string.signal_is, stringResource(room.quality.label)), color = room.quality.color(), style = MaterialTheme.typography.titleSmall)
                Bars(room.quality)
            }
        }
    }
    val weak = rooms.last()
    val text = when {
        rooms.size < 2 -> null
        weak.dbm >= -67 -> stringResource(R.string.rooms_good)
        weak.dbm >= -75 -> stringResource(R.string.rooms_move, weak.name)
        else -> stringResource(R.string.rooms_extend, weak.name)
    }
    if (text != null) Text(text, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
    TextButton(onClear, Modifier.padding(top = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.rooms_clear)) }
}

object WifiCode {
    /** الصيغة التي تفهمها كاميرات أندرويد وآيفون. */
    fun text(ssid: String, key: String): String {
        fun safe(text: String) = text.replace(Regex("""([\\;,:"])"""), """\\$1""")
        return if (key.isEmpty()) "WIFI:T:nopass;S:${safe(ssid)};;" else "WIFI:T:WPA;S:${safe(ssid)};P:${safe(key)};;"
    }

    fun draw(text: String): Bitmap {
        val dots = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.MARGIN to 2))
        val colors = IntArray(dots.width * dots.height) { if (dots[it % dots.width, it / dots.width]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
        return Bitmap.createBitmap(colors, dots.width, dots.height, Bitmap.Config.ARGB_8888)
    }
}

/** الضيف يصوّر الرمز ويتصل، بلا إملاء كلمة السر. known: كلمة السر من الراوتر إن كنا داخله. */
@Composable
fun ColumnScope.ShareWifi(ssid: String?, known: String?) {
    var name by rememberSaveable(ssid) { mutableStateOf(ssid.orEmpty()) }
    var key by remember(known) { mutableStateOf(known.orEmpty()) }
    if (ssid == null) OutlinedTextField(name, { name = it.take(32) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.wifi_name)) }, singleLine = true)
    else Text(ssid, style = MaterialTheme.typography.headlineSmall)
    if (known == null) SecretField(key, { key = it }, stringResource(R.string.wifi_password), Modifier.padding(top = 12.dp))
    if (name.isBlank() || key.length < 8) return
    val image = remember(name, key) { WifiCode.draw(WifiCode.text(name, key)).asImageBitmap() }
    Image(
        image, stringResource(R.string.qr_name, name),
        Modifier.padding(top = 24.dp).size(280.dp).align(Alignment.CenterHorizontally).background(Color.White, RoundedCornerShape(16.dp)).padding(12.dp), filterQuality = FilterQuality.None,
    )
    Quiet(stringResource(R.string.qr_scan), Modifier.padding(top = 16.dp).align(Alignment.CenterHorizontally))
}
