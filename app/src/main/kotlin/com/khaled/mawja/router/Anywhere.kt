package com.khaled.mawja.router

/** إعدادات لا مفتاح لها في Knob، لأنها حقول في RouterWifi وTune وLine. القيم أسماء Width وCipher وModulation نفسها. */
enum class Extra {
    /** ‏0: تلقائي. */ Channel,
    Width, Cipher,
    /** legacy: بلا 802.11n. mixed: القديم مع n وما بعده. modern: n وما بعده وحده. */ Mode,
    Wps, Hidden, Modulation,
}

/**
 * مكان إعداد واحد في صفحة راوتر لا نعرف نوعه.
 * what: ‏Knob أو Extra. field: اسم الحقل، أو ‎#id إن كان بلا اسم. raw: القيمة الموحدة، ثم ما يكتبه الراوتر مكانها. فارغة: الرقم كما هو.
 */
data class Spot(
    val what: Enum<*>, val value: String, val path: String, val field: String, val kind: Kind, val raw: Map<String, String> = emptyMap(),
    val low: Int? = null, val high: Int? = null,
    /** تردد 5 حين يقوله اسم الحقل أو الصفحة. */
    val five: Boolean = false,
) {
    enum class Kind { Input, Select, Radio, Checkbox, Text }

    /** القيم التي يعرف point كيف يضعها. */
    fun accepts(value: String) = kind != Kind.Text && if (raw.isEmpty()) value.toIntOrNull()?.let { it in (low ?: 0)..(high ?: Int.MAX_VALUE) } == true else value in raw

    /** null لما ليس في Knob. لا نكتبه بأنفسنا أبدًا: المستخدم يضغط حفظ في صفحة راوتره. */
    val setting get() = (what as? Knob)?.let { Setting(it, value, choices = raw.keys.toList(), low = low, high = high) }
}

/**
 * يفهم صفحات أي راوتر من نماذجها: اسم الحقل، والمكتوب بجانبه، وخياراته، وقيمته. لا يكفي واحد منها إن خالفه آخر.
 * الغائب خير من الخطأ: قيمة قد تبدلها جافاسكربت بعد التحميل لا تُذكر.
 */
object Anywhere {
    fun read(pages: Map<String, String>): List<Spot> {
        val outside = Script(pages.filterKeys(::isScript).values.joinToString("\n"), "")
        val found = pages.filterKeys { !isScript(it) && !Regex("help|glossary|wizard", RegexOption.IGNORE_CASE).containsMatchIn(it.substringBefore('?').substringAfterLast('/')) }
            .flatMap { (path, html) -> if (Regex("<(?:input|select)\\b", RegexOption.IGNORE_CASE).containsMatchIn(html)) Page(path, html, outside).spots() else emptyList() }
        // حقلان لإعداد واحد بقيمتين: لا نعرف أيهما يعمل الآن، مثل MTU لكل نوع اتصال.
        return found.groupBy { it.first.what to it.first.five }.values
            .filter { same -> same.distinctBy { it.first.value }.size == 1 }
            .map { same -> same.maxBy { it.second }.first } + listOfNotNull(uptime(pages.filterKeys { !isScript(it) }.values))
    }

    private fun isScript(path: String) = path.substringBefore('?').endsWith(".js", true)

    private fun uptime(pages: Collection<String>): Spot? = pages.asSequence().filter { it.contains("up", true) && it.contains("time", true) }.flatMap(Forms::rows)
        .filter { it.size >= 2 && Regex("(?i)(?:system |router |device )?up ?time\\W*").matches(it[0]) }
        .firstNotNullOfOrNull { row -> seconds(row.drop(1).joinToString(" ")) }?.let { Spot(Knob.Uptime, "$it", "", "", Spot.Kind.Text) }

    private fun seconds(text: String): Long? {
        fun part(name: String) = text.find1("(\\d+)\\s*$name")?.toLong()
        val clock = Regex("""(\d+):(\d{2}):(\d{2})""").find(text)?.destructured?.let { (h, m, s) -> h.toLong() * 3600 + m.toLong() * 60 + s.toLong() }
        val parts = listOf(part("d(?:ay)?s?\\b") to 86_400L, part("h(?:our|r)?s?\\b") to 3600L, part("m(?:in(?:ute)?)?s?\\b") to 60L, part("s(?:ec(?:ond)?)?s?\\b") to 1L).filter { it.first != null }
        if (clock == null && parts.isEmpty()) return null
        return ((clock ?: 0) + parts.sumOf { it.first!! * it.second }).takeIf { it > 0 }
    }

    // ---- التوجيه في صفحة الراوتر نفسها ----

    fun open(spot: Spot, base: String) = base.trimEnd('/') + "/" + spot.path.trimStart('/')

    /**
     * يفتح صفحة الإعداد من داخل صفحة الراوتر المفتوحة: كثير من الصفحات القديمة تعمل داخل إطارها وحده، وتعود إلى الأولى إن فُتحت منفردة.
     * الجواب: frame أو page.
     */
    fun go(spot: Spot) = """
        (function (path) {
          var best = null, most = 0;
          (function look(view) {
            for (var i = 0; i < view.frames.length; i++) {
              try { var one = view.frames[i], size = one.innerWidth * one.innerHeight; if (/main|content|right|basefrm/i.test(one.name)) size *= 100; one.document.body; look(one); if (size > most) { most = size; best = one; } } catch (e) {}
            }
          })(window);
          if (best && most * 3 > window.innerWidth * window.innerHeight) { best.location.href = path; return 'frame'; }
          window.location.href = path;
          return 'page';
        })(${quote("/" + spot.path.trimStart('/'))})
        """.trimIndent()

