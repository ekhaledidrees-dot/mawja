package com.khaled.mawja.router

import java.io.IOException

// معاني القيم المشتركة بين الراوترات، بأسمائها في معيار TR-069. ما لا نعرفه: null، فلا نحكم عليه ولا نغيّره.

/** عدة أوضاع مختلفة تعمل معًا: الأضعف متاح إلى جانب الأقوى. */
internal fun cipherOf(vararg modes: String?): Cipher? {
    val seen = modes.map {
        when (it) {
            "AESEncryption" -> Cipher.Aes
            "TKIPandAESEncryption" -> Cipher.Mixed
            "TKIPEncryption" -> Cipher.Tkip
            "WEPEncryption" -> Cipher.Wep
            else -> null
        }
    }.toSet()
    return if (null in seen) null else seen.singleOrNull() ?: Cipher.Mixed
}

/** الترتيب مهم: اسم ‎+ADSL2 يحوي ADSL2، واسم ‎G.dmt.bis يحوي G.dmt. */
internal fun modulationOf(text: String?): Modulation? = when {
    text == null -> null
    has(text, """\b2\s?plus|ADSL_?2\s?plus|2\+|bis.?plus|G\.992\.5""") -> Modulation.Adsl2Plus
    has(text, """ADSL_?2\b|dmt\.bis|G\.992\.3""") -> Modulation.Adsl2
    has(text, """G\.?dmt|G\.992\.1""") -> Modulation.GDmt
    has(text, """^(auto|multimode)""") -> Modulation.Auto
    else -> null
}

private fun has(text: String, pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(text)

// ---- الإعدادات: هيكل واحد لكل راوتر يقرأ صفحات ويعيد حفظها.

/** ما يحفظه الراوتر دفعة واحدة. save يفحص ويجهّز بلا كتابة، ويعيد الكتابة نفسها لتُنفّذ بعد فحص الجميع. */
internal class Form(val settings: List<Setting>, val save: (List<Change>) -> (() -> Unit) = { throw RouterException("read only") })

internal class Page(vararg val knobs: Knob, val read: () -> List<Form>)

/** صفحة تفشل لا تضيّع غيرها. alive يرمي SessionExpired إن انتهت الجلسة حقًا: بعض الراوترات تجيب بالجواب نفسه عن صفحة ليست فيها. */
internal fun List<Page>.settings(alive: () -> Unit): List<Setting> {
    val out = ArrayList<Setting>()
    val errors = ArrayList<Exception>()
    for (page in this) {
        // راوتر انقطع عنا: لا ننتظر مهلة كل صفحة.
        if (errors.count { it is IOException && it !is RouterException && it !is SessionExpired } > 1) break
        try {
            page.read().forEach { out += it.settings }
        } catch (e: Exception) {
            errors += e
        }
    }
    if (errors.any { it is SessionExpired }) alive()
    if (out.isEmpty() && errors.isNotEmpty()) throw errors[0] as? IOException ?: RouterException("unreadable settings")
    return out
}

/** كل القراءة والفحص أولًا، ثم كتابة واحدة لكل نموذج تغيّر. القيمة الحالية نفسها لا تُكتب. */
internal fun List<Page>.set(changes: List<Change>, alive: () -> Unit) {
    val forms = try {
        filter { page -> changes.any { it.knob in page.knobs } }.flatMap { it.read() }
    } catch (_: SessionExpired) {
        alive()
        throw RouterException("no page")
    }
    fun Form.now(change: Change) = settings.firstOrNull { it.knob == change.knob && it.wifi == change.wifi }
    val next = changes.filter { change ->
        val now = forms.firstNotNullOfOrNull { it.now(change) } ?: throw RouterException("no ${change.knob}")
        if (!now.takes(change.value)) throw RouterException("unsupported ${change.knob}=${change.value}")
        now.value != change.value
    }
    forms.mapNotNull { form -> next.filter { form.now(it) != null }.ifEmpty { null }?.let(form.save) }.forEach { it() }
}

/** choices مع low وhigh: كلمة مثل off أو رقم بينهما. */
private fun Setting.takes(value: String) =
    writable && (value in choices || ((low != null || high != null) && value.toIntOrNull()?.let { it >= (low ?: 0) && it <= (high ?: it) } == true))

internal val SWITCH = listOf("on", "off")

internal fun onOff(on: Boolean) = if (on) "on" else "off"

internal fun number(text: String?, range: IntRange): Int? = text?.trim()?.toIntOrNull()?.takeIf { it in range }

internal fun mtu(text: String?): Setting? = number(text, 576..1500)?.let { Setting(Knob.Mtu, "$it") }

/** بأسمائها في TR-069. */
internal fun dial(trigger: String?): Setting? =
    mapOf("alwayson" to "always", "ondemand" to "demand", "manual" to "manual")[trigger?.lowercase()]?.let { Setting(Knob.Dial, it) }

/** المدة الدائمة (سالب واحد) تغيب: ليست رقمًا بالثواني. */
internal fun lease(text: String?, writable: Boolean, choices: List<String> = emptyList()): Setting? = number(text, 1..Int.MAX_VALUE)?.let {
    if (choices.isEmpty()) Setting(Knob.Lease, "$it", writable = writable, low = 60, high = 604_800) else Setting(Knob.Lease, "$it", writable = writable, choices = choices)
}

/** يُوسَّع المدى من آخره فقط، ضمن شبكة البيت وقبل عنوان الراوتر: تصغيره يقطع أجهزة أخذت عناوينها. */
internal fun pool(from: String?, to: String?, mask: String?, own: String?, writable: Boolean): Setting? {
    val first = address(from) ?: return null
    val now = (address(to) ?: return null) - first + 1
    if (now !in 1..65_536) return null
    val net = address(mask)
    val router = address(own)
    var room = now
    if (net != null && net > 0 && router != null && first and net == router and net) {
        val end = if (router > first) router else first or net.inv() and 0xFFFF_FFFF
        room = minOf(end - first, 65_536)
    }
    return Setting(Knob.Pool, "$now", writable = writable && room > now, low = now.toInt(), high = maxOf(room, now).toInt())
}

internal fun poolEnd(from: String, count: String): String = (address(from)!! + count.toLong() - 1).let { end -> listOf(24, 16, 8, 0).joinToString(".") { "${end shr it and 255}" } }

private fun address(text: String?): Long? = text?.takeIf(Router::isIp)?.split('.')?.fold(0L) { sum, part -> sum * 256 + part.toLong() }
