package com.khaled.mawja.router

/**
 * إعداد واحد يؤثر في السرعة أو الثبات أو الأمان، مهما كان اسمه في الراوتر.
 * القيم نصوص موحدة بين كل الأنواع: المفاتيح ‎"on"/"off"‎، والأرقام أرقام لاتينية وحدها بالوحدة المكتوبة هنا.
 */
enum class Knob {
    // ---- لكل شبكة واي فاي ----
    /** قوة الإرسال بالمئة: 1–100. */ Power,
    /** ‏WMM: بلا هذا لا يعمل 802.11n. on/off. */ Wmm,
    /** on: قصير (Short GI، ‏400ns). off: طويل. */ ShortGi,
    /** ميلي ثانية. المعتاد 100. */ Beacon,
    /** بايت. المعتاد 2346 أو 2347، أي معطّل. */ Rts,
    /** بايت. المعتاد 2346، أي معطّل. */ Fragment,
    /** المعتاد 1 إلى 3. */ Dtim,
    /** on: الأجهزة لا ترى بعضها. */ Isolation,

    // ---- الإنترنت ----
    /** حجم الحزمة لاتصال الإنترنت بالبايت. */ Mtu,
    /** always: دائم. demand: ينقطع بلا استعمال. manual: بضغطة. */ Dial,
    /** سقف سرعة التنزيل الذي وضعه الراوتر بنفسه لكل البيت: كيلوبت، أو off. */ Cap,
    /** ترتيب الأولويات. on/off. */ Qos,
    /** ينقل الحمل من تردد مشوّش إلى سليم بلا فصل. on/off. */ Bitswap,
    /** يغيّر السرعة بلا فصل. on/off. */ Sra,

    // ---- الشبكة الداخلية ----
    /** عدد العناوين التي يوزعها. */ Pool,
    /** مدة العنوان بالثواني. */ Lease,

    // ---- الأمان ----
    Upnp, Firewall,
    /** off، أو عنوان الجهاز المكشوف كله للإنترنت. */ Dmz,
    /** يجيب من يفحصه من الإنترنت. on/off. */ Ping,

    // ---- الراوتر نفسه ----
    /** ثوانٍ منذ آخر تشغيل. للقراءة فقط. */ Uptime,
    /** عدّاد استهلاك كل جهاز. on/off. */ Statistics,
}

/**
 * ما قرأناه من إعداد واحد.
 * wifi: معرّف الشبكة ‎(RouterWifi.id)‎ إن كان لكل شبكة قيمتها.
 * choices: القيم الموحدة التي يقبلها هذا الراوتر. فارغة: أي رقم بين low وhigh.
 * writable: نعرف يقينًا كيف نكتبه هنا.
 */
data class Setting(
    val knob: Knob, val value: String, val wifi: String? = null,
    val writable: Boolean = false, val choices: List<String> = emptyList(), val low: Int? = null, val high: Int? = null,
)

data class Change(val knob: Knob, val value: String, val wifi: String? = null)