    /**
     * يضع القيمة في الحقل ويحيطه بخط، ولا يحفظ شيئًا: زر الحفظ للمستخدم وحده.
     * الجواب: ok، أو missing (لا حقل ظاهرًا أو قيمة لا يعرفها)، أو locked (الراوتر أقفل الحقل الآن).
     */
    fun point(spot: Spot, value: String): String {
        if (!spot.accepts(value)) return "'missing'"
        return """
        (function (name, wanted, kind, path) {
          $FRAMES
          function shown(node) { return node && node.getClientRects().length > 0 && node.ownerDocument.defaultView.getComputedStyle(node).visibility !== 'hidden'; }
          function find(doc) {
            var all = name.charAt(0) === '#' ? [doc.getElementById(name.slice(1))] : list(doc.getElementsByName(name));
            return all.filter(function (field) {
              if (!field) return false;
              var type = field.tagName === 'SELECT' ? 'Select' : field.tagName !== 'INPUT' ? '' : { radio: 'Radio', checkbox: 'Checkbox', text: 'Input', number: 'Input', tel: 'Input' }[field.type];
              // حقل مخفي وغلافه ظاهر: قائمة رسمها الراوتر فوق الأصلية.
              return type === kind && (kind !== 'Radio' || field.value === wanted) && (shown(field) || shown(field.parentElement));
            })[0];
          }
          var all = docs(document, []);
          var home = all.filter(function (doc) { return doc.location && (doc.location.pathname + doc.location.search).indexOf(path) === 0; });
          var field = home.concat(all).map(find).filter(Boolean)[0];
          if (!field) return 'missing';
          var box = shown(field) ? field : field.parentElement;
          box.style.outline = '4px solid #ff9800';
          box.style.outlineOffset = '3px';
          box.scrollIntoView({ block: 'center' });
          if (field.disabled || field.readOnly) return 'locked';
          var option = null;
          if (kind === 'Select') {
            option = list(field.options).filter(function (one) { return one.value === wanted; })[0];
            if (!option) return 'missing';
            if (option.disabled) return 'locked';
          }
          var view = field.ownerDocument.defaultView, form = view.HTMLFormElement.prototype, xhr = view.XMLHttpRequest.prototype;
          var old = [form.submit, form.requestSubmit, xhr.send, view.fetch];
          function stop(event) { event.preventDefault(); event.stopImmediatePropagation(); }
          function fire(names) { names.forEach(function (one) { field.dispatchEvent(new view.Event(one, { bubbles: true })); }); }
          // بعض الصفحات تحفظ أو تعيد التحميل فور التغيير: لا نوقظ حدثًا كهذا، ونمنع الإرسال إلى أن تنتهي أحداثنا.
          function risky(code, deep) {
            return /submit|location|\.cgi|\.reload|reboot/i.test(code) || (deep > 0 && (code.match(/[\w$]+(?=\s*\()/g) || []).some(function (one) { return typeof view[one] === 'function' && !/native code/.test(view[one]) && risky(String(view[one]), deep - 1); }));
          }
          var acts = [field, field.form, field.parentElement].some(function (node) {
            return node && ['onclick', 'onchange', 'oninput', 'onblur'].some(function (one) { return risky(node.getAttribute(one) || '', 2); });
          });
          form.submit = form.requestSubmit = xhr.send = function () {};
          if (view.fetch) view.fetch = function () { return new view.Promise(function () {}); };
          view.addEventListener('submit', stop, true);
          try {
            if (kind === 'Checkbox' || kind === 'Radio') {
              var on = kind === 'Radio' || wanted === 'on';
              if (field.checked !== on) { if (acts) field.checked = on; else field.click(); }
              field.checked = on;
            } else {
              if (option) option.selected = true;
              else Object.getOwnPropertyDescriptor(view.HTMLInputElement.prototype, 'value').set.call(field, wanted);
              if (!acts) fire(option ? ['input', 'change'] : ['keydown', 'input', 'keyup', 'change']);
            }
          } finally {
            form.submit = old[0]; form.requestSubmit = old[1]; xhr.send = old[2]; if (old[3]) view.fetch = old[3];
            view.removeEventListener('submit', stop, true);
          }
          return (option ? option.selected : kind === 'Input' ? field.value === wanted : field.checked === (kind === 'Radio' || wanted === 'on')) ? 'ok' : 'locked';
        })(${quote(spot.field)}, ${quote(spot.raw[value] ?: value)}, '${spot.kind}', ${quote(spot.path.substringBefore('?').let { if (it.startsWith('/')) it else "/$it" })})
        """.trimIndent()
    }

