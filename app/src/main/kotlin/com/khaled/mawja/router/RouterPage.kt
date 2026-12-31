package com.khaled.mawja.router

import androidx.annotation.RequiresApi
import android.annotation.SuppressLint
import android.net.ConnectivityManager
import android.net.Network
import android.net.http.SslError
import android.webkit.CookieManager
import android.view.ViewGroup
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import com.khaled.mawja.R
import com.khaled.mawja.ltr
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** ما يحدث في صفحة الراوتر الآن، بجملة واحدة فوقها. */
enum class Step(val text: Int?) {
    Open(null), Entering(R.string.page_entering), Refused(R.string.page_refused), Inside(R.string.page_reading), Broken(R.string.page_broken)
}

/** يقرر من نظرات متتابعة إلى الصفحة متى نكتب كلمة السر، ومتى دخلنا، ومتى رُفضنا. بلا أندرويد، ليُختبر. */
class PageLogin {
    var step = Step.Open
        private set
    private var tried = false
    private var asked = false // رأينا خانة كلمة سر، فاختفاؤها يعني الدخول.
    private var login = ""
    private var tick = 0
    private var sentAt = 0
    private var clear = 0

    /** look: جواب LOOK. true: اكتب كلمة السر واضغط الدخول الآن. */
    fun see(look: String, saved: Boolean, basic: Boolean): Boolean {
        tick++
        val parts = look.split(',')
        if (parts.size != 4) return false
        val secrets = parts[0].toIntOrNull() ?: return false
        val size = parts[1].toIntOrNull() ?: return false
        // بعد الدخول قد تظهر خانة كلمة سر الواي فاي: خانة باسم آخر ليست خانة الدخول.
        if (secrets > 0 && !(tried && parts[2] != login)) {
            clear = 0
            asked = true
            if (secrets == 1 && !tried && saved) {
                // مرة واحدة أبدًا: محاولات خاطئة متكررة تقفل الراوتر على البيت كله.
                tried = true
                login = parts[2]
                sentAt = tick
                step = Step.Entering
                return true
            }
            if (step == Step.Entering && tick - sentAt > 15) step = Step.Refused
        } else if (size > 0) {
            clear++
            // الجلسة مفتوحة من قبل: لا خانة دخول أصلًا، بل صفحة إعدادات أو صفحة كاملة.
            val open = parts[3] != "0" || (clear >= 12 && size > 2_000 && saved)
            if (clear >= 3 && (asked || basic || open)) step = Step.Inside
        }
        return false
    }
}

