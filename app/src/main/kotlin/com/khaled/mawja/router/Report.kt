package com.khaled.mawja.router

/** آخر ما سألناه الراوتر وما أجاب به، بلا محتوى ولا كلمات سر. يبقى في الذاكرة فقط. */
object Trace {
    private val lines = ArrayDeque<String>()

    @Synchronized
    fun add(line: String) {
        lines.addLast(line)
        while (lines.size > 150) lines.removeFirst()
    }

    @Synchronized
    fun all(): List<String> = lines.toList()
}

/** ملف يرسله المستخدم بنفسه ليُضاف دعم راوتره. تُمحى منه كلمات السر والأسماء قبل كتابته. */
object Report {
    private const val GONE = "***"
    private const val EACH = 40_000
    private const val ALL = 900_000

    private val private = "pass|pwd|psk|key|secret|preshared|user|account|ppp|serial|imei|imsi|iccid|msisdn|phone|token|sess|sid|cookie|ssid|loid|sn\\b"

    fun clean(text: String, secrets: List<String>): String {
        var out = text
        // ما كتبه المستخدم بكل صورة يظهر بها.
        for (secret in secrets.filter { it.length >= 3 }) {
            for (shape in listOf(secret, md5(secret), sha256(secret), base64(secret), Web.enc(secret))) out = out.replace(shape, GONE, ignoreCase = true)
        }
        out = Regex("""<input\b[^>]*>""", RegexOption.IGNORE_CASE).replace(out) { tag ->
            val hidden = Forms.attribute(tag.value, "type").equals("password", true) || Regex(private, RegexOption.IGNORE_CASE).containsMatchIn(Forms.attribute(tag.value, "name").orEmpty() + " " + Forms.attribute(tag.value, "id").orEmpty())
            if (hidden) Regex("""(\svalue\s*=\s*)("[^"]*"|'[^']*'|[^\s>]+)""", RegexOption.IGNORE_CASE).replace(tag.value) { it.groupValues[1] + "\"$GONE\"" } else tag.value
        }
        out = Regex("""([\w.\[\]"']*(?:$private)[\w.\[\]"']*\s*[=:,]\s*)("[^"\n]*"|'[^'\n]*')""", RegexOption.IGNORE_CASE).replace(out) { it.groupValues[1] + "\"$GONE\"" }
        // نصف العنوان يكفي لمعرفة الصانع، ولا يدل على الجهاز.
        out = Regex("""([0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2})([:-])[0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2}[:-][0-9A-Fa-f]{2}""").replace(out) { "${it.groupValues[1]}${it.groupValues[2]}xx${it.groupValues[2]}xx${it.groupValues[2]}xx" }
        // عنوان الإنترنت العام.
        return Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""").replace(out) { match ->
            val home = runCatching { Web.isHome(match.value) }.getOrDefault(false)
            if (home || match.value.startsWith("0.") || match.value.startsWith("255.")) match.value else "x.x.x.x"
        }
    }

    fun write(version: String, state: RouterState, family: String, pages: Map<String, String>, secrets: List<String>): String = buildString {
        appendLine("Mawja $version, Android ${android.os.Build.VERSION.SDK_INT}")
        appendLine("family=$family model=${state.model} phase=${state.phase} refused=${state.refused} skills=${state.skills}")
        appendLine("wifi=${state.wifi.size} devices=${state.devices.size} line=${state.line != null}")
        appendLine("\n== requests")
        Trace.all().forEach { appendLine(clean(it, secrets)) }
        for ((path, text) in pages) {
            if (length > ALL) break
            appendLine("\n== page $path (${text.length})")
            appendLine(clean(text, secrets).take(EACH))
        }
    }
}
