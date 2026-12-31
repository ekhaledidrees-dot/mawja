package com.khaled.mawja

import android.app.Application
import android.os.Looper
import com.khaled.mawja.router.PageLogin
import com.khaled.mawja.router.Phase
import com.khaled.mawja.router.Reads
import com.khaled.mawja.router.RouterModel
import com.khaled.mawja.router.Step
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetSocketAddress

/** الرحلة كلها من كتابة كلمة السر إلى اللوحة. كل نهاية فيها يجب أن تُظهر شيئًا. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RouterModelTest {
    private var server: HttpServer? = null

    private class Model(app: Application) : RouterModel(app) {
        override fun way() = Way(null, "127.0.0.1", "127.0.0.1") { it.openConnection() }
    }

    /** صفحة الراوتر على المنفذ 80 كما في البيت. */
    private fun router(answer: (HttpExchange, Boolean) -> Pair<Int, String>): Model {
        val http = runCatching { HttpServer.create(InetSocketAddress("127.0.0.1", 80), 0) }.getOrNull()
        assumeTrue("المنفذ 80 غير متاح هنا", http != null)
        http!!.createContext("/") { call ->
            val (code, text) = answer(call, "SID=9" in call.requestHeaders.getFirst("Cookie").orEmpty())
            val bytes = text.toByteArray()
            call.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            call.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
        }
        http.start()
        server = http
        return Model(RuntimeEnvironment.getApplication())
    }

    @After fun stop() { server?.stop(0) }

    private fun wait(model: RouterModel, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done() && System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue("$what: ${model.state.value}", done())
    }

    private val inner = mapOf(
        "/main.html" to "<frameset><frame src='/menu.html'></frameset>",
        "/menu.html" to "<a href='/wl.html'>w</a><a href='/dhcp.html'>d</a>",
        "/wl.html" to "<script>var wlSsid='Dar'; var wlWpaPsk='0933112233';</script>",
        "/dhcp.html" to "<table><tr><td>Samer</td><td>aa:bb:cc:01:02:03</td><td>192.168.1.7</td></tr></table>",
    )

    @Test fun unknownRouterIsEnteredThroughItsPageAndRead() {
        val model = router { call, inside -> if (inside) (inner[call.requestURI.path]?.let { 200 to it } ?: (404 to "no")) else 200 to "<title>Box G200</title><input type=password id=p>" }
        model.find()
        wait(model, "unknown") { model.state.value.phase == Phase.Unknown }
        model.enter("admin", "secret77")
        assertTrue("الدخول يفتح صفحة الراوتر", model.state.value.viaPage)
        assertEquals("secret77", model.saved()?.password)
        model.inside("http://127.0.0.1/main.html", "SID=9", false)
        wait(model, "ready") { model.state.value.phase == Phase.Ready && !model.state.value.loadingDevices }
        val now = model.state.value
        assertTrue(now.readOnly)
        assertFalse("نعود إلى اللوحة وحدنا", now.viaPage)
        assertEquals("Dar", now.wifi.single().ssid)
        assertEquals("Samer", now.devices.single().name)
        assertFalse("secret77" in model.report("t"))
        assertFalse("0933112233" in model.report("t"))
    }

    @Test fun acceptedLoginWithNothingReadableGoesToThePage() {
        // هذا ما كان يعرض لوحة فارغة بلا كلمة.
        val model = router { call, _ ->
            when (call.requestURI.path) {
                "/" -> 200 to "<form action='/Forms/login_security_1'></form>"
                "/status/status_deviceinfo.htm" -> 200 to "<html>other</html>"
                else -> 404 to "no"
            }
        }
        model.find()
        wait(model, "login") { model.state.value.phase == Phase.NeedsLogin }
        model.enter("admin", "secret77")
        wait(model, "page") { model.state.value.viaPage }
        assertEquals("secret77", model.saved()?.password)
    }

    @Test fun knownRouterOpensItsPanel() {
        val model = router { call, _ ->
            when (call.requestURI.path) {
                "/" -> 200 to "<form action='/Forms/login_security_1'></form>"
                "/basic/home_wlan.htm" -> 200 to "<form><input name=ESSID value=Beit><input name=PreSharedKey value=zaytoun-2024><input name=Channel_ID value=00000006></form>"
                else -> 200 to "<html>status</html>"
            }
        }
        model.find()
        wait(model, "login") { model.state.value.phase == Phase.NeedsLogin }
        model.enter("admin", "secret77")
        wait(model, "ready") { model.state.value.phase == Phase.Ready && !model.state.value.loadingDevices }
        assertFalse(model.state.value.viaPage)
        assertFalse(model.state.value.readOnly)
        assertEquals("Beit", model.state.value.wifi.single().ssid)
    }

    @Test fun strangeAnswerGoesToThePage() {
        val model = router { call, _ -> if (call.requestURI.path == "/") 200 to "<form action='/Forms/login_security_1'></form>" else 500 to "x" }
        model.find()
        wait(model, "login") { model.state.value.phase == Phase.NeedsLogin }
        model.enter("admin", "secret77")
        wait(model, "page") { model.state.value.viaPage }
    }

    @Test fun insideButUnreadableSaysSo() {
        val model = router { _, _ -> 200 to "<title>Box G200</title><p>canvas</p>" }
        model.find()
        wait(model, "unknown") { model.state.value.phase == Phase.Unknown }
        model.enter("admin", "secret77")
        model.inside("http://127.0.0.1/", null, false)
        wait(model, "nothing") { model.state.value.reading == Reads.Nothing }
        assertNotNull(model.report("t"))
    }

    // ---- النظر إلى الصفحة

    private fun PageLogin.see(vararg looks: String, saved: Boolean = true, basic: Boolean = false) = looks.count { see(it, saved, basic) }

    @Test fun passwordIsSentOnceAndOnlyOnce() {
        val page = PageLogin()
        assertEquals(1, page.see("wait", "1,900,pwd,0", "1,900,pwd,0"))
        assertEquals(Step.Entering, page.step)
        repeat(20) { assertEquals(0, page.see("1,900,pwd,0")) }
        assertEquals(Step.Refused, page.step)
        // أكمل المستخدم بيده.
        page.see("0,5000,,0", "0,5000,,0", "0,5000,,0")
        assertEquals(Step.Inside, page.step)
    }

    @Test fun otherSecretAfterLoginMeansInside() {
        val page = PageLogin()
        page.see("1,900,pwd,0", "1,7000,wifi_quick,0", "1,7000,wifi_quick,0", "1,7000,wifi_quick,0")
        assertEquals(Step.Inside, page.step)
    }

    @Test fun settingsPageIsNeverFilled() {
        val page = PageLogin()
        assertEquals(0, page.see("0,25000,,1", "0,25000,,1", "0,25000,,1"))
        assertEquals(Step.Inside, page.step)
    }

    @Test fun emptyPageIsNotALogin() {
        val page = PageLogin()
        repeat(30) { page.see("0,0,,0") }
        assertEquals(Step.Open, page.step)
    }
}