    /** ما عدا الحروف والأرقام يُكتب رمزًا: لا شيء من اسم الحقل يخرج من النص. */
    private fun quote(text: String) = text.map { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_') it.toString() else "\\u%04x".format(it.code) }.joinToString("", "'", "'")

    private const val FRAMES = """
          function list(nodes) { return Array.prototype.slice.call(nodes); }
          function docs(doc, out) {
            out.push(doc);
            var frames = doc.defaultView ? doc.defaultView.frames : [];
            for (var i = 0; i < frames.length; i++) { try { docs(frames[i].document, out); } catch (e) {} }
            return out;
          }"""

    private const val LIVE = "<!--mawja-live-->"

    /**
     * صورة الصفحة المفتوحة الآن بعد أن ملأتها جافاسكربت: كل حقل بقيمته الحقيقية، بلا المخفي ولا كلمات السر. قراءة فقط.
     * تُعطى لـ seen ثم read، وهي أصدق وأوفى من الصفحة الخام.
     */
    const val LOOK = """
        (function () {
          $FRAMES
          return docs(document, []).map(function (doc) {
            if (!doc.documentElement || !doc.location) return '';
            var copy = doc.documentElement.cloneNode(true), real = list(doc.querySelectorAll('input,select')), mine = list(copy.querySelectorAll('input,select'));
            real.forEach(function (field, i) {
              var twin = mine[i], wrap = field.parentElement;
              if (!twin) return;
              if (/^(password|hidden|submit|button|image|reset|file)$/.test(field.type) || !(field.getClientRects().length || (wrap && wrap.getClientRects().length))) { twin.remove(); return; }
              if (field.disabled) twin.setAttribute('disabled', ''); else twin.removeAttribute('disabled');
              if (field.tagName === 'SELECT') list(twin.options).forEach(function (one, n) { if (n === field.selectedIndex) one.setAttribute('selected', ''); else one.removeAttribute('selected'); });
              else if (/^(radio|checkbox)$/.test(field.type)) { if (field.checked) twin.setAttribute('checked', ''); else twin.removeAttribute('checked'); }
              else twin.setAttribute('value', field.value);
            });
            list(copy.querySelectorAll('script,style,svg,noscript')).forEach(function (node) { node.remove(); });
            return doc.location.pathname + doc.location.search + '\n$LIVE' + copy.outerHTML;
          }).filter(Boolean).join('\u0001');
        })()"""

    /** جواب LOOK بعد فك JSON عنه. */
    fun seen(look: String): Map<String, String> = look.split('\u0001').filter { '\n' in it }.associate { it.substringBefore('\n') to it.substringAfter('\n') }

    // ---- الحقول ----

    private class Option(val text: String, val value: String, val chosen: Boolean)

    private class Field(
        val kind: Spot.Kind, val name: String, val id: String, val value: String?, val options: List<Option>, val before: String, val disabled: Boolean, val order: Int,
        /** ما في الخلية السابقة، حين يكون before في خلية الحقل نفسها. */
        val cell: String = "",
    ) {
        var after = ""
        var own = ""
        /** ‏wlBeaconPeriod ثم wl_beacon_period. */
        val key = name.ifEmpty { id }.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').lowercase()
        val labels get() = listOf(own, before, if (kind == Spot.Kind.Checkbox) after else "").filter { it.isNotEmpty() }
    }

    private class Page(val path: String, html: String, val outside: Script) {
        val live = html.startsWith(LIVE)
        val script by lazy { Script(scripts.toString(), html) }
        private val scripts = StringBuilder()
        val fields = parse(html)
        val file = path.substringBefore('?').lowercase()

        /** يمشي في الصفحة مرة واحدة: النص الذي قبل كل حقل في صفه هو اسمه عند المستخدم. */
        private fun parse(html: String): List<Field> {
            val out = ArrayList<Field>()
            val names = HashMap<String, String>() // ‏<label for>
            val cells = ArrayList<String>()
            val text = StringBuilder()
            var last: Field? = null // آخر حقل، ما دام ما بعده يخصه.
            var near = false // لم نخرج من خلية آخر حقل.
            var target: String? = null
            var at = 0
            var order = 0

            fun flush() {
                val cell = clean(text.toString())
                text.clear()
                if (target != null) names.merge(target!!, cell) { a, b -> "$a $b".trim() }
                val owner = last
                if (cell.none { it.isLetter() || it == UNREAD }) {
                    if (near && owner != null && owner.after.isEmpty() && cell.any(Char::isDigit)) owner.after = cell // الحدود وحدها.
                    return
                }
                if (owner != null && owner.after.isEmpty()) {
                    // ما بعد الحقل في خليته يخصه هو، لا الحقل التالي. وبعد خليته: اسم مربع بلا اسم، أو وحدة رقم.
                    val mine = near || (owner.kind == Spot.Kind.Checkbox && owner.before.isEmpty())
                    if (mine || (owner.kind == Spot.Kind.Input && cell.length < 40 && !cell.endsWith(':'))) owner.after = cell
                    if (mine) return
                }
                cells += cell
            }

            fun add(field: Field) {
                out += field
                last = field
                near = true
                cells.clear()
            }

            while (true) {
                val open = html.indexOf('<', at)
                if (open < 0) break
                text.append(html, at, open)
                if (html.startsWith("<!--", open)) {
                    at = html.indexOf("-->", open + 4).let { if (it < 0) html.length else it + 3 }
                    continue
                }
                val close = end(html, open)
                if (close < 0) {
                    at = open + 1
                    continue
                }
                at = close + 1
                val tag = html.substring(open + 1, close)
                when (val name = tag.takeWhile { it.isLetterOrDigit() || it == '/' }.lowercase()) {
                    "script", "style" -> {
                        val stop = html.indexOf("</$name", at, true).let { if (it < 0) html.length else it }
                        if (name == "script") {
                            scripts.append(html, at, stop).append("\n;\n")
                            // قد يكتب هنا اسم الحقل: موجود ولا نقرأه.
                            if (WRITES.containsMatchIn(html.substring(at, stop))) text.append(UNREAD)
                        }
                        at = html.indexOf('>', stop).let { if (it < 0) html.length else it + 1 }
                    }
                    "input", "select" -> {
                        val type = if (name == "select") "select" else Forms.attribute(tag, "type")?.trim()?.lowercase() ?: "text"
                        val kind = when (type) { "select" -> Spot.Kind.Select; "radio" -> Spot.Kind.Radio; "checkbox" -> Spot.Kind.Checkbox; "text", "number", "tel", "" -> Spot.Kind.Input; else -> null }
                        val inside = if (name == "select") html.indexOf("</select", at, true).let { if (it < 0) at else it } else at
                        val key = Forms.attribute(tag, "name").orEmpty().trim()
                        val id = Forms.attribute(tag, "id").orEmpty().trim()
                        val hidden = Regex("display\\s*:\\s*none", RegexOption.IGNORE_CASE).containsMatchIn(tag)
                        val gone = (hidden && !live) || type == "hidden"
                        if (kind != null && !gone && (key.isNotEmpty() || id.isNotEmpty())) {
                            // نص في السطر نفسه بين مربعين يخص الأول.
                            val between = clean(text.toString())
                            val beside = last != null && last.kind == Spot.Kind.Checkbox && last.after.isEmpty() && last.before.isEmpty() && between.isNotEmpty()
                            if (last?.after?.isEmpty() == true) last.after = between
                            val before = if (beside) "" else between.takeIf { cell -> cell.any { it.isLetter() || it == UNREAD } } ?: cells.lastOrNull().orEmpty()
                            text.clear()
                            add(
                                Field(
                                    kind, key, id, Forms.attribute(tag, "value"),
                                    if (name == "select") options(html.substring(at, inside)) else listOf(Option("", Forms.attribute(tag, "value") ?: "on", flag(tag, "checked"))),
                                    before, flag(tag, "disabled"), order++, cells.lastOrNull().orEmpty(),
                                ),
                            )
                        } else if (kind == null && type != "hidden") {
                            flush()
                        }
                        at = inside
                    }
                    "label" -> {
                        flush()
                        target = Forms.attribute(tag, "for")
                    }
                    "/label" -> {
                        flush()
                        target = null
                    }
                    "tr", "table", "form", "fieldset", "h1", "h2", "h3", "h4", "legend", "ul", "textarea" -> {
                        flush()
                        last = null
                        near = false
                        cells.clear()
                    }
                    "td", "th", "/td", "/th", "div", "/div", "p", "/p", "br", "br/", "li", "/li", "dt", "dd", "/tr", "/h1", "/h2", "/h3", "/h4", "/legend", "/table" -> {
                        flush()
                        near = false
                        if (last != null && last.after.isNotEmpty() && last.kind != Spot.Kind.Radio) last = null
                    }
                }
            }
            flush()
            for (field in out) names[field.id]?.let { if (field.id.isNotEmpty()) field.own = it }
            return radios(out)
        }

        /** أزرار الاختيار التي تحمل اسمًا واحدًا حقل واحد. النص بعد الزر، إلا إن بقي الأخير بلا نص فهو قبله. */
        private fun radios(all: List<Field>): List<Field> = all.filter { it.kind != Spot.Kind.Radio } +
            all.filter { it.kind == Spot.Kind.Radio && it.name.isNotEmpty() }.groupBy { it.name }.map { (_, group) ->
                val first = group[0]
                val behind = group.last().after.isEmpty() && group.last().own.isEmpty() && group.none { it.own.isNotEmpty() }
                Field(
                    Spot.Kind.Radio, first.name, "", null,
                    group.map { Option(it.own.ifEmpty { if (behind) it.before else it.after }, it.value ?: "on", it.options[0].chosen) },
                    if (behind) first.cell else first.before, group.all { it.disabled }, first.order,
                )
            }

        /** خيارات تكتبها جافاسكربت لا نعرف أيها كُتب. */
        private fun options(inner: String) = if (WRITTEN.containsMatchIn(inner)) emptyList() else OPTION.findAll(inner).map { match ->
            val text = clean(match.groupValues[2])
            Option(text, Forms.attribute(match.groupValues[1], "value") ?: text, flag(match.groupValues[1], "selected"))
        }.toList()

        // ---- القيمة الحالية ----

        /** القيمة كما يرسلها المتصفح، و‎"on"/"off"‎ للمربع. null: غير مؤكدة. */
        fun current(field: Field): String? {
            if (field.disabled) return null
            if (field.kind != Spot.Kind.Radio && fields.count { it !== field && it.name == field.name && it.id == field.id && it.kind == field.kind } > 0) return null
            val sets = if (live) emptyList() else {
                val names = listOf(field.name, field.id).filter(String::isNotEmpty).distinct()
                if (names.any { outside.sets(it).isNotEmpty() }) return null
                names.flatMap(script::sets)
            }
            val chosen = field.options.singleOrNull { it.chosen }?.value
            if (sets.isEmpty()) return when (field.kind) {
                Spot.Kind.Input -> field.value?.trim()?.takeIf(String::isNotEmpty)
                Spot.Kind.Checkbox -> if (chosen != null) "on" else "off".takeIf { live || (field.name.isNotEmpty() && fields.any { other -> other.options.any { it.chosen } }) }
                else -> chosen
            }
            if (sets.any { it.value == null }) return null
            // قيمة وضعها الراوتر في متغير. الثابتة بجانبها بديل حين تكون خارج الحدود.
            val given = sets.filter { it.given }.ifEmpty { sets.takeIf { it.size == 1 && it[0].plain } ?: return null }
            val value = given.map { it.what to it.value }.distinct()
            if (field.kind == Spot.Kind.Radio) {
                if (given.any { it.what != "checked" || it.index == null }) return null
                val on = given.filter { it.value in TRUE }.mapNotNull { field.options.getOrNull(it.index!!)?.value }.distinct()
                if (on.size == 1) return on[0]
                return if (on.isEmpty() && field.options.size == 2 && given.map { it.index }.distinct().size == 1) field.options.getOrNull(1 - given[0].index!!)?.value else null
            }
            val (what, set) = value.singleOrNull() ?: return null
            return when {
                field.kind == Spot.Kind.Checkbox -> if (what != "checked") null else if (set in TRUE) "on" else "off"
                what == "value" && field.kind == Spot.Kind.Select -> set?.takeIf { new -> field.options.any { it.value == new } }
                what == "value" -> set
                what == "selectedIndex" -> set?.toIntOrNull()?.let(field.options::getOrNull)?.value
                else -> null
            }
        }

        // ---- المعنى ----

        /** كل إعداد وجدناه، ودرجة الثقة: 2 حين يتفق الاسم والمكتوب بجانبه. */
        fun spots(): List<Pair<Spot, Int>> {
            val guest = Regex("guest|wds|repeater|hotspot|ipv?6|vpn|radvd|tunnel").containsMatchIn(file)
            val found = if (guest) emptyList() else fields.flatMap { field ->
                RULES.mapNotNull { rule -> rule.score(field, file).takeIf { it > 0 }?.let { score -> rule.spot(this, field)?.let { it to score } } }
            }
            return found + listOfNotNull(pool(), cap(), dmz()).map { it to 2 }
        }

        fun spot(what: Enum<*>, field: Field, value: String, raw: Map<String, String> = emptyMap(), low: Int? = null, high: Int? = null) =
            Spot(what, value, path, field.name.ifEmpty { "#" + field.id }, field.kind, raw, low, high, FIVE.containsMatchIn(field.key) || FIVE.containsMatchIn(file.substringAfterLast('/')))

        /** عنوان البداية وعنوان النهاية. */
        private fun pool(): Spot? {
            if (!Regex("dhcp|lan").containsMatchIn(file + fields.joinToString(" ") { it.key })) return null
            fun one(edge: String): Field? = fields.filter { field ->
                field.kind == Spot.Kind.Input && !Regex("6|port|time|hour|filter|guest").containsMatchIn(field.key) &&
                    Regex("(?:dhcp|pool|ip|addr|lan)\\w*$edge|$edge\\w*(?:dhcp|pool|ip|addr)").containsMatchIn(field.key) &&
                    (unread(field) || field.labels.any { Regex("(?i)\\b(?:$edge(?:ing)?)\\b").containsMatchIn(it) || Regex("(?i)pool|range").containsMatchIn(it) })
            }.singleOrNull()
            val first = one("start") ?: return null
            val last = one("end") ?: return null
            val from = current(first) ?: return null
            val to = current(last) ?: return null
            val base = from.substringBeforeLast('.', "")
            if (base != to.substringBeforeLast('.', "") || (base.isNotEmpty() && !Router.isIp(from))) return null
            val start = from.substringAfterLast('.').toIntOrNull() ?: return null
            val size = (to.substringAfterLast('.').toIntOrNull() ?: return null) - start + 1
            if (start !in 1..254 || size !in 1..254) return null
            val sizes = (listOf(20, 50, 100, 150, 200, 255 - start, size)).filter { start + it <= 255 && it > 0 }.distinct().sorted()
            return spot(Knob.Pool, last, "$size", sizes.associate { "$it" to (if (base.isEmpty()) "" else "$base.") + (start + it - 1) })
        }

        /** تحديد السرعة: المفتاح ومعه سقف التنزيل. */
        private fun cap(): Spot? {
            val switch = fields.singleOrNull { field -> field.kind != Spot.Kind.Input && field.labels.any { CAP.matches(core(it)) } } ?: return null
            val raw = onOff(switch)
            val value = raw.entries.firstOrNull { it.value == current(switch) }?.key ?: return null
            if (value == "off") return spot(Knob.Cap, switch, "off", raw.filterKeys { it == "off" })
            val down = fields.singleOrNull { field -> field.kind == Spot.Kind.Input && field.labels.any { DOWN.matches(core(it)) } && Regex("kbps|kb/s", RegexOption.IGNORE_CASE).containsMatchIn(field.after + field.before) } ?: return null
            return current(down)?.toIntOrNull()?.takeIf { it > 0 }?.let { spot(Knob.Cap, switch, "$it", raw.filterKeys { key -> key == "off" }) }
        }

        private fun dmz(): Spot? {
            val switch = fields.singleOrNull { field ->
                val named = Regex("(?:^|_)dmz(?:_?(?:enabled?|en|active|host|status))?$|^enable_?dmz$").containsMatchIn(field.key)
                field.kind != Spot.Kind.Input && (field.labels.any { DMZ.matches(core(it)) } || (named && unread(field)))
            } ?: return null
            val raw = onOff(switch).ifEmpty { return null }
            val off = raw.filterKeys { it == "off" }
            if (raw.entries.firstOrNull { it.value == current(switch) }?.key == "off") return spot(Knob.Dmz, switch, "off", off)
            val address = fields.singleOrNull { it.kind == Spot.Kind.Input && it.order > switch.order && Regex("ip|addr|host|dmz").containsMatchIn(it.key) && "mask" !in it.key } ?: return null
            return current(address)?.takeIf { current(switch) != null && Router.isIp(it) && it != Router.NONE }?.let { spot(Knob.Dmz, switch, it, off) }
        }
    }

    // ---- القواعد ----

    /** name: في اسم الحقل. label: كل المكتوب بجانبه بعد حذف الحشو. bad: في أي منهما أو في اسم الصفحة. value: القيمة وخياراتها. */
    private class Rule(val what: Enum<*>, name: String, label: String, bad: String = "", val value: Page.(Field, Enum<*>) -> Spot?) {
        private val name = Regex(name)
        private val label = Regex(label)
        private val bad = Regex(bad.ifEmpty { "guest" } + "|guest|wds|ipv?6|vpn|(?:^|_)log(?:_|s|$)")

        fun score(field: Field, file: String): Int {
            val named = name.containsMatchIn(field.key)
            val labels = field.labels.map(::core)
            val told = labels.any(label::matches)
            if (!named && !told) return 0
            if (bad.containsMatchIn(field.key) || labels.any(bad::containsMatchIn) || bad.containsMatchIn(file.substringAfterLast('/'))) return 0
            return if (named && told) 2 else if (told || unread(field)) 1 else 0
        }

        fun spot(page: Page, field: Field) = page.value(field, what)
    }

    /** رقم مكتوب باليد بين حدين. */
    private fun number(low: Int, high: Int): Page.(Field, Enum<*>) -> Spot? = { field, what ->
        // الحدود التي يكتبها الراوتر بجانب الحقل أدق من المعتاد.
        val told = Regex("(\\d{1,4})\\s*(?:-|~|\\.\\.|to)\\s*(\\d{1,4})").find(field.after + " " + field.before)?.destructured?.let { (a, b) -> a.toInt() to b.toInt() }?.takeIf { it.first < it.second && it.first >= low && it.second <= high }
        if (field.kind != Spot.Kind.Input) null
        else current(field)?.toIntOrNull()?.takeIf { it in low..high }?.let { spot(what, field, "$it", low = told?.first ?: low, high = told?.second ?: high) }
    }

    private val switch: Page.(Field, Enum<*>) -> Spot? = { field, what -> choose(field, what, onOff(field)) }

    /** قائمة أو أزرار: read يعطي القيمة الموحدة لكل خيار، أو null لما لا نفهمه. */
    private fun pick(least: Int = 2, read: (Option, List<Option>) -> String?): Page.(Field, Enum<*>) -> Spot? = { field, what ->
        val raw = LinkedHashMap<String, String>()
        val now = if (field.kind == Spot.Kind.Select || field.kind == Spot.Kind.Radio) current(field) else null
        for (option in field.options) read(option, field.options)?.let { if (option.value == now || it !in raw) raw[it] = option.value }
        if (raw.size < least) null else choose(field, what, raw)
    }

    private fun Page.choose(field: Field, what: Enum<*>, raw: Map<String, String>): Spot? {
        val now = current(field) ?: return null
        if (raw.values.distinct().size != raw.size || field.options.count { it.value == now } > 1) return null
        return raw.entries.firstOrNull { it.value == now }?.let { spot(what, field, it.key, raw) }
    }

    private fun onOff(field: Field): Map<String, String> {
        // «عطّل الجدار» و«احجب»: الاختيار يعني العكس.
        val reverse = field.labels.any { NOT.containsMatchIn(it) } || (unread(field) && Regex("(?:^|_)(?:disable|block|forbid|ignore|discard)").containsMatchIn(field.key))
        fun turn(map: Map<String, String>) = if (reverse) map.entries.associate { (if (it.key == "on") "off" else "on") to it.value } else map
        if (field.kind == Spot.Kind.Checkbox) return turn(mapOf("on" to "on", "off" to "off"))
        if (field.kind == Spot.Kind.Input) return emptyMap()
        val told = field.options.map { option ->
            val text = option.text.lowercase().trim(' ', '.', ':', '\u00a0')
            when {
                ON.matches(text) -> "on"
                OFF.matches(text) -> "off"
                // الكلمة تكتبها جافاسكربت، والقيمة نفسها كلمة. الواحد والصفر لا يكفيان إلا مع اسم يقول «تفعيل».
                text.any { it.isLetter() } -> null
                ON.matches(option.value.lowercase()) || (option.value == "1" && ENABLE.containsMatchIn(field.key)) -> "on"
                OFF.matches(option.value.lowercase()) || (option.value == "0" && ENABLE.containsMatchIn(field.key)) -> "off"
                else -> null
            } to option.value
        }
        val on = told.filter { it.first == "on" }
        val off = told.filter { it.first == "off" }
        return if (on.size == 1 && off.size == 1) turn(mapOf("on" to on[0].second, "off" to off[0].second)) else emptyMap()
    }

    private val RULES = listOf(
        Rule(Knob.Beacon, "beacon|(?:^|_)bcn(?:_|$)", "beacon(?: interval| period| value)*|сигнальный интервал", value = number(20, 1000)),
        Rule(Knob.Rts, "(?:^|_)rts(?:_|$|thr|tre|val)", "(?:cts ?/ ?)?(?:rts|ртс)(?: ?/ ?cts)?(?: threshold| value| length)*|порог rts", "rtsp", number(1, 2347)),
        Rule(Knob.Fragment, "(?:^|_)frag(?:ment|mentation)?(?:_|$|thr|tre|len)", "frag(?:ment|mentation)?(?: threshold| length| value)*|порог фрагментации|seuil de fragmentation", "dyn|qos|dfrag", number(256, 2347)),
        Rule(Knob.Dtim, "(?:^|_)dtim", "dtim(?: interval| period| value)*|интервал dtim", value = number(1, 255)),
        Rule(Knob.Wmm, "(?:^|_)(?:wmm|wme)(?:_?(?:enabled?|en|sel|active|support|capable))*(?:_\\w?\\dg(?:_\\d)?)?$", "(?:wmm|wme|wi-?fi multi-?media)(?: qos)?", "ack|apsd|dls", switch),
        Rule(Knob.ShortGi, "short_?gi|(?:^|_)sgi(?:_|$)|guard|(?:^|_)gi(?:_|$)", "short gi|sgi|(?:short )?guard interval|gi", "extension") { field, what ->
            if (field.kind == Spot.Kind.Checkbox) switch(this, field, what)
            else pick { option, _ -> val text = option.text.lowercase(); if (Regex("short|400|auto").containsMatchIn(text)) "on" else if (Regex("long|800").containsMatchIn(text)) "off" else onOff(field).entries.firstOrNull { it.value == option.value }?.key }(this, field, what)
        },
        Rule(Knob.Isolation, "isolat|wlan\\w*partition|(?:^|_)separat", "(?:(?:ap|client|clients|station|sta|user) )?(?:isolat(?:ion|ed|e)|partition|separat(?:ion|or))|изоляция (?:клиентов|точки доступа)|установить изолированную точку доступа|عزل الأجهزة|isolation (?:ap|des clients)|ap izolasyonu", "(?:^|_)m?bssid|vlan|(?:^|_)lan", switch),
        Rule(Knob.Power, "(?:tx|out|trans|transmit)_?power|power_?(?:mode|level)|wl\\w*_power|^select_power$", "(?:transmit|transmission|tx|output|rf|radio) power(?: control| level| adjustment)*|мощность передачи|puissance d emission", "saving|save|button|led") { field, what ->
            pick { option, _ -> val text = option.text.lowercase()
                text.find1("^(\\d{1,3})(?:\\.\\d+)? ?%")?.takeIf { it.toInt() in 1..100 }
                    ?: when { Regex("^(?:high|full|max(?:imum)?|высокая)$").matches(text) -> "100"; Regex("^(?:middle|medium|mid|normal|средняя)$").matches(text) -> "50"; Regex("^(?:low|низкая)$").matches(text) -> "25"; Regex("^min(?:imum)?$").matches(text) -> "10"; else -> null } }(this, field, what)
        },
        Rule(Knob.Mtu, "(?:^|_)mtu(?:_|$|\\d)", "(?:(?:wan|internet|manual|pppoe|ppp) )?mtu(?: size| value)*|размер mtu", "(?:^|_)(?:lan|br|bridge\\w*|eth\\w*|ath\\w*|tun\\w*|gre|pptpd?|l2tpd?|adv|link|client|server|usb|mode|auto|enable|type)(?:_|\\d|$)|mru|tunnel|networking|туннель", number(576, 1500)),
        Rule(Knob.Dial, "demand|(?:^|_)dod$|dial|link_?(?:type|mode)|connect_?(?:mode|type|select)|conn_?(?:mode|type)", "(?:(?:wan|internet|ppp|pppoe) )?(?:connection|connect|reconnect|dial|dial-up)(?: mode| type)?|connection trigger|режим подключения", "ip_?mode|idle") { field, what ->
            pick { option, _ -> val text = option.text.lowercase()
                when { "demand" in text || "по требованию" in text -> "demand"; "manual" in text || "вручную" in text -> "manual"; Regex("always|continuous|keep ?alive|connect automatic|auto-?connect|автоматически|постоянно|всегда").containsMatchIn(text) && "demand" !in text -> "always"; else -> null } }(this, field, what)
        },
        Rule(Knob.Qos, "^(?:enable_?)?qos(?:_?(?:enabled?|en|active|engine_enabled|status|sw))?$", "(?:(?:internet|wan) )?qos(?: engine| access)?|quality of service(?: qos)?", "atm|rule|port|wmm|wls|wlan|wireless|alwan|shaping", switch),
        Rule(Knob.Bitswap, "bit_?swap", "(?:bit ?swap(?:ping)?)(?: enable)?", value = switch),
        Rule(Knob.Sra, "(?:^|_)sra(?:_|$)", "sra|seamless rate adapt\\w*(?: sra)?", value = switch),
        Rule(Knob.Pool, "pool_?(?:count|size)|dhcp_?num|(?:max|num)_?dhcp", "(?:(?:dhcp|ip|ip address) )*pool (?:count|size)|(?:maximum )?number of (?:dhcp )?(?:users|clients)|maximum dhcp (?:users|clients)", value = number(1, 254)),
        Rule(Knob.Lease, "lease(?:_?time)?", "(?:(?:dhcp|address|client|ip) )*leased? time(?: span)?|время аренды|срок аренды", "remain|static|preferred|pre_?life") { field, what -> lease(field, what) },
        Rule(Knob.Upnp, "^(?:wan_|en(?:able)?_)?upnp(?:_?(?:enabled?|en|active|status|switch))?$", "upnp(?: igd)?|universal plug (?:and|&|n) play(?: upnp)?(?: upnp)?", "auto|port|config|advert|period", switch),
        Rule(Knob.Firewall, "^(?:enable_?|disable_?|wan_)?(?:fw|firewall|spi)(?:_?(?:enabled?|en|active|protect\\w*|type_radio))?(?:_x)?$", "(?:(?:spi|ipv4|internet|nat) )*firewall(?: protection)?|spi|брандмауэр|межсетевой экран|جدار الحماية|pare-feu|güvenlik duvarı", "log|rule|schedule|dos|port|public", switch),
        Rule(Knob.Ping, "misc_ping|wan_?ping|ping_?(?:from_?)?wan|rsp_?to_?ping|(?:^|_)block_wan$|icmp_wan$", "(?:.*\\b(?:ping|icmp)\\b.*\\b(?:wan|internet|remote|outside)\\b.*|.*\\b(?:wan|internet)\\b.*\\b(?:ping|icmp)\\b.*|anonymous internet requests?|отвечать на пинг-запросы из wan)", "ipv?6|flood|count|size|timeout|lpr|address") { field, what ->
            if (field.kind != Spot.Kind.Select) switch(this, field, what)
            else pick { option, _ -> val text = option.text.lowercase(); if (Regex("\\bwan\\b|^(?:allow|accept|enabled?|on|разрешить)$").containsMatchIn(text)) "on" else if (Regex("^(?:disabled?|deny|drop|block|off|lan|отклонить)$").matches(text)) "off" else null }(this, field, what)
        },
        Rule(Knob.Statistics, "(?:traffic|ip|flow)_?stat\\w*_?(?:enable|en|switch)", "(?:(?:traffic|ip|host) )?statistics", "interval|refresh", switch),
        Rule(Extra.Channel, "chan(?:nel)?(?:_|\\d|$)|channel_?(?:id|select)", "(?:(?:control|radio|standard|2\\.4 ?ghz|5 ?ghz) )?channel(?: number| selection| id| no)?|канал|القناة|canal|kanal", "ext|side|width|bw|band|scan|vpi|analog|dfs") { field, what ->
            val auto = fields.filter { it.kind == Spot.Kind.Checkbox && (Regex("auto\\w*chan").containsMatchIn(it.key) || it.labels.any { label -> Regex("(?i)auto\\w* channel").containsMatchIn(label) }) }
            if (field.kind != Spot.Kind.Select || auto.any { current(it) != "off" }) null
            else pick(5) { option, _ -> channel(option.text.lowercase()) }(this, field, what)
        },
        Rule(Extra.Width, "(?:channel|chan|chn)_?(?:width|bw|band)|(?:^|_)bw(?:_\\w?\\dg)?$|(?:^|_)band_?width(?:_\\dg)?$|bw_cap", "(?:channel )?(?:band ?width|width)|ширина канала|largeur de(?: bande du)? canal|عرض القناة|kanal genişliği", "qos|bwm|ext|up|down|rate") { field, what ->
            pick { option, _ -> val text = option.text.lowercase().replace(" ", "")
                when { Regex("(?:auto)?20(?:mhz)?[/+]40(?:mhz)?(?:[/+]80(?:mhz)?)?(?:auto)?|auto(?:matic)?(?:20/40(?:/80)?mhz)?|автоматически|авто").matches(text) -> Width.Auto.name; Regex("20(?:mhz)?(?:only)?").matches(text) -> Width.W20.name; Regex("40(?:mhz)?(?:only)?").matches(text) -> Width.W40.name; else -> null } }(this, field, what)
        },
        Rule(Extra.Mode, "mode|(?:^|_)802|standard", "(?:(?:network|radio|2\\.4 ?ghz|5 ?ghz) )?mode|802\\.11(?: mode)?|network|режим(?: wifi| беспроводной сети| работы)?", "protection|security|auth|wps|width|op_?mode|operation") { field, what ->
            pick { option, all -> mode(option, all) }(this, field, what)
        },
        Rule(Extra.Cipher, "cipher|crypto|encr|tkip|algo", "(?:(?:wpa2?|wpa2?-psk|wpa/wpa2|wpa/wpa2-psk|psk|data) )*(?:encryption|cipher|encryptation|шифрование)(?: type| method| mode| algorithm)?|шифрование wpa", "ipsec|openvpn|pptp|mppe|ph1|ph2|manual|wep") { field, what ->
            pick { option, _ -> val text = option.text.lowercase(); val aes = "aes" in text || "ccmp" in text
                if (aes && "tkip" in text) Cipher.Mixed.name else if (aes) Cipher.Aes.name else if ("tkip" in text) Cipher.Tkip.name else if (Regex("auto(?:matic)?").matches(text)) Cipher.Mixed.name else null }(this, field, what)
                ?.takeIf { Cipher.Aes.name in it.raw }
        },
        Rule(Extra.Wps, "^(?:enable_?|wl_?|wlan_?)?wps(?:_?(?:enabled?|en|active|func|status))?$|^endis_wps$|wls_wps_enabled|^use_?wps", "wps|wi-?fi protected setup(?: wps)?", "pin|button|method|state", switch),
        Rule(Extra.Hidden, "hid(?:e|den)_?(?:e?ssid)|e?ssid_?hid|(?:^|_)ssid_?(?:broad\\w*|bc)|broadcast_?ssid|(?:^|_)wl\\w*_closed$|^broadcast$", "(?:hide|hidden) (?:e?ssid|wireless|network name)|(?:e?ssid|name) (?:broadcast|visibility)|broadcast (?:e?ssid|name)|visibility|hide|скрыть ssid|إخفاء (?:اسم )?الشبكة|masquer (?:le )?ssid|ssid gizle", "wps") { field, what ->
            hidden(field)?.let { choose(field, what, it) }
        },
        Rule(Extra.Modulation, "modul|adsl|dsl|line|standard", ".*(?:mode|modulation|standard|type|line)", "annex_?type") { field, what ->
            pick { option, _ -> val text = option.text.lowercase().replace(Regex("[\\s._-]"), "")
                when { Regex("auto(?:sync-?up|syncup|select|matic)?|multimode").matches(text) -> Modulation.Auto.name; Regex("(?:adsl2\\+|adsl2plus|g?9925)(?:only)?").matches(text) -> Modulation.Adsl2Plus.name; Regex("adsl2(?:only)?").matches(text) -> Modulation.Adsl2.name; Regex("gdmt(?:only)?").matches(text) -> Modulation.GDmt.name; else -> null } }(this, field, what)
                ?.takeIf { Modulation.Adsl2Plus.name in it.raw && Modulation.GDmt.name in it.raw }
        },
    )

    private fun channel(text: String): String? = when {
        Regex("auto.*|авто.*").matches(text) -> "0"
        else -> (text.find1("\\bch(?:annel)?[ -]?0*(\\d{1,3})\\b") ?: text.find1("^0*(\\d{1,3})(?:\\s*[-(].*)?$"))?.takeIf { (it.toInt() in 1..14) || (it.toInt() in 36..165) }
    }

    /** الأحرف بعد 802.11، أو وحدها مثل «b/g/n». كلمة «Mixed» وحدها تعني ما يعرفه الراوتر كله. */
    private fun mode(option: Option, all: List<Option>): String? {
        fun letters(text: String): Set<String>? {
            val rest = text.lowercase().replace(Regex("802\\.11|\\b(?:only|mixed|mode|and|auto|up to|(?:2\\.4|5) ?ghz|wireless)\\b|только|\\(.*?\\)"), " ")
            return Regex("^[\\s/+,-]*(?:(?:ac|ax|be|a|b|g|n)[\\s/+,-]*)+$").matches(rest).takeIf { it }?.let { Regex("ac|ax|be|[abgn]").findAll(rest).map { m -> m.value }.toSet() }
        }
        val known = all.mapNotNull { letters(it.text) } + all.filter { it.text.equals("legacy", true) }.map { setOf("b") }
        if (known.size + all.count { Regex("(?i)mixed|auto|disabled?").matches(it.text) } < all.size || known.isEmpty()) return null
        val new = setOf("n", "ac", "ax", "be")
        val set = letters(option.text) ?: if (Regex("(?i)mixed|auto").matches(option.text)) known.flatten().toSet() else if (option.text.equals("legacy", true)) setOf("b") else return null
        return if (set.none { it in new }) "legacy" else if (set.any { it !in new }) "mixed" else "modern"
    }

    /** ‏«أخفِ الاسم» و«أذِع الاسم» متعاكسان. */
    private fun hidden(field: Field): Map<String, String>? {
        val label = field.labels.joinToString(" ").lowercase()
        val shows = Regex("broadcast|visib").containsMatchIn(label)
        val hides = Regex("hid(?:e|den)|closed|скрыть|إخفاء|masquer|gizle").containsMatchIn(label)
        val seen = field.options.associate { (if (Regex("(?i)visible").matches(it.text)) "off" else if (Regex("(?i)invisible|hidden").matches(it.text)) "on" else "") to it.value }
        if ("on" in seen && "off" in seen) return seen - ""
        // ‏wl_closed بلا اسم مقروء: الرقم 1 هو الإخفاء، مهما كُتب أمامه.
        if (shows == hides && "closed" in field.key) return mapOf("on" to "1", "off" to "0").takeIf { want -> field.options.map { it.value }.toSet() == want.values.toSet() }
        val by = if (shows != hides) shows else if (unread(field)) Regex("broad|_bc$").containsMatchIn(field.key) else return null
        val raw = onOff(field).ifEmpty { return null }
        return if (by) raw.entries.associate { (if (it.key == "on") "off" else "on") to it.value } else raw
    }

    private fun Page.lease(field: Field, what: Enum<*>): Spot? {
        fun unit(text: String) = when { Regex("(?i)\\b(?:min(?:ute)?s?)\\b|минут").containsMatchIn(text) -> 60; Regex("(?i)\\b(?:hours?|hrs?)\\b|час").containsMatchIn(text) -> 3600; Regex("(?i)\\bdays?\\b").containsMatchIn(text) -> 86_400; Regex("(?i)\\b(?:sec(?:ond)?s?)\\b|секунд").containsMatchIn(text) -> 1; else -> null }
        if (field.kind == Spot.Kind.Select) return pick { option, _ ->
            val count = option.text.find1("^(\\d+)")?.toInt() ?: Regex("(?i)^(half|one|two|three)\\b").find(option.text)?.value?.lowercase()?.let { mapOf("one" to 1, "two" to 2, "three" to 3)[it] }
            unit(option.text)?.let { size -> count?.let { "${it * size}" } }
        }(this, field, what)
        if (field.kind != Spot.Kind.Input) return null
        val now = current(field)?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        // بلا وحدة مكتوبة: يوم كامل فما فوق بالثواني وحده لا يلتبس بالدقائق.
        val size = unit(field.after) ?: unit(field.before) ?: unit(field.own) ?: if (now >= 86_400 && now % 3600 == 0L) 1 else return null
        val value = (now * size).takeIf { it in 60..31_536_000 } ?: return null
        return spot(what, field, "$value", (listOf(3600L, 7200, 21_600, 43_200, 86_400, 172_800, 259_200, 604_800) + value).distinct().sorted().filter { it % size == 0L }.associate { "$it" to "${it / size}" })
    }

    // ---- أدوات ----

    private const val UNREAD = '\u0002'
    private val WRITES = Regex("write|Capture|\\bdw\\(|innerHTML", RegexOption.IGNORE_CASE)
    private val WRITTEN = Regex("<script[^>]*>[^<]*<option", RegexOption.IGNORE_CASE)
    private val OPTION = Regex("<option\\b([^>]*)>([^<]*)", RegexOption.IGNORE_CASE)
    private val FIVE = Regex("(?:^|_|\\b)5_?g(?:hz)?(?:_|$|\\b)|5g_|_5g|(?:^|_)(?:wl1|wlan1|11a|ath1|ra1)(?:_|$)")
    private val TRUE = setOf("1", "true", "on", "yes")
    private val ENABLE = Regex("enabled?|(?:^|_)en(?:_|$)|active|_on$|isolat|(?:^|_)wme$|closed")
    private val ON = Regex("enabled?|on|yes|activated?|active|turn on|разрешить|включить|включено|включен|вкл|да|activer|activé|oui|etkin|açık|تفعيل|مفعل|تشغيل|نعم")
    private val OFF = Regex("disabled?|off|no|deactivated?|inactive|turn off|запретить|отключить|выключить|отключено|отключен|выкл|нет|désactiver|désactivé|non|devre dışı|kapalı|تعطيل|معطل|إيقاف|لا")
    private val NOT = Regex("^\\W*(?:disable|block|forbid|ignore|discard|deny|drop|filter|do not|don't)\\b(?! ?/)", RegexOption.IGNORE_CASE)
    private val CAP = Regex("(?:ip )?bandwidth (?:control|management|limit)(?: on)?")
    private val DOWN = Regex("(?:total )?(?:ingress|downstream|download|downlink) (?:bandwidth|rate|speed)")
    private val DMZ = Regex("(?:default )?dmz(?: host| server)?")
    private val FILLER = Regex("^(?:(?:enabled?|disabled?|turn|use|activate|current|allow|set|the|wireless|wlan|wi-?fi|select|router|respond to|включить|разрешить|activer|تفعيل) )+")
    private val TAIL = Regex("(?: (?:enabled?|disabled?|status|state|on|settings?|feature|function|support|selection|ms|bytes|faq))+$")

    private fun clean(text: String) = (if ('&' in text) text.replace("&nbsp;", " ").replace("&nbsp", " ").replace("&amp;", "&").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">") else text)
        .replace('\u00a0', ' ').replace(SPACE, " ").trim()

