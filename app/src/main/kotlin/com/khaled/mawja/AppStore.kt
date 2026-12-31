package com.khaled.mawja

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.khaled.mawja.router.Seen
import com.khaled.mawja.router.Undo
import com.khaled.mawja.share.Member
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

enum class ThemeMode { System, Light, Dark }

/** قياس سابق. */
data class PastSpeed(val at: Long, val down: Double, val up: Double?, val wifi: Boolean, /** الشريحة ونوع شبكتها. */ val label: String = "") {
    fun write() = "$at;$down;${up ?: ""};$wifi;${label.filter { it != ';' && it != '\n' }}"

    companion object {
        fun read(line: String): PastSpeed? = line.split(';').takeIf { it.size in 4..5 }?.let {
            PastSpeed(it[0].toLongOrNull() ?: return null, it[1].toDoubleOrNull() ?: return null, it[2].toDoubleOrNull(), it[3] == "true", it.getOrElse(4) { "" })
        }
    }
}

data class AppState(
    val theme: ThemeMode = ThemeMode.System,
    val blocked: Set<String> = emptySet(),
    val plan: Plan = Plan(),
    val only: Only = Only(),
    val logging: Boolean = false,
    val outages: List<Outage> = emptyList(),
    /** رأى بطاقات التعريف. */
    val toured: Boolean = true,
)

// اسم الملف والمفاتيح عقد مع بيانات المستخدم: تغييرها في تحديث يعني ضياع ما حفظه.
private val Context.dataStore by preferencesDataStore(
    name = "app",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)
private val THEME = stringPreferencesKey("theme")
private val TOURED = booleanPreferencesKey("toured")
private val HOLDS = stringSetPreferencesKey("holds")
private val SPEEDS = stringPreferencesKey("speeds")
private val TRIAL = stringPreferencesKey("trial")
private val ROOMS = stringPreferencesKey("rooms")
private val SITES = booleanPreferencesKey("sites")
private val VPN = booleanPreferencesKey("vpn")
private val LOCKED = stringSetPreferencesKey("locked")
private val PIN = stringPreferencesKey("pin")
private val FORGOT = longPreferencesKey("forgot_uptime")
private val BOOT = intPreferencesKey("forgot_boot")
private val NAMES = stringSetPreferencesKey("device_names")
private val BLOCKED = stringSetPreferencesKey("blocked")
private val PLAN = stringPreferencesKey("plan")
private val ONLY = booleanPreferencesKey("only")
private val ONLY_ALLOWED = stringSetPreferencesKey("only_allowed")
private val ONLY_CUT = stringSetPreferencesKey("only_cut")
private val ONLY_BOOT = intPreferencesKey("only_boot")
private val LOGGING = booleanPreferencesKey("outage_log")
private val ROUTER_WATCH = booleanPreferencesKey("router_watch")
private val ROUTER_SEEN = stringPreferencesKey("router_seen")
private val OUTAGES = stringPreferencesKey("outages")
private val UNDO = stringPreferencesKey("router_undo")
private val MEMBERS = stringPreferencesKey("house_phones")

