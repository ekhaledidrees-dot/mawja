package com.khaled.mawja

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.NetworkCapabilities
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.location.LocationManagerCompat
import com.khaled.mawja.router.Cipher
import com.khaled.mawja.router.Width
import java.net.Inet4Address

object Air {
    /** مثل ‏[WPA-PSK-TKIP+CCMP][RSN-PSK-CCMP][ESS][WPS]. ‏CCMP هو AES. */
    fun cipher(capabilities: String): Cipher? = when {
        "WEP" in capabilities -> Cipher.Wep
        "TKIP" in capabilities && "CCMP" in capabilities -> Cipher.Mixed
        "TKIP" in capabilities -> Cipher.Tkip
        "CCMP" in capabilities || "SAE" in capabilities -> Cipher.Aes
        else -> null
    }
}

data class WifiLink(
    val ssid: String?,
    val dbm: Int,
    val frequency: Int,
    val speedMbps: Int,
    val ip: String?,
) {
    val quality get() = Signal.wifi(dbm)
}

@Suppress("DEPRECATION") // البديل يتطلب مستمعًا، وهذه القراءة ما زالت تعمل لكل الإصدارات المدعومة.
@SuppressLint("MissingPermission")
class WifiReader(private val context: Context) {
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var lastScan = 0L

    val enabled get() = runCatching { wifi.isWifiEnabled }.getOrDefault(false)
    val allowed get() = context.has(Manifest.permission.ACCESS_FINE_LOCATION)
    val locationOn get() = LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

    fun link(): WifiLink? {
        val network = connectivity.allNetworks.firstOrNull {
            connectivity.capabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } ?: return null
        val info = runCatching { wifi.connectionInfo }.getOrNull() ?: return null
        if (info.rssi <= -127) return null
        val ip = connectivity.getLinkProperties(network)?.linkAddresses
            ?.map(LinkAddress::getAddress)?.filterIsInstance<Inet4Address>()?.firstOrNull()?.hostAddress
        val ssid = info.ssid?.trim('"')?.takeUnless { it.isBlank() || it == "<unknown ssid>" }
        return WifiLink(ssid, info.rssi, info.frequency, info.linkSpeed, ip)
    }

    /** أندرويد يسمح بأربعة فحوص كل دقيقتين، فنطلب واحدًا كل ثلاثين ثانية ونعرض آخر نتيجة. */
    fun nearby(now: Long): List<AccessPoint> {
        if (!allowed || !locationOn) return emptyList()
        if (now - lastScan > 30_000) {
            lastScan = now
            runCatching { wifi.startScan() }
        }
        return runCatching { wifi.scanResults }.getOrNull().orEmpty().map {
            val name = if (Build.VERSION.SDK_INT >= 33) it.wifiSsid?.toString()?.trim('"').orEmpty() else it.SSID.orEmpty()
            val open = listOf("WEP", "WPA", "SAE", "EAP", "OWE", "RSN").none { kind -> kind in it.capabilities }
            AccessPoint(
                name, it.BSSID.orEmpty(), it.level, it.frequency, secured = !open,
                width = when (it.channelWidth) { ScanResult.CHANNEL_WIDTH_20MHZ -> Width.W20; ScanResult.CHANNEL_WIDTH_40MHZ -> Width.W40; else -> null },
                cipher = Air.cipher(it.capabilities),
                legacy = if (Build.VERSION.SDK_INT >= 30 && it.wifiStandard != ScanResult.WIFI_STANDARD_UNKNOWN) it.wifiStandard == ScanResult.WIFI_STANDARD_LEGACY else null,
                wps = "[WPS]" in it.capabilities,
            )
        }.sortedByDescending(AccessPoint::dbm)
    }
}
