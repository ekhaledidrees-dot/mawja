package com.khaled.mawja

data class CheckResult(
    val online: Boolean,
    val wifi: Boolean,
    val portal: Boolean = false,
    val quality: Quality = Quality.None,
    /** زمن الراوتر بالميلي ثانية. null: لم يجب. */
    val routerMs: Int? = null,
    val internetMs: Int? = null,
    val lossPercent: Int = 0,
    val dnsMs: Int? = null,
    val vpn: Boolean = false,
    /** تنزيل تقريبي بالميغابت. يُقاس على الواي فاي وحده: باقة الهاتف محدودة. */
    val mbps: Double? = null,
    /** الراوتر الثاني بين البيت والشركة، إن وُجد. */
    val second: String? = null,
    /** من الراوتر نفسه إن كنا داخله. null: غير معروفة. */
    val line: com.khaled.mawja.router.Line? = null,
)

enum class Verdict { NoNetwork, Portal, WeakSignal, Vpn, Router, LineDown, LineNoisy, Provider, Dns, Unstable, Slow, Crawl, Good }

object Diagnosis {
    /** يتتبع الطريق من الهاتف إلى الخارج ويقف عند أول حلقة معطوبة. */
    fun verdict(r: CheckResult): Verdict {
        val weak = r.quality == Quality.Weak || r.quality == Quality.VeryWeak
        val troubled = r.internetMs == null || r.lossPercent >= 20 || r.internetMs > 250
        return when {
            !r.online -> Verdict.NoNetwork
            r.portal -> Verdict.Portal
            weak && troubled -> Verdict.WeakSignal
            // كل القياس مرّ عبر VPN، فلا نتهم الراوتر ولا الشركة قبل إيقافه.
            r.vpn && (troubled || r.dnsMs == null || (r.mbps != null && r.mbps < 1)) -> Verdict.Vpn
            r.internetMs == null && r.wifi && r.routerMs == null -> Verdict.Router
            r.wifi && r.line?.up == false -> Verdict.LineDown
            r.internetMs == null -> Verdict.Provider
            r.dnsMs == null -> Verdict.Dns
            r.wifi && (r.routerMs ?: 0) > 80 -> Verdict.Router
            // تحت 6 ديسيبل يبدأ خط ADSL بالفصل المتكرر.
            r.wifi && troubled && (r.line?.downMargin ?: 99.0) < 6 -> Verdict.LineNoisy
            r.lossPercent >= 20 -> Verdict.Unstable
            r.internetMs > 250 -> Verdict.Slow
            r.mbps != null && r.mbps < 1 -> Verdict.Crawl
            else -> Verdict.Good
        }
    }

    /**
     * كل خادم له محاولات (null = فشل). إن سقط خادم كله وعمل غيره فهو محجوب أو معطل عند هذا المزود، فلا يُحسب فقدًا.
     */
    fun summarize(attempts: List<List<Int?>>): Pair<Int?, Int> {
        val alive = attempts.filter { host -> host.any { it != null } }
        if (alive.isEmpty()) return null to 100
        val all = alive.flatten()
        val times = all.filterNotNull().sorted()
        return times[times.size / 2] to (all.size - times.size) * 100 / all.size
    }
}
