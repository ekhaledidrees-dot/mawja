package com.khaled.mawja

/** أجيال الشبكة كأقنعة بتات: رقم البت = رقم النوع في TelephonyManager ناقص واحد. */
object Rat {
    private fun bits(vararg types: Int) = types.fold(0L) { mask, type -> mask or (1L shl (type - 1)) }

    val G2 = bits(16, 1, 2)                    // GSM, GPRS, EDGE
    val G3 = bits(3, 8, 9, 10, 15, 17)         // UMTS, HSDPA, HSUPA, HSPA, HSPA+, TD-SCDMA
    val G4 = bits(13, 19)                      // LTE, LTE_CA
    val G5 = bits(20)                          // NR

    private val names = mapOf(
        "GPRS" to 1, "EDGE" to 2, "UMTS" to 3, "CDMA" to 4, "CDMA - EvDo rev. 0" to 5, "CDMA - EvDo rev. A" to 6,
        "CDMA - 1xRTT" to 7, "HSDPA" to 8, "HSUPA" to 9, "HSPA" to 10, "iDEN" to 11, "CDMA - EvDo rev. B" to 12,
        "LTE" to 13, "CDMA - eHRPD" to 14, "HSPA+" to 15, "GSM" to 16, "TD_SCDMA" to 17, "IWLAN" to 18,
        "LTE_CA" to 19, "NR" to 20,
    )

    /** يقرأ ناتج الأمر get-allowed-network-types-for-users مثل «GSM|LTE|NR». يعيد null إن لم يفهمه. */
    fun parse(output: String): Long? {
        val line = output.lineSequence().map(String::trim).lastOrNull { it.isNotEmpty() } ?: return null
        var mask = 0L
        for (part in line.split('|')) mask = mask or bits(names[part.trim()] ?: return null)
        return mask
    }

    fun toBinary(mask: Long): String = java.lang.Long.toBinaryString(mask)
}

/** floor: أدنى جيل يعيد إليه «Hold» الهاتف كلما نزل عنه. صفر: قفل عادي يحرسه المودم وحده. */
enum class NetMode(val mask: Long, val legacyType: Int, val primary: Boolean, val floor: Int = 0) {
    // legacyType: قيم RILConstants لأندرويد 11 فأقدم، حيث لا يوجد أمر في الصدفة.
    Auto(Rat.G2 or Rat.G3 or Rat.G4 or Rat.G5, 26, true),
    // كل الأجيال مسموحة كي تصل المكالمات، والمراقبة هي التي تمنع البقاء على الأبطأ.
    Keep54(Rat.G2 or Rat.G3 or Rat.G4 or Rat.G5, 26, true, floor = 4),
    Keep4(Rat.G2 or Rat.G3 or Rat.G4, 9, true, floor = 4),
    Only4(Rat.G4, 11, true),
    // شبكات 5G الشائعة تعتمد على 4G، فهذا هو القفل السريع الآمن. أما 5G وحدها فخلف «المزيد».
    Fast(Rat.G4 or Rat.G5, 24, false),
    Only3(Rat.G3, 2, false),
    // لا رقم لهذا الخليط في أندرويد 11.
    Keep53(Rat.G2 or Rat.G3 or Rat.G5, -1, false, floor = 5),
    Only5(Rat.G5, 23, false),
    Only2(Rat.G2, 1, false),
    No5(Rat.G2 or Rat.G3 or Rat.G4, 9, false);

    /** قد لا تصل المكالمات: لا رجوع إلى 2G أو 3G عندما لا تدعم الشركة الاتصال عبر 4G. */
    val risksCalls get() = this == Only5 || this == Only4 || this == Fast

    /** ما يبقى مسموحًا لحظة الرفع: الجيل المطلوب وما فوقه. */
    val lift get() = mask and if (floor == 5) Rat.G5 else Rat.G4 or Rat.G5

    companion object {
        private fun gens(mask: Long, supported: Long): List<Boolean> {
            val usable = if (supported != 0L) supported and Auto.mask else Auto.mask
            return listOf(Rat.G2, Rat.G3, Rat.G4, Rat.G5).map { mask and usable and it != 0L }
        }

        fun same(a: Long, b: Long, supported: Long = 0) = gens(a, supported) == gens(b, supported)

        /** القناع وحده لا يميّز وضع «مع المكالمات» من التلقائي، فيُمرَّر الاختيار المحفوظ: kept. */
        fun of(mask: Long, supported: Long = 0, kept: NetMode? = null): NetMode? {
            if (gens(mask, supported).none { it }) return null
            if (kept != null && (same(mask, kept.mask, supported) || (kept.floor > 0 && same(mask, kept.lift, supported)))) return kept
            return available(supported).firstOrNull { it.floor == 0 && same(it.mask, mask, supported) }
        }

        /** لا نعرض خيارًا لا يدعمه الهاتف، ولا خيارين بنتيجة واحدة. */
        fun available(supported: Long): List<NetMode> {
            if (supported == 0L) return entries
            fun has(gen: Long) = supported and gen != 0L
            val calls = has(Rat.G3) || has(Rat.G2)
            return entries.filter { mode ->
                when (mode) {
                    Auto -> true
                    Keep54 -> has(Rat.G5) && has(Rat.G4) && calls
                    Keep4 -> has(Rat.G4) && calls
                    Keep53 -> has(Rat.G5) && calls
                    Only5 -> has(Rat.G5)
                    Only4 -> has(Rat.G4)
                    Only3 -> has(Rat.G3)
                    Only2 -> has(Rat.G2)
                    Fast -> has(Rat.G5) && has(Rat.G4)
                    No5 -> has(Rat.G5) && has(Rat.G4)
                }
            }
        }

        fun ofLegacy(type: Int): NetMode? = when (type) {
            23 -> Only5
            11 -> Only4
            2, 13, 14 -> Only3
            1 -> Only2
            24 -> Fast
            9, 10, 20, 22 -> No5
            26, 27, 32, 33 -> Auto
            else -> null
        }
    }
}