    private val SPACE = Regex("\\s+")
    private val ASIDE = Regex("\\([^)]*\\)?|\\[[^\\]]*]")
    private val SIGNS = Regex("[^\\p{L}\\d/.&+-]+")

    /** ‏«Enable WMM Support (802.11e) :» ثم «wmm». */
    private fun core(label: String): String {
        val text = label.lowercase().replace(ASIDE, " ").replace(SIGNS, " ").trim(' ', '.', '-', '&', '/')
        return text.replace(FILLER, "").replace(TAIL, "").trim().ifEmpty { text }
    }

    /** لا شيء مقروء بجانب الحقل: تكتبه جافاسكربت، أو بلغة لا نعرفها، أو كلمة لا تسمّي شيئًا مثل «تفعيل». */
    private fun unread(field: Field) = field.labels.all { label -> core(label).let { text -> text.none { it in 'a'..'z' } || ON.matches(text) || OFF.matches(text) || text == "status" } }

    private fun flag(tag: String, name: String): Boolean {
        var at = tag.indexOf(name, ignoreCase = true)
        while (at >= 0) {
            val next = tag.getOrNull(at + name.length)
            if (at > 0 && (tag[at - 1].isWhitespace() || tag[at - 1] == '"' || tag[at - 1] == '\'') && (next == null || next.isWhitespace() || next == '=' || next == '/')) return true
            at = tag.indexOf(name, at + 1, ignoreCase = true)
        }
        return false
    }

