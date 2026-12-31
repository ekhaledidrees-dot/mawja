package com.khaled.mawja.house

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

enum class Every { Day, Week, Month }

/** من البيت وأجهزته. limit بالبايت، وصفر بلا حد. الأوقات بالدقائق منذ منتصف الليل. */
data class Person(
    val id: String,
    val name: String,
    val devices: Set<String> = emptySet(),
    val limit: Long = 0,
    val every: Every = Every.Month,
    /** عند انتهاء الحصة: قطع الإنترنت عن أجهزته، أو تنبيه صاحب البيت فقط. */
    val cut: Boolean = true,
    val sleep: Pair<Int, Int>? = null,
    val paused: Boolean = false,
    /** زيادة لهذه الفترة وحدها، ويوم بدايتها. */
    val extra: Long = 0,
    val extraFrom: Long = 0,
) {
    fun allowance(start: Long) = limit + if (extraFrom == start) extra else 0
}

/** عدّاد جهاز: آخر رقم رأيناه، وما أضافه كل يوم. */
data class Track(val last: Long, val days: Map<Long, Long> = emptyMap()) {
    /** رقم أصغر من السابق يعني أن الراوتر أعاد عدّه من الصفر، فكل ما فيه جديد. */
    fun see(value: Long, day: Long, most: Long = Long.MAX_VALUE): Track {
        // أكثر مما يستطيع الخط سحبه منذ آخر نظرة ليس استهلاكًا، بل عدّاد قديم أو راوتر آخر.
        val more = (if (value >= last) value - last else value).takeIf { it <= most } ?: 0
        val next = if (more == 0L) days else days + (day to (days[day] ?: 0) + more)
        return Track(value, next.filterKeys { it > day - KEEP })
    }

    fun since(day: Long) = days.filterKeys { it >= day }.values.sum()

    companion object {
        const val KEEP = 70L
        const val HOUSE = "house"
    }
}

/** هاتف في البيت يشارك عدّاده. مفتاحه السري محفوظ خارج هذا الملف، لأن هذا يدخل النسخ الاحتياطي. */
data class Linked(val id: String, val mac: String? = null)