/**
 * صفحة الراوتر الأصلية داخل التطبيق. تُملأ خانات الدخول ويُضغط زرها مرة واحدة، ثم تُقرأ الإعدادات بجلستها.
 * هذا الطريق يعمل مع أي نوع، لأن الصفحة نفسها تعرف كيف تشفّر كلمة السر وترسلها.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterPage(
    address: String, network: Network?, reading: Reads, saved: () -> Pass?, onTyped: (user: String, password: String) -> Unit, onRefused: () -> Unit,
    onInside: (url: String, cookies: String?, basic: Boolean) -> Unit, onReport: () -> Unit,
    hints: List<Hint> = emptyList(), onLook: (Map<String, String>) -> Unit = {}, onGuided: (url: String, cookies: String?, basic: Boolean) -> Unit = { _, _, _ -> }, onBack: () -> Unit,
) {
    val context = LocalContext.current
    var view by remember { mutableStateOf<WebView?>(null) }
    var step by remember { mutableStateOf(Step.Open) }
    val basic = remember { booleanArrayOf(false) }
    // راوتر بلا إنترنت: أندرويد يرسل الصفحات عبر بيانات الهاتف، فنربط التطبيق بالواي فاي ما دامت الصفحة مفتوحة.
    DisposableEffect(network) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        if (network != null) connectivity.bindProcessToNetwork(network)
        onDispose {
            connectivity.bindProcessToNetwork(null)
            view?.destroy()
        }
    }
    LaunchedEffect(view) {
        val page = view ?: return@LaunchedEffect
        val login = PageLogin()
        var typed: Pair<String, String>? = null
        while (step != Step.Inside) {
            if (step == Step.Broken) return@LaunchedEffect
            // خرجت الصفحة إلى موقع آخر: لا نقرأ منها ولا نكتب فيها كلمة سر.
            if (!isRouter(page.url, address)) {
                delay(800)
                continue
            }
            val pass = saved()
            // نظرات سريعة، فآخر حرف يُكتب قبل ضغط الدخول بلحظة.
            repeat(4) {
                delay(200)
                typed(page.ask(only(address, TYPED)))?.takeIf { it.second != pass?.password }?.let { typed = it }
            }
            if (login.see(page.ask(LOOK), pass != null, basic[0])) page.ask(only(address, enter(pass!!)))
            if (step == Step.Entering && login.step == Step.Refused) onRefused()
            if (step != Step.Broken) step = login.step
        }
        typed?.let { onTyped(it.first, it.second) }
        val url = page.url?.takeIf { isRouter(it, address) } ?: "http://$address/"
        if (hints.isEmpty()) onInside(url, CookieManager.getInstance().getCookie(url), basic[0])
    }
    var turn by remember { mutableIntStateOf(0) }
    var placed by remember { mutableStateOf<String?>(null) } // null: نبحث عن المكان.
    val hint = hints.getOrNull(turn)
    LaunchedEffect(step, turn) {
        val page = view
        if (step != Step.Inside || hint == null || page == null) return@LaunchedEffect
        placed = null
        page.ask(Anywhere.go(hint.spot))
        // الصفحة قد تملأ حقولها بعد فتحها بثوانٍ.
        repeat(12) {
            delay(1_000)
            val answer = page.ask(Anywhere.point(hint.spot, hint.value))
            if (answer == "ok" || answer == "locked") {
                placed = answer
                return@LaunchedEffect
            }
        }
        placed = "missing"
    }
    // يتصفح المستخدم بنفسه: كل صفحة يفتحها تزيد ما نفهمه.
    LaunchedEffect(step, hint == null) {
        while (step == Step.Inside && hint == null) {
            delay(3_000)
            val look = runCatching { org.json.JSONTokener(view?.raw(Anywhere.LOOK).orEmpty()).nextValue() as? String }.getOrNull()
            if (!look.isNullOrEmpty()) onLook(Anywhere.seen(look))
        }
    }
    BackHandler { view?.takeIf { it.canGoBack() && step != Step.Inside }?.goBack() ?: onBack() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(ltr(address)) },
                navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) } },
                actions = { TextButton(onReport) { Text(stringResource(R.string.report)) } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val busy = step == Step.Entering || (step == Step.Inside && (reading == Reads.Now || reading == Reads.No))
            val text = if (step != Step.Inside) step.text else if (reading == Reads.Nothing) R.string.page_unread else step.text.takeIf { busy }
            if (step == Step.Inside && hint != null) {
                if (placed == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(told(hint), style = MaterialTheme.typography.titleMedium)
                    if (placed != null) Text(stringResource(when (placed) { "ok" -> R.string.guide_save; "locked" -> R.string.guide_locked; else -> R.string.guide_missing }), style = MaterialTheme.typography.bodyLarge)
                    TextButton({
                        if (turn < hints.lastIndex) turn++ else {
                            val url = view?.url?.takeIf { isRouter(it, address) } ?: "http://$address/"
                            onGuided(url, CookieManager.getInstance().getCookie(url), basic[0])
                            onBack()
                        }
                    }) { Text(stringResource(if (turn < hints.lastIndex) R.string.guide_next else R.string.guide_done, ltr("${turn + 1}/${hints.size}"))) }
                }
            } else if (text != null) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(text), Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
            }
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { page(it, address, saved, { basic[0] = true }) { step = Step.Broken }.also { made -> view = made } },
            )
        }
    }
}

private suspend fun WebView.ask(script: String): String = raw(script).trim('"')

private suspend fun WebView.raw(script: String): String = withTimeoutOrNull(5_000) {
    suspendCancellableCoroutine { next ->
        evaluateJavascript(script) { if (next.isActive) next.resume(it.orEmpty()) }
    }
}.orEmpty()

@SuppressLint("SetJavaScriptEnabled") // صفحات الراوترات كلها جافاسكربت، ولا يُفتح هنا غير عنوان الراوتر.
private fun page(context: android.content.Context, address: String, saved: () -> Pass?, onBasic: () -> Unit, onBroken: () -> Unit) = WebView(context).apply {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = true
    settings.builtInZoomControls = true
    settings.displayZoomControls = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    // بدونه تُبتلع نوافذ مثل «كلمة السر خاطئة» فيبدو أن شيئًا لم يحدث.
    webChromeClient = WebChromeClient()
    webViewClient = object : WebViewClient() {
        private var tried = false

        /** أغلب الراوترات تحوّل إلى اسم مثل tplinkwifi.net. منعه يترك صفحة بيضاء، واتباعه قد يخرج إلى الإنترنت: نبقى على العنوان. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (url.host == address) return false
            if (url.scheme == "http" || url.scheme == "https") {
                if (request.isForMainFrame) view.loadUrl(url.buildUpon().encodedAuthority(address + if (url.port != -1) ":${url.port}" else "").build().toString())
            }
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            Trace.add("page ${request.url.path} !! ${error.errorCode} ${error.description}")
            if (request.isForMainFrame) onBroken()
        }

        /** تعطّل محرك الصفحات: بلا هذا الرد يغلق أندرويد التطبيق كله. */
        @RequiresApi(26)
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Trace.add("page engine gone, crashed ${detail.didCrash()}")
            (view.parent as? ViewGroup)?.removeView(view)
            onBroken()
            return true
        }

        @SuppressLint("WebViewClientOnReceivedSslError") // شهادة الراوتر ذاتية دائمًا. الاستثناء لعنوانه وحده.
        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) =
            if (error.url.toUri().host == address) handler.proceed() else handler.cancel()

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            val pass = saved()
            // مرة واحدة: كلمة مرفوضة لا تُعاد.
            if (pass == null || tried || host.substringBefore(':') != address) return handler.cancel()
            tried = true
            onBasic()
            handler.proceed(pass.user, pass.password)
        }
    }
    loadUrl("http://$address/")
}

