package com.khaled.mawja.house

import android.app.Application
import android.content.Context
import android.util.AtomicFile
import com.khaled.mawja.AppStore
import com.khaled.mawja.Notes
import com.khaled.mawja.R
import com.khaled.mawja.ltr
import com.khaled.mawja.router.Phase
import com.khaled.mawja.router.RouterModel
import com.khaled.mawja.router.RouterState
import com.khaled.mawja.router.RouterWatch
import com.khaled.mawja.router.Skill
import com.khaled.mawja.router.Vault
import com.khaled.mawja.share.Members
import com.khaled.mawja.share.Notice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** بيانات البيت على القرص. نسخة واحدة للتطبيق كله: الشاشة وعمل الخلفية يكتبان معًا. */
object Houses {
    private val _state = MutableStateFlow<House?>(null)
    val state = _state.asStateFlow()
    private val lock = Mutex()

    private fun file(context: Context) = AtomicFile(File(context.applicationContext.filesDir, "house.json"))

    suspend fun load(context: Context): House = _state.value ?: lock.withLock { read(context) }

    private suspend fun read(context: Context): House = _state.value ?: withContext(Dispatchers.IO) {
        val file = file(context)
        val text = runCatching { file.readFully().decodeToString() }.getOrNull()
        val house = text?.let(House::read)
        // ملف تالف لا نكتب فوقه بصمت: نتركه جانبًا.
        if (text != null && house == null) runCatching { file.baseFile.copyTo(File(file.baseFile.path + ".bad"), overwrite = true) }
        (house ?: House()).also { _state.value = it }
    }

    suspend fun edit(context: Context, change: (House) -> House): House = lock.withLock {
        val next = change(read(context))
        withContext(Dispatchers.IO) {
            val file = file(context)
            val out = file.startWrite()
            try {
                out.write(next.write().encodeToByteArray())
                file.finishWrite(out)
            } catch (e: java.io.IOException) {
                file.failWrite(out)
                throw e
            }
        }
        _state.value = next
        next
    }
}

/** جولة واحدة: يقرأ العدّادات، ثم يقرر، ثم يمنع أو يسمح، ثم ينبّه. */
object Housekeeper {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** من الشاشة. تكمل ولو غادرها المستخدم: منع كُتب في الراوتر ولم يُسجّل عندنا لا يفتحه أحد. */
    fun now(context: Context, model: RouterModel): Job = scope.launch { round(context.applicationContext, model) }

    /** قبل نسيان الراوتر: نفتح كل ما منعناه، فلن نستطيع بعده. */
    fun release(context: Context, model: RouterModel, then: () -> Unit) = scope.launch {
        lock.withLock {
            val held = Houses.load(context).held
            val devices = model.state.value.devices.filter { it.mac in held && it.blocked }
            if (devices.isNotEmpty()) model.block(devices.associateWith { false })
            Houses.edit(context) { it.copy(held = emptySet()) }
        }
        withContext(Dispatchers.Main) { then() }
    }

    /** من الخلفية كل ربع ساعة. */
    suspend fun check(context: Context) {
        val house = Houses.load(context)
        if (!house.active || RouterWatch.busy || (!Vault(context).any() && house.linked.isEmpty())) return
        val model = RouterModel(context.applicationContext as Application)
        try {
            withTimeoutOrNull(120_000) { model.prepare() }
            round(context, model)
        } finally {
            model.end()
        }
    }