data class House(
    val people: List<Person> = emptyList(),
    /** باقة البيت كله بالبايت، ويوم تجددها من الشهر. */
    val plan: Long = 0,
    val renews: Int = 1,
    /** ما استُهلك منها قبل أن نبدأ العدّ، كما كتبه المستخدم، ويوم بداية تلك الفترة. */
    val spent: Long = 0,
    val spentFrom: Long = 0,
    val tracks: Map<String, Track> = emptyMap(),
    /** ما منعناه نحن. ما منعه المستخدم بيده لا نفتحه. */
    val held: Set<String> = emptySet(),
    val linked: List<Linked> = emptyList(),
    /** تنبيهات أُرسلت، كي لا تتكرر في الفترة نفسها. */
    val told: Set<String> = emptySet(),
    val names: Map<String, String> = emptyMap(),
    /** الراوتر الذي نعدّ منه. راوتر آخر بأرقامه يفسد العدّ. */
    val router: String = "",
    val at: Long = 0,
) {
    /** ما منعناه يبقي الجولات حية حتى نفتحه، ولو حُذف صاحبه. */
    val active get() = held.isNotEmpty() || plan > 0 || linked.isNotEmpty() || people.any { it.limit > 0 || it.sleep != null || it.paused || it.devices.isNotEmpty() }

    /** أول أرقام نراها للأجهزة تُحفظ ولا تُحسب: ما فيها قديم. وجهاز ظهر بعدها يبدأ عدّه من الصفر، فيُحسب كله. */
    fun see(counters: Map<String, Long>, day: Long, most: Long = Long.MAX_VALUE): House {
        val first = at == 0L || tracks.keys.none { key -> key != Track.HOUSE && linked.none { it.id == key } }
        return copy(
            tracks = tracks + counters.map { (key, value) ->
                val old = tracks[key]
                key to if (at == 0L || (old == null && (first || key == Track.HOUSE))) Track(value, old?.days.orEmpty()) else (old ?: Track(0)).see(value, day, most)
            },
        )
    }

    /** هاتف يشارك أيامه جاهزة. مجموع يوم لا ينقص: إلغاء الربط وإعادته يبدأ عدّه من جديد في منتصف اليوم. */
    fun take(id: String, days: Map<Long, Long>): House {
        val old = tracks[id]?.days.orEmpty()
        val all = (old.keys + days.keys).associateWith { maxOf(old[it] ?: 0, days[it] ?: 0) }
        return copy(tracks = tracks + (id to Track(0, all.filterKeys { it > (all.keys.maxOrNull() ?: 0) - Track.KEEP })))
    }

    /** هاتف يشارك عدّاده يُعرف باسمه عندنا لا بعنوانه، فلا يُحسب عدّاد الراوتر له مرة ثانية. */
    fun key(mac: String) = linked.firstOrNull { it.mac == mac }?.id ?: mac

    fun owner(key: String) = people.firstOrNull { key in it.devices }

    fun used(key: String, from: Long) = tracks[key]?.since(from) ?: 0

    /** يبقى الهاتف لصاحبه بعنوانه في الراوتر. */
    fun unlink(id: String): House {
        val mac = linked.firstOrNull { it.id == id }?.mac
        return copy(linked = linked.filter { it.id != id }, people = people.map { if (id in it.devices) it.copy(devices = it.devices - id + setOfNotNull(mac)) else it })
    }

    /** عرفنا عنوان هاتف مشارك: ما كان مسجلًا بعنوانه ينتقل إلى اسمه. */
    fun link(id: String, mac: String) = copy(
        linked = linked.map { if (it.id == id) it.copy(mac = mac) else if (it.mac == mac) it.copy(mac = null) else it },
        people = people.map { if (mac in it.devices) it.copy(devices = it.devices - mac + id) else it },
    )

    fun used(person: Person, today: LocalDate) = person.devices.sumOf { used(it, Rules.start(person.every, today, renews)) }

    fun write(): String = JSONObject()
        .put("plan", plan).put("renews", renews).put("spent", spent).put("spentFrom", spentFrom).put("at", at)
        .put("router", router).put("held", JSONArray(held)).put("told", JSONArray(told)).put("names", JSONObject(names))
        .put("linked", JSONArray(linked.map { JSONObject().put("id", it.id).put("mac", it.mac) }))
        .put("tracks", JSONObject(tracks.mapValues { (_, track) -> JSONObject().put("last", track.last).put("days", JSONObject(track.days.mapKeys { "${it.key}" })) }))
        .put(
            "people",
            JSONArray(
                people.map {
                    JSONObject().put("id", it.id).put("name", it.name).put("devices", JSONArray(it.devices)).put("limit", it.limit).put("every", it.every.name)
                        .put("cut", it.cut).put("from", it.sleep?.first).put("to", it.sleep?.second).put("paused", it.paused).put("extra", it.extra).put("extraFrom", it.extraFrom)
                },
            ),
        ).toString()

    companion object {
        /** null: ملف تالف. */
        fun read(text: String): House? = runCatching {
            val all = JSONObject(text)
            fun set(from: JSONObject, key: String) = from.getJSONArray(key).let { list -> List(list.length(), list::getString).toSet() }
            House(
                plan = all.getLong("plan"), renews = all.getInt("renews"), spent = all.optLong("spent"), spentFrom = all.optLong("spentFrom"), router = all.optString("router"), at = all.getLong("at"), held = set(all, "held"), told = set(all, "told"),
                names = all.getJSONObject("names").let { names -> names.keys().asSequence().associateWith(names::getString) },
                linked = all.getJSONArray("linked").let { list -> List(list.length(), list::getJSONObject) }
                    .map { Linked(it.getString("id"), if (it.has("mac")) it.getString("mac") else null) },
                tracks = all.getJSONObject("tracks").let { tracks ->
                    tracks.keys().asSequence().associateWith { key ->
                        val track = tracks.getJSONObject(key)
                        val days = track.getJSONObject("days")
                        Track(track.getLong("last"), days.keys().asSequence().associate { it.toLong() to days.getLong(it) })
                    }
                },
                people = all.getJSONArray("people").let { list -> List(list.length(), list::getJSONObject) }.map {
                    Person(
                        it.getString("id"), it.getString("name"), set(it, "devices"), it.getLong("limit"), Every.valueOf(it.getString("every")), it.getBoolean("cut"),
                        if (it.has("from")) it.getInt("from") to it.getInt("to") else null, it.getBoolean("paused"), it.getLong("extra"), it.getLong("extraFrom"),
                    )
                },
            )
        }.getOrNull()
    }
}

/** شخص جديد يأخذ معرّفًا، والجهاز لصاحب واحد. */
fun House.save(person: Person): House {
    val next = if (person.id.isEmpty()) person.copy(id = java.util.UUID.randomUUID().toString()) else person
    val others = people.map { if (it.id == next.id) next else it.copy(devices = it.devices - next.devices) }
    return copy(people = if (others.any { it.id == next.id }) others else others + next)
}

/** ما كتبه المستخدم أنه استُهلك يشمل ما عددناه قبل الآن. */
fun House.plan(size: Long, day: Int, spent: Long, today: LocalDate): House {
    val from = Rules.start(Every.Month, today, day)
    val counted = Rules.whole(copy(spent = 0), from)
    return copy(plan = size, renews = day, spent = (spent - counted).coerceAtLeast(0), spentFrom = from)
}

enum class Why { Paused, Sleep, Over }

