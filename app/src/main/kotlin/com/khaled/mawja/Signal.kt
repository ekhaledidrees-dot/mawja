package com.khaled.mawja

import com.khaled.mawja.router.Cipher
import com.khaled.mawja.router.Width
import kotlin.math.pow

enum class Quality { None, VeryWeak, Weak, Fair, Good, Excellent }

object Signal {
    /** حدود عملية لقوة الإشارة لكل جيل (RSRP للجيلين الرابع والخامس). */
    fun cell(gen: Int, dbm: Int?): Quality = when {
        dbm == null || dbm >= 0 || dbm < -160 -> Quality.None
        gen >= 4 -> grade(dbm, -85, -95, -105, -115)
        gen == 3 -> grade(dbm, -75, -85, -95, -105)
        else -> grade(dbm, -70, -80, -90, -100)
    }

    fun wifi(dbm: Int?): Quality =
        if (dbm == null || dbm >= 0 || dbm < -126) Quality.None else grade(dbm, -55, -65, -73, -82)

    private fun grade(dbm: Int, a: Int, b: Int, c: Int, d: Int) = when {
        dbm >= a -> Quality.Excellent
        dbm >= b -> Quality.Good
        dbm >= c -> Quality.Fair
        dbm >= d -> Quality.Weak
        else -> Quality.VeryWeak
    }

    private class Band(val number: Int, val mhz: Int, val from: Int, val to: Int)

    // نطاقات 4G من 3GPP TS 36.101، للأجهزة قبل أندرويد 11 حيث لا يعطي النظام رقم النطاق.
    private val lte = listOf(
        Band(1, 2100, 0, 599), Band(2, 1900, 600, 1199), Band(3, 1800, 1200, 1949), Band(4, 1700, 1950, 2399),
        Band(5, 850, 2400, 2649), Band(7, 2600, 2750, 3449), Band(8, 900, 3450, 3799), Band(12, 700, 5010, 5179),
        Band(13, 700, 5180, 5279), Band(17, 700, 5730, 5849), Band(18, 850, 5850, 5999), Band(19, 850, 6000, 6149),
        Band(20, 800, 6150, 6449), Band(25, 1900, 8040, 8689), Band(26, 850, 8690, 9039), Band(28, 700, 9210, 9659),
        Band(38, 2600, 37750, 38249), Band(39, 1900, 38250, 38649), Band(40, 2300, 38650, 39649),
        Band(41, 2500, 39650, 41589), Band(42, 3500, 41590, 43589), Band(43, 3700, 43590, 45589),
    )

    fun lteBand(earfcn: Int): Int? = lte.firstOrNull { earfcn in it.from..it.to }?.number
    fun lteLabel(band: Int): String = "B$band" + (lte.firstOrNull { it.number == band }?.let { " · ${it.mhz} MHz" } ?: "")
}

data class AccessPoint(
    val ssid: String, val bssid: String, val dbm: Int, val frequency: Int, val secured: Boolean,
    /** ما يعلنه الراوتر في الهواء، فيُعرف بلا دخول إليه. null: لا يكشفه هذا الإصدار من أندرويد. */
    val width: Width? = null, val cipher: Cipher? = null, val legacy: Boolean? = null, val wps: Boolean? = null,
) {
    val channel get() = Channels.of(frequency)
}

object Channels {
    fun of(mhz: Int): Int = when (mhz) {
        2484 -> 14
        in 2412..2472 -> (mhz - 2407) / 5
        in 5160..5885 -> (mhz - 5000) / 5
        in 5955..7115 -> (mhz - 5950) / 5
        else -> 0
    }

    fun bandLabel(mhz: Int): String = when {
        mhz < 3000 -> "2.4 GHz"
        mhz < 5925 -> "5 GHz"
        else -> "6 GHz"
    }

    /** أقل قناة ازدحامًا بين 1 و6 و11. */
    fun best24(points: List<AccessPoint>): Int? {
        val near = points.filter { it.frequency in 2400..2500 }
        if (near.isEmpty()) return null
        return listOf(1, 6, 11).minBy { load(near, it) }
    }

    /** ازدحام قناة: مجموع قدرة الشبكات المتداخلة معها، والأقرب أثقل. */
    fun load(points: List<AccessPoint>, channel: Int): Double = points.filter { it.frequency in 2400..2500 }.sumOf { ap ->
        val overlap = (5 - kotlin.math.abs(ap.channel - channel)).coerceAtLeast(0) / 5.0
        overlap * 10.0.pow(ap.dbm / 10.0)
    }
}