    /** نهاية الوسم خارج علامات الاقتباس، أو أول ‎>‎ إن كانت العلامات مكسورة. */
    private fun end(html: String, open: Int): Int {
        if (html.getOrNull(open + 1)?.let { it.isLetter() || it == '/' } != true) return -1
        var quote = ' '
        for (i in open + 1 until minOf(html.length, open + 3_000)) {
            val c = html[i]
            if (quote != ' ') { if (c == quote) quote = ' ' } else if (c == '>') return i else if ((c == '"' || c == '\'') && html[i - 1] == '=' || (c == '"' && html[i - 1] == ' ' && html.getOrNull(i - 2) == '=')) quote = c
        }
        return html.indexOf('>', open)
    }

    /** value: ما يصير في الحقل، أو null إن لم نستطع حسابه. given: من متغير كتبه الراوتر. plain: يُنفّذ دائمًا بلا شرط. */
    private class Assign(val what: String, val index: Int?, val value: String?, val given: Boolean, val plain: Boolean)

    /** يعرف من جافاسكربت الصفحة أي حقل تتبدل قيمته عند التحميل، وإلى ماذا. لا ينفّذ شيئًا. */
    private class Script(private val text: String, private val html: String) {
        private class Body(val name: String, val from: Int, val to: Int)

