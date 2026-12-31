package com.khaled.mawja.wifi

import androidx.annotation.StringRes
import com.khaled.mawja.Channels
import com.khaled.mawja.Format
import com.khaled.mawja.R
import com.khaled.mawja.Tuning
import com.khaled.mawja.WifiLink
import com.khaled.mawja.ltr
import com.khaled.mawja.router.Cipher
import com.khaled.mawja.router.Raising

enum class Group { Speed, Stability, Safety }

enum class Status { Bad, Weak, Unknown, Good }

/** نص بقيمه. ‏text فارغ: القيمة وحدها. */
data class Say(@param:StringRes val text: Int?, val args: List<String>) {
    constructor(@StringRes text: Int, vararg args: Any) : this(text as Int?, args.map { ltr("$it") })
    constructor(raw: String) : this(null, listOf(ltr(raw)))
}

/** ما يفعله الزر. */
enum class Fix(@param:StringRes val label: Int) {
    Rejoin(R.string.wc_fix_rejoin), Pick(R.string.wc_fix_pick), Router(R.string.wc_fix_router), Rooms(R.string.rooms), Vpn(R.string.stop_vpn),
    Portal(R.string.fix_portal), Wifi(R.string.wifi_settings), Battery(R.string.wc_fix_battery), Dns(R.string.wc_fix_dns),
    Bluetooth(R.string.wc_fix_bluetooth), Usage(R.string.wc_fix_usage),
}

/** ما ينقص لمعرفة بند. */
enum class Need(@param:StringRes val text: Int) { Nothing(R.string.wc_need_none), Net(R.string.wc_need_net), Location(R.string.wc_need_location), Control(R.string.wc_need_control), Router(R.string.wc_need_router), Log(R.string.wc_need_log) }

/** impact: كم يؤثر حين يسوء، من 100. */
enum class Item(val group: Group, val impact: Int, @param:StringRes val title: Int) {
    Internet(Group.Stability, 100, R.string.wc_internet),
    Signal(Group.Speed, 95, R.string.wc_signal),
    RouterLoss(Group.Stability, 92, R.string.wc_router_loss),
    Line(Group.Stability, 90, R.string.wc_line),
    NetLoss(Group.Stability, 88, R.string.wc_net_loss),
    DnsLost(Group.Stability, 87, R.string.wc_dns_lost),
    PrivateDns(Group.Stability, 86, R.string.wc_private_dns),
    Open(Group.Safety, 85, R.string.wc_open),
    Drops(Group.Stability, 82, R.string.wc_drops),
    Hops(Group.Stability, 80, R.string.wc_hops),
    Speed(Group.Speed, 79, R.string.wc_speed),
    RouterMs(Group.Speed, 78, R.string.wc_router_ms),
    Band(Group.Speed, 76, R.string.wc_band),
    Sticky(Group.Speed, 75, R.string.wc_sticky),
    NetLoaded(Group.Stability, 74, R.string.wc_net_loaded),
    RouterLoaded(Group.Stability, 72, R.string.wc_router_loaded),
    AirBusy(Group.Speed, 70, R.string.wc_air_busy),
    Retries(Group.Stability, 69, R.string.wc_retries),
    Crowd(Group.Speed, 68, R.string.wc_crowd),
    Overlap(Group.Speed, 66, R.string.wc_overlap),
    Cipher(Group.Safety, 65, R.string.wc_cipher),
    NetMs(Group.Speed, 64, R.string.wc_net_ms),
    Standard(Group.Speed, 63, R.string.wc_standard),
    NetJitter(Group.Stability, 60, R.string.wc_net_jitter),
    RouterJitter(Group.Stability, 59, R.string.wc_router_jitter),
    DnsMs(Group.Speed, 58, R.string.wc_dns_ms),
    Rx(Group.Speed, 56, R.string.wc_rx),
    Tx(Group.Speed, 55, R.string.wc_tx),
    Swing(Group.Stability, 54, R.string.wc_swing),
    Width(Group.Speed, 50, R.string.wc_width),
    Background(Group.Speed, 48, R.string.wc_background),
    Six(Group.Speed, 46, R.string.wc_six),
    Mtu(Group.Stability, 45, R.string.wc_mtu),
    Vpn(Group.Speed, 42, R.string.wc_vpn),
    Heat(Group.Speed, 40, R.string.wc_heat),
    Saved(Group.Stability, 38, R.string.wc_saved),
    Dhcp(Group.Stability, 36, R.string.wc_dhcp),
    DoubleNat(Group.Stability, 34, R.string.wc_double_nat),
    BtAudio(Group.Stability, 32, R.string.wc_bt_audio),
    Saver(Group.Speed, 30, R.string.wc_saver),
    Wps(Group.Safety, 28, R.string.wc_wps),
    Lease(Group.Stability, 25, R.string.wc_lease),
    Metered(Group.Speed, 24, R.string.wc_metered),
    Hidden(Group.Stability, 22, R.string.wc_hidden),
    Dfs(Group.Stability, 20, R.string.wc_dfs),
    Uptime(Group.Stability, 15, R.string.wc_uptime),
}