/** قرارات الحصص وحدها، بلا أندرويد، لتُختبر. */
object Rules {
    /** أول يوم من الفترة الجارية. الأسبوع يبدأ السبت. */
    fun start(every: Every, today: LocalDate, renews: Int): Long = when (every) {
        Every.Day -> today
        Every.Week -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY))
        Every.Month -> month(today, renews)
    }.toEpochDay()

    /** شهر أقصر من يوم التجدد يتجدد في آخر أيامه. */
    private fun month(today: LocalDate, renews: Int): LocalDate {
        fun day(month: LocalDate) = month.withDayOfMonth(renews.coerceIn(1, month.lengthOfMonth()))
        val here = day(today)
        return if (today >= here) here else day(today.withDayOfMonth(1).minusMonths(1))
    }

    fun next(today: LocalDate, renews: Int): LocalDate =
        month(today, renews).withDayOfMonth(1).plusMonths(1).let { it.withDayOfMonth(renews.coerceIn(1, it.lengthOfMonth())) }

    fun asleep(sleep: Pair<Int, Int>?, minute: Int): Boolean = when {
        sleep == null || sleep.first == sleep.second -> false
        sleep.first < sleep.second -> minute in sleep.first until sleep.second
        else -> minute >= sleep.first || minute < sleep.second
    }

    /** السبب الذي يمنع هذا الشخص الآن. null: مسموح. */
    fun why(person: Person, used: Long, start: Long, minute: Int): Why? = when {
        person.paused -> Why.Paused
        asleep(person.sleep, minute) -> Why.Sleep
        person.cut && person.limit > 0 && used >= person.allowance(start) -> Why.Over
        else -> null
    }

    /** الدقائق حتى يتغيّر ما هو ممنوع: بداية نوم أو نهايته، أو يوم جديد. */
    fun untilNext(house: House, minute: Int): Int =
        (house.people.mapNotNull { it.sleep }.flatMap { listOf(it.first, it.second) } + 0).minOf { edge -> ((edge - minute - 1).mod(1_440)) + 1 }

    data class Seen(val mac: String, val blocked: Boolean, val mine: Boolean)

    /**
     * ما نغيّره في الراوتر الآن: true منع، false سماح.
     * لا نمنع هاتف صاحب البيت أبدًا، ولا نفتح ما منعه بيده.
     */
    fun moves(house: House, devices: List<Seen>, today: LocalDate, minute: Int): Map<String, Boolean> {
        val stop = house.people.filter { why(it, house.used(it, today), start(it.every, today, house.renews), minute) != null }.flatMap { it.devices }.toSet()
        return buildMap {
            for (device in devices) when {
                device.mine -> if (device.mac in house.held && device.blocked) put(device.mac, false)
                house.key(device.mac) in stop -> if (!device.blocked) put(device.mac, true)
                device.mac in house.held && device.blocked -> put(device.mac, false)
            }
        }
    }

    /** تنبيه عند 80% و100% من الحصة أو الباقة. المفتاح يمنع تكراره في الفترة نفسها. */
    data class News(val key: String, val name: String?, val percent: Int)

    fun news(house: House, today: LocalDate): List<News> {
        fun level(used: Long, limit: Long) = if (limit <= 0) null else if (used >= limit) 100 else if (used * 10 >= limit * 8) 80 else null
        val people = house.people.mapNotNull { person ->
            val start = start(person.every, today, house.renews)
            level(house.used(person, today), if (person.limit > 0) person.allowance(start) else 0)?.let { News("${person.id}:$it:$start:${person.allowance(start)}", person.name, it) }
        }
        val start = start(Every.Month, today, house.renews)
        val plan = level(whole(house, start), house.plan)?.let { News("house:$it:$start", null, it) }
        return (people + listOfNotNull(plan)).filter { it.key !in house.told }
    }

    /** استهلاك البيت كله: عدّاد الراوتر إن وُجد، وإلا مجموع ما نعرفه من الأجهزة. */
    fun whole(house: House, from: Long): Long = maxOf(house.used(Track.HOUSE, from), known(house, from)) + if (house.spentFrom == from) house.spent else 0

    fun known(house: House, from: Long): Long =
        house.tracks.filterKeys { it != Track.HOUSE && house.key(it) == it }.values.sumOf { it.since(from) }

    /** اليوم الذي تنتهي فيه الباقة بهذه السرعة. null: تكفي حتى التجدد، أو لا نعرف بعد. */
    fun runsOut(house: House, today: LocalDate): LocalDate? {
        val start = start(Every.Month, today, house.renews)
        val used = whole(house, start)
        // من بداية العدّ لا من بداية الشهر: من ثبّت التطبيق أمس لا نقسم استهلاكه على الشهر كله.
        val first = house.tracks.values.flatMap { it.days.keys }.filter { it >= start }.minOrNull() ?: return null
        val days = today.toEpochDay() - first + 1
        if (house.plan <= 0 || used <= 0 || used >= house.plan || days < 3) return null
        val out = today.plusDays((house.plan - used) / ((used - if (house.spentFrom == start) house.spent else 0) / days).coerceAtLeast(1))
        return out.takeIf { it < next(today, house.renews) }
    }
}