// ملف منفصل ومستثنى من النسخ الاحتياطي: هاتف جديد يجب ألا يقطع النت عن تطبيقات بصمت.
private val Context.blockStore by preferencesDataStore(
    name = "blocks",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class AppStore(private val context: Context) {
    val shield: Flow<Shield> = context.blockStore.data.map {
        Shield(it[SITES] == true, it[VPN] == true, it[LOCKED].orEmpty(), it[PIN].orEmpty(), it[FORGOT] ?: 0, it[BOOT] ?: 0)
    }

    suspend fun setShield(next: Shield) {
        context.blockStore.edit {
            it[SITES] = next.sites
            it[VPN] = next.vpn
            it[LOCKED] = next.apps
            it[PIN] = next.pin
            it[FORGOT] = next.forgotAt
            it[BOOT] = next.forgotBoot
        }
    }

    val plan: Flow<Plan> = context.blockStore.data.map { readPlan(it) }

    private fun readPlan(saved: Preferences) = saved[PLAN]?.let(Plan::read) ?: Plan()

    /** في خطوة واحدة: الفحص في الخلفية والمستخدم قد يكتبان معًا. */
    suspend fun editPlan(change: (Plan) -> Plan): Plan =
        readPlan(context.blockStore.edit { it[PLAN] = change(readPlan(it)).write() })

    val only: Flow<Only> = context.blockStore.data.map { readOnly(it) }

    private fun readOnly(saved: Preferences) =
        Only(saved[ONLY] == true, saved[ONLY_ALLOWED].orEmpty(), saved[ONLY_CUT].orEmpty(), saved[ONLY_BOOT] ?: -1)

    suspend fun setOnly(next: Only) {
        context.blockStore.edit {
            it[ONLY] = next.on
            it[ONLY_ALLOWED] = next.allowed
            it[ONLY_CUT] = next.cut
            it[ONLY_BOOT] = next.boot
        }
    }

    /** مراقبة الراوتر. تعمل منذ أول دخول ما لم يطفئها المستخدم. */
    val routerWatch: Flow<Boolean> = context.blockStore.data.map { it[ROUTER_WATCH] != false }

    suspend fun setRouterWatch(on: Boolean) {
        context.blockStore.edit { it[ROUTER_WATCH] = on }
    }

    val routerSeen: Flow<Seen> = context.blockStore.data.map { Seen.read(it[ROUTER_SEEN].orEmpty()) }

    suspend fun setRouterSeen(seen: Seen) {
        context.blockStore.edit { it[ROUTER_SEEN] = seen.write() }
    }

    /** مفاتيح هواتف البيت: هنا لأن هذا الملف خارج النسخ الاحتياطي. */
    val members: Flow<List<Member>> = context.blockStore.data.map { Member.readAll(it[MEMBERS].orEmpty()) }

    suspend fun editMembers(change: (List<Member>) -> List<Member>) {
        context.blockStore.edit { it[MEMBERS] = Member.write(change(Member.readAll(it[MEMBERS].orEmpty()))) }
    }

    val undo: Flow<Undo> = context.blockStore.data.map { Undo.read(it[UNDO].orEmpty()) }

    suspend fun setUndo(undo: Undo) {
        context.blockStore.edit { it[UNDO] = undo.write() }
    }

    val logging: Flow<Boolean> = context.blockStore.data.map { it[LOGGING] == true }

    suspend fun setLogging(on: Boolean) {
        context.blockStore.edit { it[LOGGING] = on }
    }

    private fun readOutages(saved: Preferences) = saved[OUTAGES].orEmpty().lines().mapNotNull(Outage::read)

    suspend fun editOutages(change: (List<Outage>) -> List<Outage>) {
        context.blockStore.edit { it[OUTAGES] = change(readOutages(it)).joinToString("\n", transform = Outage::write) }
    }

    /** آخر قياسات السرعة، الأحدث أولًا. */
    val speeds: Flow<List<PastSpeed>> = context.dataStore.data.map { saved -> saved[SPEEDS].orEmpty().lines().mapNotNull(PastSpeed::read) }

    suspend fun addSpeed(speed: PastSpeed) {
        context.dataStore.edit { it[SPEEDS] = (listOf(speed.write()) + it[SPEEDS].orEmpty().lines()).filter(String::isNotEmpty).take(20).joinToString("\n") }
    }

    /** مقارنة أوضاع جارية، وما يُعاد إليه الهاتف إن انقطعت. subId فارغ: انتهت. */
    suspend fun setTrial(subId: Int?, mode: NetMode) {
        context.dataStore.edit { if (subId == null) it.remove(TRIAL) else it[TRIAL] = "$subId=${mode.name}" }
    }

    suspend fun trial(): Pair<Int, NetMode>? = context.dataStore.data.first()[TRIAL]?.split('=')?.let { (id, name) -> (id.toIntOrNull() ?: return null) to (NetMode.entries.firstOrNull { it.name == name } ?: return null) }

    val rooms: Flow<List<Room>> = context.dataStore.data.map { saved -> saved[ROOMS].orEmpty().lines().mapNotNull(Room::read) }

    suspend fun addRoom(room: Room) {
        context.dataStore.edit { saved -> saved[ROOMS] = (saved[ROOMS].orEmpty().lines().mapNotNull(Room::read).filter { it.name != room.name } + room).takeLast(20).joinToString("\n", transform = Room::write) }
    }

    suspend fun clearRooms() {
        context.dataStore.edit { it.remove(ROOMS) }
    }

    /** أسماء أجهزة البيت بعنوان الجهاز. */
    val names: Flow<Map<String, String>> = context.dataStore.data.map { saved ->
        saved[NAMES].orEmpty().associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    /** اسم فارغ يعيد اسم الجهاز الأصلي. */
    suspend fun setName(mac: String, name: String) {
        context.dataStore.edit { saved ->
            val others = saved[NAMES].orEmpty().filterNot { it.startsWith("$mac=") }.toSet()
            saved[NAMES] = if (name.isBlank()) others else others + "$mac=$name"
        }
    }

    val state: Flow<AppState> = combine(context.dataStore.data, context.blockStore.data) { saved, blocks ->
        AppState(
            theme = ThemeMode.entries.find { it.name == saved[THEME] } ?: ThemeMode.System,
            blocked = blocks[BLOCKED].orEmpty(),
            plan = readPlan(blocks),
            only = readOnly(blocks),
            logging = blocks[LOGGING] == true,
            outages = readOutages(blocks),
            toured = saved[TOURED] == true,
        )
    }

    suspend fun setToured() {
        context.dataStore.edit { it[TOURED] = true }
    }

    /** اختيار المستخدم لكل شريحة، ما عدا التلقائي: نظام الهاتف قد يغيّره وحده، فنعيده. رقم الشريحة يخص هذا الهاتف، فلا يُنسخ احتياطيًا. */
    val holds: Flow<Map<Int, NetMode>> = context.blockStore.data.map { readHolds(it) }.distinctUntilChanged()

    private fun readHolds(saved: Preferences): Map<Int, NetMode> = saved[HOLDS].orEmpty().mapNotNull { line ->
        val mode = NetMode.entries.find { it.name == line.substringAfter('=') && it != NetMode.Auto }
        line.substringBefore('=').toIntOrNull()?.let { id -> mode?.let { id to it } }
    }.toMap()

    suspend fun setHold(subId: Int, mode: NetMode?) {
        context.blockStore.edit { saved ->
            val others = readHolds(saved) - subId
            saved[HOLDS] = (if (mode == null) others else others + (subId to mode)).map { "${it.key}=${it.value.name}" }.toSet()
        }
    }

    suspend fun setTheme(theme: ThemeMode) {
        context.dataStore.edit { it[THEME] = theme.name }
    }

    suspend fun setBlocked(packageName: String, blocked: Boolean) {
        context.blockStore.edit {
            val old = it[BLOCKED].orEmpty()
            it[BLOCKED] = if (blocked) old + packageName else old - packageName
        }
    }
}