data class WifiFinding(
    val id: Item, val status: Status, val value: Say? = null, val advice: Say? = null, val fix: Fix? = null, val need: Need = Need.Nothing,
) {
    val group get() = id.group
    val title get() = id.title
}

enum class Overall(@param:StringRes val text: Int) { Great(R.string.wc_great), Fine(R.string.wc_fine), Poor(R.string.wc_poor), Partial(R.string.wc_partial) }

data class Changed(val id: Item, val was: WifiFinding, val now: WifiFinding)

/** من القياس إلى الحكم، بلا أندرويد. بند لا ينطبق على هذه الشبكة لا يُذكر، وبند لم يُعرف يُقال إنه لم يُعرف. */
object WifiAudit {
    fun of(f: WifiFacts): List<WifiFinding> {
        val all = Item.entries.mapNotNull { judge(it, f) }
        // انقطاع الإنترنت مشكلة واحدة، لا عشر: ما ينتظره يُقال إنه ينتظره.
        val cut = all.any { it.id == Item.Internet && it.status == Status.Bad }
        return all.map { if (cut && it.status == Status.Unknown && it.need == Need.Nothing && it.id in ONLINE) it.copy(need = Need.Net) else it }
            .sortedWith(compareBy({ it.status }, { -it.id.impact }))
    }

    private val ONLINE = setOf(
        Item.NetLoss, Item.NetMs, Item.NetJitter, Item.NetLoaded, Item.RouterLoaded, Item.Speed, Item.DnsMs, Item.DnsLost, Item.PrivateDns, Item.Mtu, Item.DoubleNat, Item.Background,
    )

    fun overall(list: List<WifiFinding>): Overall {
        fun unknown(item: Item) = list.none { it.id == item && it.status != Status.Unknown }
        return when {
            list.any { it.status == Status.Bad } -> Overall.Poor
            // بلا الإشارة ولا الطريق لا حكم على الواي فاي، ولو سلم كل ما عداهما.
            unknown(Item.Signal) || (unknown(Item.RouterLoss) && unknown(Item.NetLoss)) -> Overall.Partial
            list.any { it.status == Status.Weak } -> Overall.Fine
            else -> Overall.Great
        }
    }

    /** ما تبدّل حكمه بين فحصين. ما لم يُعرف في أحدهما لا يُقارن. */
    fun changed(before: List<WifiFinding>, after: List<WifiFinding>): List<Changed> = after.mapNotNull { now ->
        val was = before.firstOrNull { it.id == now.id } ?: return@mapNotNull null
        Changed(now.id, was, now).takeIf { was.status != now.status && was.status != Status.Unknown && now.status != Status.Unknown }
    }

    // ---- الحدود. مصدر كل حد في تعليقه، وما لا مصدر له فتقدير عملي.

    /** توثيق أندرويد: فوق ‎-73 (‏2.4) و‎-70 (‏5) يكتفي الهاتف بالشبكة ولا يبحث عن غيرها. */
    private fun enough(five: Boolean) = if (five) -70 else -73

    /** توثيق Meraki: نقطة أضعف من هذا على القناة نفسها لا تزاحم. */
    private const val HEARD = -82

