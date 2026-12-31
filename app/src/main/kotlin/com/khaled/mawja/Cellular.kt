package com.khaled.mawja

import android.provider.Settings
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthGsm
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.CellSignalStrengthWcdma
import android.telephony.CellIdentityNr
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi

data class Sim(
    val subId: Int,
    val slot: Int,
    val name: String,
    /** جيل الشبكة الحالي: 0 يعني لا اتصال. */
    val gen: Int,
    val label: String,
    val dbm: Int?,
    val band: String?,
    val usesData: Boolean,
    val inService: Boolean,
    /** شبكة 5G مستقلة لا تعتمد على 4G. */
    val standalone: Boolean = false,
    val mode: NetMode? = null,
    val modes: List<NetMode> = emptyList(),
) {
    val quality get() = if (inService) Signal.cell(gen, dbm) else Quality.None
}

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission", "InlinedApi") // كل قراءة مسبوقة بفحص الإذن.
class Cellular(private val context: Context) {
    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)
    private val display = mutableMapOf<Int, Any>()
    @Volatile private var override = mapOf<Int, Int>()

    val present get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
    val allowed get() = context.has(Manifest.permission.READ_PHONE_STATE)

    /** يكفيه إذن حالة الشبكة، وبعض الشركات تشترط إذن الهاتف. */
    val dataOn get() = runCatching {
        if (Build.VERSION.SDK_INT >= 26) telephony.isDataEnabled
        else Settings.Global.getInt(context.contentResolver, "mobile_data", 1) == 1
    }.getOrDefault(false)

    fun sims(): List<Sim> {
        if (!present || !allowed) return emptyList()
        val list = runCatching { subscriptions.activeSubscriptionInfoList }.getOrNull().orEmpty()
        val dataSub = SubscriptionManager.getDefaultDataSubscriptionId()
        return list.sortedBy { it.simSlotIndex }.mapNotNull { info ->
            runCatching {
                val manager = telephony.createForSubscriptionId(info.subscriptionId)
                if (Build.VERSION.SDK_INT >= 31) watchDisplay(info.subscriptionId, manager)
                val data = manager.dataNetworkType
                val (gen, label) = network(info.subscriptionId, manager)
                // الاتصال عبر الواي فاي يبدو «في الخدمة» والبرج مفقود، فلا نحسبه شبكة.
                val inService = gen > 0 ||
                    (data != TelephonyManager.NETWORK_TYPE_IWLAN && registered(manager))
                Sim(
                    subId = info.subscriptionId,
                    slot = info.simSlotIndex,
                    name = info.carrierName?.toString()?.takeIf { it.isNotBlank() } ?: info.displayName?.toString().orEmpty(),
                    gen = if (inService) gen else 0,
                    label = if (inService) label else "",
                    dbm = strength(manager, gen),
                    band = band(manager, gen),
                    usesData = info.subscriptionId == dataSub,
                    inService = inService,
                    standalone = data == TelephonyManager.NETWORK_TYPE_NR,
                )
            }.getOrNull()
        }
    }

    fun inCall() = allowed && runCatching {
        @Suppress("DEPRECATION")
        telephony.callState != TelephonyManager.CALL_STATE_IDLE
    }.getOrDefault(false)

    private fun registered(manager: TelephonyManager) =
        if (Build.VERSION.SDK_INT >= 26) manager.serviceState?.state == ServiceState.STATE_IN_SERVICE
        else !manager.networkOperator.isNullOrEmpty()

    private fun network(subId: Int, manager: TelephonyManager): Pair<Int, String> {
        var type = manager.dataNetworkType
        if (type == TelephonyManager.NETWORK_TYPE_UNKNOWN || type == TelephonyManager.NETWORK_TYPE_IWLAN) type = manager.voiceNetworkType
        return when (type) {
            TelephonyManager.NETWORK_TYPE_NR -> 5 to "5G"
            TelephonyManager.NETWORK_TYPE_LTE -> when {
                nsa(subId, manager) -> 5 to "5G"
                Build.VERSION.SDK_INT >= 31 && override[subId] in
                    listOf(
                        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA,
                        TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO,
                    ) -> 4 to "4G+"
                else -> 4 to "4G"
            }
            TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA -> 3 to "3G+"
            TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_TD_SCDMA -> 3 to "3G"
            TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_GSM -> 2 to "2G"
            else -> 0 to ""
        }
    }

    /** شبكة 5G المعتمدة على 4G: يعلنها النظام في معلومات العرض، لا في نوع الشبكة. */
    private fun nsa(subId: Int, manager: TelephonyManager): Boolean = when {
        Build.VERSION.SDK_INT >= 31 -> override[subId] in listOf(
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED,
        )
        Build.VERSION.SDK_INT >= 29 -> manager.signalStrength?.getCellSignalStrengths(CellSignalStrengthNr::class.java)
            ?.any { it.dbm in -140..-44 } == true
        else -> false
    }

    @RequiresApi(31)
    private fun watchDisplay(subId: Int, manager: TelephonyManager) {
        if (subId in display) return
        val callback = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
            override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
                override = override + (subId to info.overrideNetworkType)
            }
        }
        display[subId] = callback
        manager.registerTelephonyCallback(context.mainExecutor, callback)
    }

    private fun strength(manager: TelephonyManager, gen: Int): Int? {
        // قبل أندرويد 10 لا تُقرأ القوة بالوحدة إلا من معلومات الأبراج، وهي خلف إذن الموقع.
        if (Build.VERSION.SDK_INT < 29) {
            return cells(manager).firstNotNullOfOrNull { cell ->
                when {
                    cell is CellInfoLte && gen == 4 -> cell.cellSignalStrength.dbm
                    cell is CellInfoWcdma && gen == 3 -> cell.cellSignalStrength.dbm
                    cell is CellInfoGsm && gen == 2 -> cell.cellSignalStrength.dbm
                    else -> null
                }
            }
        }
        val signal = manager.signalStrength ?: return null
        fun first(type: Class<out android.telephony.CellSignalStrength>) =
            signal.getCellSignalStrengths(type).map { it.dbm }.firstOrNull { it in -160..-20 }
        val nr = first(CellSignalStrengthNr::class.java)
        val lte = first(CellSignalStrengthLte::class.java)
        return when (gen) {
            5 -> nr ?: lte
            4 -> lte
            3 -> first(CellSignalStrengthWcdma::class.java)
            else -> first(CellSignalStrengthGsm::class.java)
        }
    }

    /** يحتاج إذن الموقع وتشغيل الموقع، وإلا أعاد النظام قائمة فارغة. */
    private fun cells(manager: TelephonyManager) =
        if (!context.has(Manifest.permission.ACCESS_FINE_LOCATION)) emptyList()
        else runCatching { manager.allCellInfo }.getOrNull().orEmpty().filter { it.isRegistered }

    private fun band(manager: TelephonyManager, gen: Int): String? {
        val cells = cells(manager)
        if (gen == 5 && Build.VERSION.SDK_INT >= 30) {
            val nr = cells.filterIsInstance<CellInfoNr>().firstOrNull()
            (nr?.cellIdentity as? CellIdentityNr)?.bands?.firstOrNull()?.let { return "n$it" }
        }
        cells.filterIsInstance<CellInfoLte>().firstOrNull()?.takeIf { gen >= 4 }?.let { cell ->
            val id = cell.cellIdentity
            val number = (if (Build.VERSION.SDK_INT >= 30) id.bands.firstOrNull() else null) ?: Signal.lteBand(id.earfcn)
            return number?.let(Signal::lteLabel)
        }
        cells.filterIsInstance<CellInfoWcdma>().firstOrNull()?.takeIf { gen == 3 }?.let { cell ->
            return if (cell.cellIdentity.uarfcn in 2937..3088) "900 MHz" else if (cell.cellIdentity.uarfcn in 10562..10838) "2100 MHz" else null
        }
        cells.filterIsInstance<CellInfoGsm>().firstOrNull()?.takeIf { gen == 2 }?.let { cell ->
            return when (cell.cellIdentity.arfcn) {
                in 0..124, in 975..1023 -> "900 MHz"
                in 512..885 -> "1800 MHz"
                else -> null
            }
        }
        return null
    }
}