        private val bodies: List<Body> by lazy {
            val out = ArrayList<Body>()
            val stack = ArrayList<Pair<String?, Int>>()
            var quote = ' '
            var i = 0
            while (i < text.length) {
                val c = text[i]
                when {
                    quote != ' ' -> if (c == '\\') i++ else if (c == quote || c == '\n') quote = ' '
                    c == '/' && text.startsWith("//", i) -> i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                    c == '/' && text.startsWith("/*", i) -> i = text.indexOf("*/", i).let { if (it < 0) text.length else it + 1 }
                    c == '"' || c == '\'' -> quote = c
                    c == '{' -> stack.add(HEAD.find(text.substring(maxOf(0, i - 200), i))?.groupValues?.get(1) to i)
                    c == '}' -> stack.removeLastOrNull()?.let { (name, from) -> if (name != null) out.add(Body(name, from, i)) }
                }
                i++
            }
            out
        }

        /** دوال لا تعمل إلا بضغطة من المستخدم، فلا تغيّر ما يراه أولًا. دالة لا نعرف من يناديها ليست منها. */
        private val later: List<Body> by lazy {
            val named = bodies.filter { it.name.isNotEmpty() }
            val names = named.map { it.name }.toSet()
            fun uses(code: String) = WORD.findAll(code).filter { it.value in names && !DEFINE.containsMatchIn(code.substring(maxOf(0, it.range.first - 12), it.range.first)) }
            val pressed = HANDLER.findAll(html).flatMap { uses(it.value) }.map { it.value }.toSet()
            val inside = named.associate { body -> body.name to HashSet<String>() }
            val run = uses(LOAD.findAll(html).joinToString(";") { it.value }).map { it.value }.toMutableSet()
            for (use in uses(text)) named.filter { use.range.first in it.from..it.to }.minByOrNull { it.to - it.from }?.let { inside.getValue(it.name).add(use.value) } ?: run.add(use.value)
            run += names - pressed - inside.values.flatten().toSet()
            val waiting = ArrayDeque(run)
            while (waiting.isNotEmpty()) inside[waiting.removeFirst()]?.forEach { if (run.add(it)) waiting.add(it) }
            named.filter { it.name !in run }
        }