/** كل مستندات الصفحة: أغلب الراوترات القديمة إطارات داخل إطارات. */
private const val DOCS = """
  function docs(doc, out) {
    out.push(doc);
    var frames = doc.defaultView ? doc.defaultView.frames : [];
    for (var i = 0; i < frames.length; i++) { try { docs(frames[i].document, out); } catch (e) {} }
    return out;
  }
  function seen(field) { return field.getClientRects().length > 0 && doc_style(field) !== 'hidden'; }
  function doc_style(field) { return field.ownerDocument.defaultView.getComputedStyle(field).visibility; }
  function list(nodes) { return Array.prototype.slice.call(nodes); }
  function secrets(doc) { return list(doc.querySelectorAll('input[type=password]')).filter(seen); }
  function crowd() {
    return docs(document, []).reduce(function (n, doc) {
      return n + list(doc.querySelectorAll('input,textarea')).filter(function (field) { return !/^(hidden|submit|button|image|reset)$/.test(field.type) && seen(field); }).length;
    }, 0);
  }
  function login(field) { return crowd() <= 4 && !/ppp|wan|wpa|psk|wep|ssid|wlan|wifi|new|confirm|retype|repeat|again|key/i.test((field.id || '') + ' ' + (field.name || '')); }
"""

/**
 * خانات الدخول الظاهرة، وحجم الصفحة، وأسماء الخانات، ثم خانات السر الأخرى.
 * صفحة إعدادات فيها كلمة سر الاشتراك ليست صفحة دخول: ملؤها وضغط زرها يقطع الإنترنت عن البيت.
 */
internal const val LOOK = "(function () { $DOCS var names = [], other = 0, size = 0; docs(document, []).forEach(function (doc) {" +
    " secrets(doc).forEach(function (field) { if (login(field)) names.push(field.id || field.name || 'x'); else other++; }); size += doc.body ? doc.body.innerHTML.length : 0; });" +
    " return document.readyState === 'loading' ? 'wait' : names.length + ',' + size + ',' + names.join('-').replace(/[^A-Za-z0-9-]/g, '_') + ',' + other; })()"

/** ما كتبه المستخدم في خانتي الدخول الآن، كي لا يكتبه في المرة القادمة. يبقى في الذاكرة حتى ينجح الدخول. */
internal const val TYPED = "(function () { $DOCS var out = ''; docs(document, []).forEach(function (doc) { var all = secrets(doc); if (all.length !== 1 || !login(all[0]) || !all[0].value) return;" +
    " var names = list(doc.querySelectorAll('input')).filter(function (field) { return (field.type === 'text' || field.type === 'email') && seen(field) && (all[0].compareDocumentPosition(field) & 2); });" +
    " out = [names.length ? names[names.length - 1].value : '', all[0].value]; }); return out; })()"

