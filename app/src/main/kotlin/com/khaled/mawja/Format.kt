package com.khaled.mawja

import java.util.Locale

/** يعزل الأرقام والنص اللاتيني فلا تنقلب داخل سطر عربي. */
fun ltr(text: String) = "\u2066$text\u2069"

object Format {
    /** حجم البيانات بوحدات عشرية كما تحسبها شركات الاتصال. */
    fun bytes(value: Long): String = when {
        value >= 1_000_000_000 -> ltr(String.format(Locale.ROOT, "%.2f GB", value / 1e9))
        value >= 10_000_000 -> ltr(String.format(Locale.ROOT, "%.0f MB", value / 1e6))
        value >= 100_000 -> ltr(String.format(Locale.ROOT, "%.1f MB", value / 1e6))
        value > 0 -> ltr("< 0.1 MB")
        else -> ltr("0 MB")
    }

    /** للحصص: خانة عشرية واحدة وقت اللزوم، فتُقرأ «51 من 50» بنظرة. */
    fun quota(value: Long): String =
        if (value < 1_000_000_000) bytes(value) else ltr(String.format(Locale.ROOT, "%.1f", value / 1e9).removeSuffix(".0") + " GB")

    /** ‏5 GB بلا كسور. */
    fun whole(value: Long): String = ltr("${value / 1_000_000_000} GB")

    fun mbps(value: Double): String =
        String.format(Locale.ROOT, if (value >= 100) "%.0f" else "%.1f", value)
}

fun Format.moment(at: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("d/M  HH:mm", Locale.ROOT).withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(at)).let(::ltr)