    private fun judge(item: Item, f: WifiFacts): WifiFinding? {
        fun unknown(need: Need = Need.Nothing) = WifiFinding(item, Status.Unknown, need = need)
        fun good(value: Say? = null) = WifiFinding(item, Status.Good, value)
        fun weak(value: Say?, advice: Say?, fix: Fix? = null) = WifiFinding(item, Status.Weak, value, advice, fix)
        fun bad(value: Say?, advice: Say?, fix: Fix? = null) = WifiFinding(item, Status.Bad, value, advice, fix)

        /** حتى weak: سليم. حتى bad: ضعيف. وبعده سيئ. */
        fun grade(number: Int, weak: Int, bad: Int, value: Say, advice: Say?, fix: Fix? = null) = when {
            number <= weak -> good(value)
            number <= bad -> weak(value, advice, fix)
            else -> bad(value, advice, fix)
        }

        fun ms(number: Int) = Say("$number ms")
        fun yes(state: Boolean) = Say(if (state) R.string.wc_yes else R.string.wc_no)
        val air = if (f.located) Need.Nothing else Need.Location
        val around = f.points?.filter { it.dbm > HEARD && (f.ssid == null || it.ssid != f.ssid) }
        val better = f.points?.let { Tuning.betterChannel(it, f.ssid, f.channel) }
        val calmer = if (better != null) Say(R.string.wc_a_channel, better) else Say(R.string.wc_a_five)
        val slowDns = f.dnsAsked != null && f.dnsLost == f.dnsAsked

        return when (item) {
            // ---- الإشارة والوصل
            Item.Signal -> {
                val dbm = f.dbm ?: return unknown()
                val value = Say("$dbm dBm")
                when {
                    dbm >= -67 -> good(value)
                    dbm > enough(f.five == true) -> weak(value, Say(R.string.wc_a_closer), Fix.Rooms)
                    else -> bad(value, Say(R.string.wc_a_closer), Fix.Rooms)
                }
            }
            Item.Swing -> grade(f.swing ?: return unknown(), 10, 18, Say("${f.swing} dB"), Say(R.string.wc_a_swing), Fix.Rooms)
            Item.Tx -> rate(item, f.tx, f.maxTx)
            Item.Rx -> rate(item, f.rx, f.maxRx)
            Item.Standard -> when (f.standard) {
                null, 0 -> unknown()
                1 -> bad(Say(R.string.wc_old), Say(R.string.wc_a_modern), Fix.Router)
                4, 5, 6 -> good(Say(R.string.wc_generation, f.standard))
                8 -> good(Say(R.string.wc_generation, 7))
                else -> unknown()
            }
            Item.Band -> {
                val five = f.five ?: return unknown()
                val value = Say(Channels.bandLabel(f.frequency!!))
                if (five || f.phone5 == false) return good(value)
                if (f.points == null || f.ssid == null) return unknown(air)
                val faster = Tuning.fasterBand(f.points, WifiLink(f.ssid, f.dbm!!, f.frequency!!, 0, null)) ?: return good(value)
                // الاسم نفسه على النطاقين: لا شيء يُختار من القائمة، وإعادة الاتصال تلتقط الأسرع.
                if (faster.ssid == f.ssid) weak(value, Say(R.string.wc_a_band_same), Fix.Rejoin) else weak(value, Say(R.string.wc_a_band, faster.ssid), Fix.Pick)
            }
            Item.Sticky -> {
                val now = f.samples.lastOrNull() ?: return unknown()
                if (f.points == null || f.ssid == null || now.bssid == null) return unknown(air)
                val best = f.points.filter { it.ssid == f.ssid && it.bssid != now.bssid }.maxByOrNull { it.dbm }
                if (best == null || now.dbm > enough(f.five == true) || best.dbm < now.dbm + 10) good()
                else weak(Say("${best.dbm - now.dbm} dB"), Say(R.string.wc_a_sticky), Fix.Rejoin)
            }
            Item.Hops -> grade(f.hops ?: return unknown(), 0, 1, if (f.hops == 0) Say(R.string.wc_none) else Say("${f.hops}"), Say(R.string.wc_a_hops), Fix.Rooms)
            Item.Retries -> grade(f.retries ?: return unknown(if (f.controlled) Need.Nothing else Need.Control), 15, 30, Say("${f.retries}%"), calmer, Fix.Router)

            // ---- الهواء
            Item.Crowd -> {
                if (around == null || f.channel == null) return unknown(air)
                val same = around.count { it.channel == f.channel }
                grade(same, 2, 5, Say(R.string.wc_v_channel, f.channel!!, same), calmer, Fix.Router)
            }
            Item.Overlap -> {
                if (f.five == true) return null
                val mine = f.channel ?: return unknown()
                val value = Say(R.string.wc_v_on_channel, mine)
                if (mine !in listOf(1, 6, 11)) return weak(value, Say(R.string.wc_a_channel, better ?: around?.let(Channels::best24) ?: listOf(1, 6, 11).minBy { kotlin.math.abs(it - mine) }), Fix.Router)
                val near = (around ?: return unknown(air)).count { it.frequency < 3_000 && kotlin.math.abs(it.channel - mine) in 1..4 }
                grade(near, 1, 4, Say(R.string.wc_v_overlap, near), calmer, Fix.Router)
            }
            Item.AirBusy -> grade(f.airBusy ?: return unknown(air), 50, 75, Say("${f.airBusy}%"), calmer, Fix.Router)
            Item.Width -> {
                val width = f.width ?: return unknown(air)
                val value = Say("$width MHz")
                val crowd = around.orEmpty().count { it.frequency < 3_000 }
                when {
                    f.five == null -> unknown()
                    f.five == true && width == 20 -> weak(value, Say(R.string.wc_a_wider), Fix.Router)
                    f.five == false && width > 20 && crowd >= 2 -> weak(value, Say(R.string.wc_a_narrow), Fix.Router)
                    else -> good(value)
                }
            }
            Item.Dfs -> {
                if (f.five != true || f.frequency!! > 5_900) return null
                val value = Say(R.string.wc_v_on_channel, f.channel!!)
                if (f.frequency in 5_250..5_730) weak(value, Say(R.string.wc_a_dfs), Fix.Router) else good(value)
            }
            Item.Saved -> {
                if (f.saved == null) return unknown(if (f.controlled) Need.Nothing else Need.Control)
                if (f.points == null || f.ssid == null) return unknown(air)
                val rivals = f.saved.filter { name -> name != f.ssid && f.points.any { it.ssid == name && it.dbm > -80 } }
                if (rivals.isEmpty()) good(Say(R.string.wc_none)) else weak(Say("${rivals.size}"), Say(R.string.wc_a_saved, rivals.first()), Fix.Wifi)
            }

            // ---- الهاتف والراوتر
            Item.RouterMs -> grade(f.router?.median ?: return unknown(), 20, 80, ms(f.router!!.median!!), Say(R.string.wc_a_restart), Fix.Router)
            Item.RouterJitter -> grade(f.router?.jitter ?: return unknown(), 20, 50, ms(f.router!!.jitter!!), Say(R.string.wc_a_closer), Fix.Rooms)
            // راوتر لا يجيب ping أبدًا لا يعني أن كل شيء ضاع.
            Item.RouterLoss -> grade(f.router?.takeIf { it.times.isNotEmpty() }?.loss ?: return unknown(), 3, 10, Say("${f.router!!.loss}%"), Say(R.string.wc_a_air_loss), Fix.Rooms)
            Item.RouterLoaded -> grade(extra(f.routerLoaded, f.router?.median) ?: return unknown(), 60, 199, Say("+${extra(f.routerLoaded, f.router?.median)} ms"), Say(R.string.wc_a_air_loss), Fix.Rooms)

            // ---- الإنترنت
            Item.Internet -> when {
                f.portal == true -> bad(Say(R.string.wc_v_portal), null, Fix.Portal)
                f.validated == null -> unknown()
                f.validated == false -> bad(Say(R.string.wc_v_cut), Say(R.string.wc_a_cut), Fix.Router)
                f.netMs == null && f.dnsMs == null && f.mbps == null -> if (f.net != null) bad(Say(R.string.wc_v_cut), Say(R.string.wc_a_cut), Fix.Router) else unknown()
                else -> good(Say(R.string.wc_v_works))
            }
            Item.NetMs -> grade(f.netMs ?: return unknown(), 120, 250, ms(f.netMs!!), Say(if (f.vpn == true) R.string.wc_a_vpn else R.string.wc_a_provider), if (f.vpn == true) Fix.Vpn else null)
            Item.NetJitter -> grade(f.net?.jitter ?: return unknown(), 20, 50, ms(f.net!!.jitter!!), Say(R.string.wc_a_busy), Fix.Router)
            Item.NetLoss -> grade(f.netLoss ?: return unknown(), 3, 10, Say("${f.netLoss}%"), Say(if ((f.router?.loss ?: 0) > 3) R.string.wc_a_air_loss else R.string.wc_a_provider), if ((f.router?.loss ?: 0) > 3) Fix.Rooms else Fix.Router)
            Item.NetLoaded -> grade(extra(f.netLoaded, f.net?.median) ?: return unknown(), 60, 199, Say("+${extra(f.netLoaded, f.net?.median)} ms"), Say(R.string.wc_a_loaded), Fix.Router)
            Item.Speed -> {
                val speed = f.mbps ?: return unknown()
                val value = Say("${Format.mbps(speed)} Mbps")
                val line = f.line?.takeIf { it.up }?.downRate
                when {
                    speed < 1 -> bad(value, Say(R.string.wc_a_busy), Fix.Router)
                    // النسبة نفسها في «هل يمكن رفع السرعة؟».
                    line != null && speed * 1000 < line * 0.65 -> weak(value, Say(R.string.wc_a_lost_speed, "${Format.mbps(line / 1000.0)} Mbps"), Fix.Rooms)
                    speed < 3 -> weak(value, Say(R.string.wc_a_busy), Fix.Router)
                    else -> good(value)
                }
            }
            Item.Background -> {
                val kbps = f.idleKbps ?: return unknown()
                val value = Say("${Format.mbps(kbps / 1000.0)} Mbps")
                if (kbps > 500) weak(value, Say(R.string.wc_a_background), Fix.Usage) else good(value)
            }
            Item.DnsMs -> {
                val now = f.dnsMs ?: return unknown()
                val open = f.publicDnsMs
                val rival = open != null && open * 2 <= now && now - open >= 40
                val advice = if (rival) Say(R.string.wc_a_dns_faster) else Say(R.string.wc_a_dns_slow)
                // خادم الحجب اختاره صاحب الهاتف، فلا نقترح تركه.
                val fix = if (f.shielded) null else Fix.Router
                if (f.shielded && now <= 300) good(ms(now)) else grade(now, if (rival) 0 else 100, 300, ms(now), if (f.shielded) null else advice, fix)
            }
            Item.DnsLost -> {
                val asked = f.dnsAsked ?: return unknown()
                val lost = f.dnsLost ?: return unknown()
                // لا جواب من أي خادم: الإنترنت نفسه مقطوع، وله بنده.
                if (lost == asked && f.publicDnsMs == null && f.netMs == null) return unknown()
                val strict = !f.privateDns.isNullOrEmpty()
                grade(lost, 0, 1, Say(R.string.wc_v_of, lost, asked), Say(if (strict) R.string.wc_a_dns_private else R.string.wc_a_dns_slow), if (strict && slowDns) Fix.Dns else Fix.Router)
            }
            Item.PrivateDns -> when {
                f.privateDns == null -> unknown()
                f.privateDns.isEmpty() -> good(Say(R.string.wc_v_auto))
                slowDns && (f.publicDnsMs != null || f.netMs != null) -> bad(Say(f.privateDns), Say(R.string.wc_a_dns_private), Fix.Dns)
                f.dnsMs == null -> unknown()
                else -> good(Say(f.privateDns))
            }
            Item.Mtu -> {
                val mtu = f.mtu ?: return unknown()
                if (mtu < 1_400) weak(Say("$mtu"), Say(R.string.wc_a_mtu), Fix.Router) else good(Say("$mtu"))
            }
            Item.Six -> when (f.six) {
                null -> unknown()
                Six.Absent -> good(Say(R.string.wc_v_unused))
                Six.Works -> good(Say(R.string.wc_v_works))
                Six.Broken -> weak(Say(R.string.wc_v_cut), Say(R.string.wc_a_six), Fix.Router)
            }
            Item.Vpn -> when (f.vpn) { null -> unknown(); true -> weak(yes(true), Say(R.string.wc_a_vpn), Fix.Vpn); false -> good(yes(false)) }
            Item.DoubleNat -> when (f.doubleNat) { null -> unknown(); true -> weak(yes(true), Say(R.string.wc_a_double_nat), Fix.Router); false -> good(yes(false)) }
            Item.Dhcp -> when {
                f.dhcp == null || f.gateway == null -> unknown()
                f.dhcp != f.gateway -> weak(Say(f.dhcp), Say(R.string.wc_a_dhcp), Fix.Router)
                else -> good(Say(f.dhcp))
            }
            Item.Lease -> {
                val lease = f.lease ?: return unknown()
                val value = when {
                    lease < 0 -> Say(R.string.wc_v_endless)
                    lease < 7_200 -> Say(R.string.minutes, lease / 60)
                    lease < 172_800 -> Say(R.string.hours, lease / 3_600)
                    else -> Say(R.string.days, lease / 86_400)
                }
                if (lease in 0 until 3_600) weak(value, Say(R.string.wc_a_lease), Fix.Router) else good(value)
            }
            Item.Metered -> when (f.metered) { null -> unknown(); true -> weak(yes(true), Say(R.string.wc_a_metered), Fix.Wifi); false -> good(yes(false)) }
            Item.Drops -> grade(f.drops ?: return unknown(Need.Log), 0, 2, if (f.drops == 0) Say(R.string.wc_none) else Say("${f.drops}"), Say(R.string.wc_a_drops), Fix.Router)

            // ---- الأمان
            Item.Open -> when (f.open) { null -> unknown(air); true -> bad(yes(false), Say(R.string.wc_a_open), Fix.Router); false -> good(yes(true)) }
            Item.Cipher -> when (f.cipher) {
                null -> if (f.open == true) null else unknown(air)
                Cipher.Aes -> good(Say("AES"))
                Cipher.Mixed -> weak(Say("TKIP + AES"), Say(R.string.wc_a_cipher), Fix.Router)
                Cipher.Tkip -> bad(Say("TKIP"), Say(R.string.wc_a_cipher), Fix.Router)
                Cipher.Wep -> bad(Say("WEP"), Say(R.string.wc_a_cipher), Fix.Router)
            }
            Item.Wps -> when (f.wps) { null -> unknown(air); true -> weak(yes(true), Say(R.string.wc_a_wps), Fix.Router); false -> good(yes(false)) }
            Item.Hidden -> when (f.hidden) { null -> unknown(); true -> weak(yes(true), Say(R.string.wc_a_hidden), Fix.Router); false -> good(yes(false)) }

            // ---- الراوتر من الداخل، والهاتف نفسه
            Item.Line -> {
                val line = f.line ?: return unknown(Need.Router)
                if (!line.up) return bad(Say(R.string.wc_v_cut), Say(R.string.wc_a_line), Fix.Router)
                val margin = line.downMargin ?: return unknown()
                val value = Say("${Format.mbps(margin)} dB")
                when { margin < Raising.MARGIN -> bad(value, Say(R.string.wc_a_line), Fix.Router); margin < Raising.CALM -> weak(value, Say(R.string.wc_a_line), Fix.Router); else -> good(value) }
            }
            Item.Uptime -> {
                val days = (f.uptime ?: return unknown(Need.Router)) / 86_400
                val value = if (days > 0) Say(R.string.days, days) else Say(R.string.hours, f.uptime / 3_600)
                if (days >= 30) weak(value, Say(R.string.wc_a_restart), Fix.Router) else good(value)
            }
            Item.Saver -> when (f.saver) { null -> unknown(); true -> weak(yes(true), Say(R.string.wc_a_saver), Fix.Battery); false -> good(yes(false)) }
            Item.BtAudio -> when {
                f.btAudio == null || f.five == null -> unknown()
                f.btAudio && f.five == false -> weak(yes(true), Say(R.string.wc_a_bt), Fix.Bluetooth)
                else -> good(yes(f.btAudio))
            }
            Item.Heat -> when (f.heat) {
                null -> unknown()
                0, 1 -> good(Say(R.string.wc_v_normal))
                2 -> weak(Say(R.string.wc_v_hot), Say(R.string.wc_a_heat))
                else -> bad(Say(R.string.wc_v_hot), Say(R.string.wc_a_heat))
            }
        }
    }

    /** سرعة الوصل أمام أقصى ما يتفق عليه هذا الهاتف وهذا الراوتر. */
    private fun rate(item: Item, now: Int?, max: Int?): WifiFinding {
        if (now == null || max == null || max <= 0) return WifiFinding(item, Status.Unknown)
        val value = Say("$now / $max Mbps")
        val share = now * 100 / max
        val status = if (share >= 50) Status.Good else if (share >= 20) Status.Weak else Status.Bad
        return if (status == Status.Good) WifiFinding(item, status, value) else WifiFinding(item, status, value, Say(R.string.wc_a_closer), Fix.Rooms)
    }

    private fun extra(loaded: Int?, idle: Int?) = if (loaded == null || idle == null) null else (loaded - idle).coerceAtLeast(0)
}