        private val cache = HashMap<String, List<Assign>>()

        fun sets(name: String): List<Assign> = cache.getOrPut(name) {
            buildList {
                var at = if (name.isEmpty()) -1 else text.indexOf(name)
                while (at >= 0) {
                    val stop = at + name.length
                    if ((at == 0 || !word(text[at - 1])) && (stop >= text.length || !word(text[stop]))) {
                        one(at, stop)?.let { found -> if (html.isEmpty() || later.none { at in it.from..it.to }) add(found) }
                    }
                    at = text.indexOf(name, stop)
                }
            }
        }

        private fun one(at: Int, stop: Int): Assign? {
            val next = text.substring(stop, minOf(text.length, stop + 200))
            SET.find(next)?.let { match ->
                val (index, what, right) = match.destructured
                val value = resolve(right.trim(), 0)
                val from = text.substring(maxOf(0, at - 200), at).let { it.substring(it.lastIndexOfAny(charArrayOf(';', '{', '}')) + 1) }
                val depth = html.isNotEmpty() && inBlock(at)
                return Assign(if ("selected" == what) "option" else what, index.toIntOrNull(), value?.first.takeIf { what != "selected" }, value?.second == true, !depth && '(' !in from.substringBefore("document").substringBefore('$') && "if" !in from && "else" !in from)
            }
            val before = text.substring(maxOf(0, at - 60), at)
            // ‏{'rts': W_RTS}: جدول تملأ الصفحة منه حقولها.
            if (KEYED.containsMatchIn(before)) TABLE.find(next)?.let { match ->
                val value = resolve(match.groupValues[1].trim(), 0)
                return Assign("value", null, value?.first, value?.second == true, false)
            }
            val hit = CHANGE.containsMatchIn(next) || (!READ.containsMatchIn(next) && ((ALIAS.containsMatchIn(before) && ENDS.containsMatchIn(next)) || SETTER.containsMatchIn(before))) || (LISTED.containsMatchIn(next) && !GETTER.containsMatchIn(before))
            return if (hit) Assign("", null, null, false, false) else null
        }

