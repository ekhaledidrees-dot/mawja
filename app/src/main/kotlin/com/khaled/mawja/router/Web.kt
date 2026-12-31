package com.khaled.mawja.router

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLConnection
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class Reply(val code: Int, val text: String, private val headers: Map<String, List<String>>, val url: String) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
}

/**
 * اتصال بصفحة الراوتر وحدها. يرفض أي عنوان خارج الشبكة المنزلية، فلا تخرج كلمة السر إلى الإنترنت.
 * open يربط الطلب بشبكة الواي فاي نفسها: راوتر بلا إنترنت يجعل أندرويد يرسل الطلبات عبر بيانات الهاتف.
 */
class Web(
    val host: String,
    private val open: (URL) -> URLConnection = { it.openConnection() },
    /** بصمة شهادة الراوتر المحفوظة: شهادته ذاتية، فنثق بها أول مرة ثم نرفض غيرها. */
    private var pin: String? = null,
) {
    var base = "http://$host"
        private set
    val cookies = LinkedHashMap<String, String>()
    var referer: String? = null
    val certificate get() = pin

    init {
        // الأرقام وحدها: اسم نطاق قد يُحوَّل إلى خادم خارج البيت.
        val address = host.substringBefore(':')
        if (!isHome(address)) throw IOException("not a home address: $address")
    }

    fun secure(port: Int = 443) {
        base = "https://${host.substringBefore(':')}" + if (port == 443) "" else ":$port"
    }

    fun get(path: String, headers: Map<String, String> = emptyMap(), timeout: Int = 8_000) = send("GET", path, null, headers, timeout)

    fun post(path: String, body: String, headers: Map<String, String> = emptyMap(), timeout: Int = 12_000) =
        send("POST", path, body, headers, timeout)

    fun form(path: String, vararg fields: Pair<String, String>, headers: Map<String, String> = emptyMap(), timeout: Int = 12_000) =
        post(path, encode(fields.toList()), headers, timeout)

    private fun send(method: String, path: String, body: String?, headers: Map<String, String>, timeout: Int): Reply {
        var target = if (path.startsWith("http")) path else base + path
        var verb = method
        var payload = body
        repeat(5) {
            val url = URL(target)
            if (url.host != host.substringBefore(':')) throw IOException("left the router: ${url.host}")
            val http = open(url) as HttpURLConnection
            try {
                if (http is HttpsURLConnection) trust(http)
                http.instanceFollowRedirects = false
                http.connectTimeout = 5_000
                http.readTimeout = timeout
                http.useCaches = false
                http.requestMethod = verb
                http.setRequestProperty("Referer", referer ?: "$base/")
                http.setRequestProperty("Accept", "*/*")
                http.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Mawja")
                if (cookies.isNotEmpty()) http.setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                if (payload != null) http.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                headers.forEach(http::setRequestProperty)
                payload?.let {
                    http.doOutput = true
                    val bytes = it.toByteArray()
                    http.setFixedLengthStreamingMode(bytes.size)
                    http.outputStream.use { out -> out.write(bytes) }
                }
                val code = http.responseCode
                val found = http.headerFields.filterKeys { it != null }
                found.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }.forEach(::keep)
                val next = http.getHeaderField("Location")
                if (code in 301..308 && next != null) {
                    // أغلب الراوترات تحوّل إلى اسم مثل tplinkwifi.net: نتبع المسار ونبقى على عنوان الراوتر نفسه.
                    target = home(URL(url, next), url)
                    Trace.add("$verb ${url.path} -> $code ${URL(url, next).host}${URL(target).path}")
                    if (code != 307 && code != 308) {
                        verb = "GET"
                        payload = null
                    }
                    return@repeat
                }
                Trace.add("$verb ${url.protocol} ${url.path} -> $code ${http.getHeaderField("Server").orEmpty()} ${http.getHeaderField("WWW-Authenticate").orEmpty()} ${http.contentType.orEmpty()}")
                val text = (if (code >= 400) http.errorStream else http.inputStream)?.use { read(it) }.orEmpty()
                return Reply(code, text, found, target)
            } catch (e: IOException) {
                Trace.add("$verb ${url.protocol} ${url.path} !! ${e.javaClass.simpleName}: ${e.message}")
                throw e
            } finally {
                http.disconnect()
            }
        }
        throw IOException("too many redirects")
    }

    private fun home(next: URL, from: URL): String {
        val mine = host.substringBefore(':')
        if (next.host == mine) return next.toString()
        val port = if (next.port != -1) next.port else if (next.protocol == from.protocol) from.port else -1
        return URL(next.protocol, mine, port, next.file).toString()
    }

    private fun keep(line: String) {
        val pair = line.substringBefore(';')
        val name = pair.substringBefore('=').trim()
        val value = pair.substringAfter('=', "").trim()
        if (name.isNotEmpty()) cookies[name] = value
    }

    private fun read(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < LIMIT) {
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
        }
        return out.toString("UTF-8")
    }

    @android.annotation.SuppressLint("CustomX509TrustManager") // يثبّت بصمة شهادة الراوتر ولا يقبل غيرها.
    private fun trust(http: HttpsURLConnection) {
        val manager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = throw CertificateException()
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) {
                val seen = hex(MessageDigest.getInstance("SHA-256").digest(chain[0].encoded))
                if (pin == null) pin = seen else if (pin != seen) throw CertificateException("router certificate changed")
            }
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        http.sslSocketFactory = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }.socketFactory
        // الشهادة لا تحمل عنوان الراوتر، والعنوان نفسه مثبّت أعلاه.
        http.setHostnameVerifier { name, _ -> name == host.substringBefore(':') }
    }

    companion object {
        private const val LIMIT = 1_500_000

        fun isHome(address: String): Boolean =
            Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(address) && address.split('.').all { it.toInt() <= 255 } &&
                InetAddress.getByName(address).let { it.isSiteLocalAddress || it.isLoopbackAddress }

        fun encode(fields: List<Pair<String, String>>): String =
            fields.joinToString("&") { (name, value) -> "${enc(name)}=${enc(value)}" }

        fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")
    }
}

fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
fun sha256(text: String): String = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
fun md5(text: String): String = hex(MessageDigest.getInstance("MD5").digest(text.toByteArray()))
fun base64(text: String): String = java.util.Base64.getEncoder().encodeToString(text.toByteArray())

/** كتابة \xNN داخل صفحات هواوي وZTE. تُقرأ نصًا ولا تُنفّذ. */
fun unescape(text: String): String = Regex("""\\x([0-9a-fA-F]{2})""").replace(text) { it.groupValues[1].toInt(16).toChar().toString() }

fun String.find1(pattern: String): String? = Regex(pattern, RegexOption.IGNORE_CASE).find(this)?.groupValues?.get(1)

/** كل حقول صفحة HTML كما هي: الراوتر يمسح ما لا نعيده إليه. */
object Forms {
    private val tag = Regex("<(input|select|textarea)\\b([^>]*)>(?:(.*?)</\\1>)?", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val option = Regex("<option\\b([^>]*)>([^<]*)", RegexOption.IGNORE_CASE)

    fun attribute(tag: String, name: String): String? =
        Regex("""(?:^|\s)$name\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""", RegexOption.IGNORE_CASE).find(tag)
            ?.let { m -> m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: "" }

    private fun flag(tag: String, name: String) = Regex("""(?:^|\s)$name(?:\s|=|/|$)""", RegexOption.IGNORE_CASE).containsMatchIn(tag)

    private fun tags(html: String) = tag.findAll(html.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), ""))

    private fun value(option: MatchResult) = text(attribute(option.groupValues[1], "value") ?: option.groupValues[2].trim())

    /** خيارات قائمة: المكتوب أمام المستخدم، ثم القيمة التي يرسلها المتصفح. */
    fun options(html: String, name: String): Map<String, String> =
        tags(html).firstOrNull { it.groupValues[1].equals("select", ignoreCase = true) && attribute(it.groupValues[2], "name") == name }
            ?.let { select -> option.findAll(select.groupValues[3]).associate { it.groupValues[2].trim() to value(it) } }.orEmpty()

    fun fields(html: String): List<Pair<String, String>> = buildList {
        for (match in tags(html)) {
            val (kind, attributes, inner) = match.destructured
            val name = attribute(attributes, "name")?.takeIf(String::isNotEmpty) ?: continue
            if (flag(attributes, "disabled")) continue
            when (kind.lowercase()) {
                "select" -> {
                    val options = option.findAll(inner).toList()
                    val chosen = options.firstOrNull { flag(it.groupValues[1], "selected") } ?: options.firstOrNull() ?: continue
                    add(name to value(chosen))
                }
                "textarea" -> add(name to text(inner))
                else -> {
                    val type = attribute(attributes, "type")?.lowercase() ?: "text"
                    if (type in setOf("submit", "button", "reset", "image", "file")) continue
                    if (type in setOf("radio", "checkbox") && !flag(attributes, "checked")) continue
                    add(name to text(attribute(attributes, "value") ?: if (type == "checkbox") "on" else ""))
                }
            }
        }
    }

    /** صفوف الجدول نصًا بلا وسوم. */
    fun rows(html: String): List<List<String>> =
        Regex("<tr\\b[^>]*>(.*?)(?=<tr\\b|</tr>|</table>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(html)
            .map { row ->
                Regex("<t[dh]\\b[^>]*>(.*?)(?=<t[dh]\\b|</t[dh]>|$)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .findAll(row.groupValues[1]).map { plain(it.groupValues[1]) }.toList()
            }.filter { it.isNotEmpty() }.toList()

    fun plain(html: String): String = text(html.replace(Regex("<script.*?</script>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)), " ")
        .replace(Regex("<[^>]+>"), " ")).replace(Regex("\\s+"), " ").trim()

    private fun text(value: String) = value.replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
}

/** يبدّل قيمة حقل موجود، أو يضيفه إن كان غائبًا. */
fun List<Pair<String, String>>.with(vararg changes: Pair<String, String>): List<Pair<String, String>> {
    val names = changes.toMap()
    return map { (name, value) -> name to (names[name] ?: value) } + changes.filter { change -> none { it.first == change.first } }
}
