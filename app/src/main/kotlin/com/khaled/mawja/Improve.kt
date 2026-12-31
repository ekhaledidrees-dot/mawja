package com.khaled.mawja

import androidx.annotation.StringRes
import com.khaled.mawja.router.RouterModel
import com.khaled.mawja.router.Phase
import com.khaled.mawja.router.Inspect
import com.khaled.mawja.router.Kind
import com.khaled.mawja.router.Outside
import com.khaled.mawja.router.fixable
import kotlinx.coroutines.delay

/** ما فعله زر التحسين، بسطر واحد لكل خطوة. done: غيّرنا شيئًا. غير ذلك نصيحة لا يستطيعها التطبيق وحده. */
data class Step(@param:StringRes val text: Int, val value: String? = null, val done: Boolean = true)

data class Improvement(val before: CheckResult, val after: CheckResult, val steps: List<Step>)

/** قرار كل خطوة وحده، بلا أندرويد، ليُختبر. */
object Tuning {
    fun needsReconnect(r: CheckResult) =
        !r.portal && !r.vpn && (r.online && (r.internetMs == null || r.lossPercent >= 20 || (r.wifi && (r.routerMs ?: 0) > 80)))

    /**
     * تبديل القناة يقطع البيت كله لحظات، فلا نفعله إلا إن كانت القناة الجديدة أهدأ بالنصف على الأقل.
     * mine: عنوان شبكتنا، كي لا نحسب أنفسنا ازدحامًا.
     */
    fun betterChannel(points: List<AccessPoint>, ssid: String?, current: Int?): Int? {
        val others = points.filter { it.frequency in 2400..2500 && (ssid == null || it.ssid != ssid) }
        if (others.isEmpty()) return null
        val best = Channels.best24(others) ?: return null
        if (current == null || current == 0) return null // التلقائي يختار وحده.
        if (best == current) return null
        return best.takeIf { Channels.load(others, best) < Channels.load(others, current) / 2 }
    }

    /** الشبكة نفسها على 5 غيغاهرتز بإشارة تكفي. */
    fun fasterBand(points: List<AccessPoint>, link: WifiLink?): AccessPoint? {
        if (link?.ssid == null || link.frequency > 3000) return null
        return points.filter { it.frequency > 4900 && it.dbm > -68 && (it.ssid == link.ssid || it.ssid.startsWith(link.ssid)) }.maxByOrNull { it.dbm }
    }
}

/** زر واحد: يفحص، ويصلح ما يستطيع بالترتيب، ثم يفحص من جديد. كل خطوة مشروطة بعطل قيس فعلًا. */
class Improver(private val probe: Probe, private val guard: Guard) {
    suspend fun run(
        quality: () -> Quality,
        net: () -> NetState,
        points: () -> List<AccessPoint>,
        router: RouterModel?,
        busy: Boolean,
        onStage: (Int) -> Unit,
    ): Improvement {
        onStage(R.string.stage_check)
        val before = probe.check(quality())
        val steps = ArrayList<Step>()
        var now = before

        // خادم أسماء ثابت توقف عن الإجابة. لا نثبّت خادمًا جديدًا أبدًا: شبكة أخرى قد تمنعه فينقطع كل شيء.
        if (now.online && now.dnsMs == null && guard.repairNames()) {
            onStage(R.string.stage_dns)
            now = probe.check(quality())
            steps += Step(R.string.step_dns)
        }
        if (Tuning.needsReconnect(now) && !busy) {
            onStage(R.string.stage_reconnect)
            val wifi = now.wifi
            if (reconnect(net())) {
                val next = probe.check(quality())
                // بيانات الهاتف قد تحمل القياس الثاني وحدها، فلا يُقال إن الواي فاي تجدد.
                if (next.wifi == wifi && !Tuning.needsReconnect(next)) steps += Step(R.string.step_reconnected)
                now = next
            }
        }
        val link = net().link
        if (now.wifi && link != null) {
            val state = router?.state?.value
            if (state?.phase == Phase.Ready) {
                // ما يسرّع بلا أن يفصل جهازًا أو يطلب كلمة سر. الباقي ينتظر موافقة المستخدم في «إصلاح الكل».
                val quiet = Inspect.audit(state, Outside(points(), link)).findings
                    .filter { it.kind in setOf(Kind.Crowded, Kind.Wide, Kind.Legacy) && fixable(it, state.skills, state.parts) }
                if (quiet.isNotEmpty()) {
                    onStage(R.string.stage_channel)
                    // الراوتر يعيد تشغيل الواي فاي، والهاتف يعود إليه وحده.
                    if (router.tuneAll(quiet)) {
                        val left = Inspect.audit(router.state.value, Outside(points(), link)).findings.map { it.kind }
                        for (item in quiet.filter { it.kind !in left }) steps += when (item.kind) {
                            Kind.Crowded -> Step(R.string.step_channel, item.value)
                            Kind.Wide -> Step(R.string.step_width)
                            else -> Step(R.string.step_modern)
                        }
                    }
                }
            }
        }
        onStage(R.string.stage_recheck)
        val after = if (steps.any { it.done }) probe.check(quality()) else now
        return Improvement(before, after, steps)
    }

    private suspend fun reconnect(net: NetState): Boolean {
        val ok = if (net.onWifi) {
            // الواي فاي وحده: المكالمات وبيانات الهاتف لا تتأثر.
            Power.use { it.renewWifi() } == true
        } else {
            ModeSwitch.alone { Power.use { it.refresh(net.wifiOn, net.dataOn) } } == true
        }
        if (ok) for (wait in 1..25) {
            delay(1_000)
            if (if (net.onWifi) probe.onWifi else probe.online) break
        }
        return ok
    }
}