        /** داخل قوسين ليسا جسم دالة: شرط أو حلقة. */
        private fun inBlock(at: Int): Boolean {
            val from = bodies.filter { at in it.from..it.to }.maxOfOrNull { it.from + 1 } ?: 0
            var depth = 0
            for (i in from until at) if (text[i] == '{') depth++ else if (text[i] == '}') depth--
            return depth != 0
        }

        /** القيمة، وهل جاءت من متغير يكتبه الراوتر. */
        private fun resolve(code: String, deep: Int): Pair<String, Boolean>? {
            val right = code.trim().trimEnd('}', ' ').replace(Regex("\\s*\\?\\s*(?:true\\s*:\\s*false|1\\s*:\\s*0)$"), "")
            LITERAL.matchEntire(right)?.let { return it.groupValues.drop(1).firstOrNull(String::isNotEmpty).orEmpty() to false }
            if (deep > 3) return null
            val (name, index) = Regex("^([A-Za-z_$][\\w$]*)(?:\\[(\\d{1,3})])?$").matchEntire(right)?.destructured ?: return null
            val made = Regex("(?<![\\w.$])${Regex.escape(name)}\\s*=(?!=)\\s*").findAll(text).take(2).toList().singleOrNull() ?: return null
            if (later.any { made.range.first in it.from..it.to }) return null
            val rest = text.substring(made.range.last + 1, minOf(text.length, made.range.last + 4_000))
            if (index.isEmpty()) return resolve(rest.takeWhile { it != ';' && it != '\n' && it != ',' }, deep + 1)?.let { it.first to true }
            val open = Regex("^(?:new\\s+Array\\s*\\(|\\[)").find(rest) ?: return null
            return ITEM.findAll(rest.substring(open.range.last + 1).let { body -> body.substring(0, body.indexOfAny(charArrayOf(')', ']')).takeIf { it >= 0 } ?: return null) })
                .drop(index.toInt()).firstOrNull()?.let { resolve(it.value.trim(), deep + 1) }?.let { it.first to true }
        }

        private fun word(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$'

        private companion object {
            val HEAD = Regex("function\\s*([\\w$]*)\\s*\\([^)]*\\)\\s*$")
            val DEFINE = Regex("function\\s+$")
            val WORD = Regex("[A-Za-z_$][\\w$]*")
            val HANDLER = Regex("\\son(?!load)[a-z]+\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)", RegexOption.IGNORE_CASE)
            val LOAD = Regex("onload\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|(\\w+))", RegexOption.IGNORE_CASE)
            val SET = Regex("^[\"'\\])]*(?:\\[(\\w+)])?(?:\\.options\\[[^\\]]*])?\\s*\\.\\s*(value|checked|selectedIndex|selected)\\s*=(?!=)\\s*([^;\\n]{1,120})")
            val CHANGE = Regex("^[\"'\\])]*(?:\\[\\w+])?\\s*\\.\\s*(?:val|prop|attr|removeAttr|set\\w*|tpSelect\\w*|tpCheck\\w*|click|trigger)\\s*\\(\\s*[^)\\s]")
            /** ‏var x = f.mtu; قد يُكتب في x بعدها. */
            val ALIAS = Regex("=\\s*[\\w.\$()'\"\\[\\]#]*$")
            val ENDS = Regex("^[\"'\\])]*\\s*[;\\n]")
            val READ = Regex("^[\"'\\])]*(?:\\[\\w+])?\\s*\\.")
            val SETTER = Regex("\\b(?!get|is|chk|valid|verify|check(?!box))\\w*(?:set|select|check|init|load|fill)\\w*\\s*\\((?:[^()]|\\([^()]*\\))*(?:\\([^()]*)?$", RegexOption.IGNORE_CASE)
            /** اسم بين علامتي اقتباس في قائمة، أو معه قيمة: قد تملؤه دالة لا نعرفها. */
            val LISTED = Regex("^([\"'])\\s*[,\\]]")
            val GETTER = Regex("(?:get|is|check|valid|verify|change|focus|disable|enable|show|hide)\\w*\\s*\\([^()]*$", RegexOption.IGNORE_CASE)
            val KEYED = Regex("[{,]\\s*[\"']?$")
            val TABLE = Regex("^[\"']?\\s*:\\s*([^,}\\n]{1,120})")
            val LITERAL = Regex("(-?\\d+)|\"([^\"]*)\"|'([^']*)'|(true|false)")
            val ITEM = Regex("(?:\"[^\"]*\"|'[^']*'|[^,\"'])+")
        }
    }
}