    suspend fun round(context: Context, model: RouterModel) = lock.withLock {
        val state = model.state.value
        val today = LocalDate.now()
        var house = Houses.load(context)
        if (house.linked.isNotEmpty()) house = phones(context, house, state, today)
        val ready = state.phase == Phase.Ready && !state.readOnly && (house.router.isEmpty() || house.router == model.key)
        if (ready) house = Houses.edit(context) { count(it, state, model.key, today.toEpochDay()) }
        if (ready && Skill.Block in state.skills) {
            val now = LocalTime.now()
            val moves = Rules.moves(house, state.devices.map { Rules.Seen(it.mac, it.blocked, it.ip != null && it.ip == state.myIp) }, today, now.hour * 60 + now.minute)
            // بلا سطر هذا الهاتف في القائمة لا نعرف من لا نمنعه.
            val safe = if (state.devices.any { it.ip != null && it.ip == state.myIp }) moves else moves.filterValues { !it }
            if (safe.isNotEmpty()) house = withContext(NonCancellable) {
                // نسجّل المنع قبل إرساله: إن انقطعنا في المنتصف نعرف أنه منّا فنفتحه لاحقًا.
                Houses.edit(context) { old -> old.copy(held = old.held + safe.filterValues { it }.keys) }
                val done = model.block(safe.mapKeys { (mac, _) -> state.devices.first { it.mac == mac } })
                Houses.edit(context) { old -> if (done == null) old else old.copy(held = old.held - safe.filter { (mac, blocked) -> (mac in done) != blocked }.keys) }
            }
        }
        val news = Rules.news(house, today)
        if (news.isNotEmpty()) {
            Houses.edit(context) { old -> old.copy(told = (old.told + news.map { it.key }).toList().takeLast(200).toSet()) }
            Notes.post(context, Notes.HOUSE, R.string.note_house, news.joinToString("\n") { line(context, house, it) })
        }
    }

    /** عدّادات الهواتف المرتبطة، ومعها نخبر كل هاتف كم بقي له. الهاتف النائم يُقرأ في الجولة التالية بلا ضياع. */
    private suspend fun phones(context: Context, house: House, state: RouterState, today: LocalDate): House {
        val store = AppStore(context)
        val members = Members(context)
        var next = house
        for (member in store.members.first().filter { one -> house.linked.any { it.id == one.id } }) {
            val person = next.owner(member.id)?.takeIf { it.limit > 0 }
            val notice = person?.let { Notice(it.allowance(Rules.start(it.every, today, next.renews)), next.used(it, today)) }
            val shared = members.read(member, notice) ?: continue
            if (shared.ip != member.ip || shared.port != member.port) store.editMembers { all -> all.map { if (it.id == member.id) member.at(shared) else it } }
            val mac = state.devices.firstOrNull { it.ip == shared.ip }?.mac
            next = Houses.edit(context) { old ->
                if (old.linked.none { it.id == member.id }) return@edit old
                old.take(member.id, shared.days).let { if (mac != null) it.link(member.id, mac) else it }.let { it.copy(names = it.names + (member.id to shared.name)) }
            }
        }
        return next
    }

    /**
     * ما قالته أرقام الراوتر في آخر قراءة. قراءة أقدم مما عددناه تُهمل: رقم أصغر من السابق يبدو كأن الراوتر أُعيد تشغيله.
     * قراءة بلا أي عدّاد لا تُعدّ بداية.
     */
    fun count(house: House, state: RouterState, router: String, day: Long): House {
        val names = house.copy(router = router, names = house.names + state.devices.mapNotNull { device -> state.nameOf(device)?.let { device.mac to it } })
        val counters = state.devices.filter { it.bytes != null }.associate { it.mac to it.bytes!! } + listOfNotNull(state.total?.let { Track.HOUSE to it })
        if (state.readAt <= house.at || counters.isEmpty()) return names
        // ضعف سرعة الخط، لأن السرعة قد ترتفع بين جولتين. وبلا خط معروف: 200 ميغابت.
        val rate = state.line?.downRate?.let { (it + (state.line.upRate ?: 0)) * 2_000L / 8 } ?: 25_000_000L
        val most = if (house.at == 0L) Long.MAX_VALUE else (state.readAt - house.at) / 1_000 * rate + 100_000_000
        return names.see(counters, day, most).copy(at = state.readAt)
    }

    private fun line(context: Context, house: House, news: Rules.News): String {
        val percent = ltr("${news.percent}%")
        if (news.name == null) return context.getString(if (news.percent == 100) R.string.note_plan_out else R.string.note_plan, percent)
        // «أوقفنا» فقط إن أوقفنا فعلًا.
        val cut = house.people.filter { it.name == news.name }.any { person -> house.held.any { house.key(it) in person.devices } }
        return context.getString(if (news.percent < 100) R.string.note_quota else if (cut) R.string.note_quota_cut else R.string.note_quota_out, news.name, percent)
    }
}