internal fun typed(answer: String): Pair<String, String>? =
    runCatching { org.json.JSONArray(answer).let { it.getString(0) to it.getString(1) } }.getOrNull()?.takeIf { it.second.isNotEmpty() }

/** صفحة الراوتر نفسه، لا موقع يشبه عنوانه. */
internal fun isRouter(url: String?, address: String): Boolean {
    val uri = url?.toUri() ?: return false
    return (uri.scheme == "http" || uri.scheme == "https") && uri.host == address
}

/** قد تتغير الصفحة بين سؤالنا ووصول الأمر، فيفحص الأمر العنوان بنفسه لحظة تنفيذه. */
internal fun only(address: String, script: String) = "location.hostname === ${JSONObject.quote(address)} ? (${script.trim().removeSuffix(";")}) : 'away'"

/** يملأ الخانتين ثم يضغط زر الدخول كما يفعل المستخدم. */
internal fun enter(pass: Pass): String {
    val user = JSONObject.quote(pass.user)
    val password = JSONObject.quote(pass.password)
    return """
    (function () {
      $DOCS
      function put(field, value) {
        var plain = Object.getOwnPropertyDescriptor(field.ownerDocument.defaultView.HTMLInputElement.prototype, 'value');
        field.focus();
        plain.set.call(field, value);
        ['keydown', 'input', 'keyup', 'change', 'blur'].forEach(function (name) { field.dispatchEvent(new Event(name, { bubbles: true })); });
      }
      function label(node) { return ((node.value || '') + ' ' + (node.innerText || '') + ' ' + (node.title || '') + ' ' + (node.alt || '')).trim().toLowerCase(); }
      function score(node) {
        var text = label(node), id = ((node.id || '') + ' ' + (node.name || '') + ' ' + (typeof node.className === 'string' ? node.className : '')).toLowerCase();
        if (/forgot|language|help|reset|cancel|clear|log ?out|register|نسيت|إلغاء/.test(text + ' ' + id)) return 0;
        var n = 0;
        if (/^(log ?in|log ?on|sign ?in|login|ok|submit|enter|go|connexion|دخول|تسجيل الدخول|تسجيل دخول|登录|登 录)$/.test(text)) n += 4;
        else if (/log ?in|log ?on|sign ?in|دخول/.test(text) && text.length < 30) n += 2;
        if (/log_?-?in|log_?on|sign_?in|btn_?sub|submit/.test(id)) n += 2;
        if (node.type === 'submit' || node.type === 'image') n += 2;
        if (n > 0 && (node.tagName === 'BUTTON' || node.tagName === 'INPUT' || node.tagName === 'A')) n += 1;
        return n;
      }
      var all = docs(document, []);
      for (var i = 0; i < all.length; i++) {
        var doc = all[i], secret = secrets(doc)[0];
        if (!secret || !login(secret)) continue;
        var before = list(doc.querySelectorAll('input')).filter(function (field) {
          return (field.type === 'text' || field.type === 'email') && seen(field) && !field.readOnly && !field.disabled && (secret.compareDocumentPosition(field) & 2);
        });
        if (before.length) put(before[before.length - 1], $user);
        put(secret, $password);
        var best = null, most = 0;
        list(doc.querySelectorAll('input[type=submit],input[type=button],input[type=image],button,a,[onclick]')).filter(seen).forEach(function (node) {
          var n = score(node); if (n > most) { most = n; best = node; }
        });
        // مهلة قصيرة: بعض الصفحات تفعّل الزر بعد الكتابة.
        doc.defaultView.setTimeout(function () {
          if (best) { best.click(); return; }
          ['keydown', 'keypress', 'keyup'].forEach(function (name) { secret.dispatchEvent(new KeyboardEvent(name, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true })); });
          if (secret.form) { if (secret.form.requestSubmit) secret.form.requestSubmit(); else secret.form.submit(); }
        }, 300);
        return best ? 'click' : 'enter';
      }
      return 'none';
    })()
    """.trimIndent()
}
