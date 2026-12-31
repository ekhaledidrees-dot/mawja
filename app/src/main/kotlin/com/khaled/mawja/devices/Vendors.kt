package com.khaled.mawja.devices

import android.content.Context
import java.io.InputStream

/** صانع بطاقة الشبكة من أول العنوان. القائمة ملف داخل التطبيق يولّده make_vendors.py. */
class Vendors internal constructor(private val open: () -> InputStream) {
    constructor(context: Context) : this({ context.applicationContext.assets.open("vendors.txt") })

    // يُبحث في النص كما هو: 90 كيلوبايت تُمسح في أقل من جزء من الثانية، وخريطة منها تأخذ ميغابايت من الذاكرة.
    private val lines by lazy { runCatching { open().bufferedReader().use { it.readLines() } }.getOrDefault(emptyList()) }

    fun of(mac: String): String? {
        val digits = Mac.digits(mac)?.takeUnless(Mac::isPrivate) ?: return null
        // بعض القطع مقسومة بين شركات صغيرة، فالأطول أدق.
        return listOf(9, 7, 6).firstNotNullOfOrNull { size ->
            val prefix = " ${digits.take(size)} "
            lines.firstOrNull { prefix in it }?.substringBefore('\t')
        }
    }
}

internal object Mac {
    private val shape = Regex("""[0-9A-Fa-f]{2}([-:]?)(?:[0-9A-Fa-f]{2}\1){4}[0-9A-Fa-f]{2}""")

    /** اثنا عشر رقمًا كبيرًا. null لما ليس عنوان جهاز، ومنه 02:00:00:00:00:00 الذي يضعه أندرويد بدل الحقيقي. */
    fun digits(mac: String?): String? = mac?.trim()?.takeIf(shape::matches)?.filter(Char::isLetterOrDigit)?.uppercase()
        ?.takeUnless { it.drop(2).all { digit -> digit == '0' } || first(it) and 1 == 1 }

    /** البت الثاني: عنوان اختاره الجهاز لنفسه، لا الصانع. */
    fun isPrivate(digits: String) = first(digits) and 2 == 2

    private fun first(digits: String) = digits.take(2).toInt(16)
}
