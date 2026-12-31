package com.khaled.mawja

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.RouteInfo
import android.os.Build
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.khaled.mawja.router.Pass
import com.khaled.mawja.router.base64
import com.khaled.mawja.router.enter
import com.khaled.mawja.router.isRouter
import com.khaled.mawja.router.only
import com.khaled.mawja.share.Share
import com.khaled.mawja.share.ShareService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import java.net.InetAddress

/** التطبيق الحقيقي من أول تشغيل على أندرويد 7.0 و7.1 و8.0. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 25, 26], qualifiers = "ar-w360dp-h780dp-xhdpi")
class OldAndroidTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun still() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    private fun text(id: Int) = rule.activity.getString(id)

    private fun shown(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun walk() {
        Tab.entries.forEach { tab ->
            shown(text(tab.label))
            rule.onAllNodesWithText(text(tab.label)).onLast().performClick()
            rule.waitForIdle()
        }
    }

    private fun skipTour() {
        // مخزن الإعدادات واحد لكل الاختبارات في العملية نفسها: الجولة تظهر في أولها فقط.
        val skip = text(R.string.tour_skip)
        rule.waitUntil(20_000) { listOf(skip, text(Tab.Network.label)).any { rule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } }
        if (rule.onAllNodesWithText(skip).fetchSemanticsNodes().isNotEmpty()) rule.onNodeWithText(skip).performClick()
    }

    @Test fun firstLaunchThenEveryTab() {
        skipTour()
        assertEquals("الرئيسية", text(Tab.Network.label))
        assertTrue(rule.activity.resources.getBoolean(R.bool.is_rtl))
        walk()
        assertEquals(PowerState.Unsupported, Power.state.value)
    }

    @Test fun languageChosenInTheAppWins() {
        skipTour()
        assertTrue("تعاد الشاشة باليد قبل أندرويد 13", Language.set(app, Language.English))
        rule.activityRule.scenario.recreate()
        assertEquals("Home", text(Tab.Network.label))
        assertEquals(false, rule.activity.resources.getBoolean(R.bool.is_rtl))
        walk()
        Language.set(app, Language.Arabic)
        rule.activityRule.scenario.recreate()
        assertEquals("الرئيسية", text(Tab.Network.label))
        assertEquals(Language.Arabic, Language.current(app))
        walk()
    }

    @Test fun notesWithoutChannels() {
        Notes.post(app, Notes.ROUTER, R.string.notes_channel, "x")
        val notes = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        assertEquals(1, notes.size)
        assertEquals("x", notes[0].extras.getString(Notification.EXTRA_TEXT))
    }

    @Test fun servicesShowTheirNote() {
        listOf(HoldService::class.java, ShareService::class.java).forEach { kind ->
            val service = Robolectric.buildService(kind).create().startCommand(0, 1).get()
            assertNotNull(kind.simpleName, shadowOf(service).lastForegroundNotification)
        }
    }

    @Test fun datesAndBase64() {
        assertEquals("YTpi", base64("a:b"))
        assertTrue(Format.bytes(1_500_000).isNotEmpty())
        assertNotNull(java.time.LocalDate.now().withDayOfMonth(1))
    }

    @Test fun mobileUsageIsUnknownWithoutThePhonePermission() {
        // قبل أندرويد 9 لا يُقرأ بلا رقم المشترك: «لا نعرف»، لا صفر.
        assertNull(Subscriber.all(app))
        assertNull(Usage(app).mobile(java.time.LocalDate.now(), java.time.ZoneId.systemDefault()))
    }

    private fun route(gateway: String): RouteInfo {
        val everything = IpPrefix::class.java.getDeclaredConstructor(InetAddress::class.java, Int::class.javaPrimitiveType).newInstance(InetAddress.getByName("0.0.0.0"), 0)
        return RouteInfo::class.java.getDeclaredConstructor(IpPrefix::class.java, InetAddress::class.java).newInstance(everything, InetAddress.getByName(gateway))
    }

    /** أندرويد 7 لا يرسل عند التسجيل غير onAvailable. */
    @Config(sdk = [24, 25])
    @Test fun sharingKnowsTheWifiFromOnAvailableAlone() {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val before = shadowOf(connectivity).networkCallbacks.toSet()
        Robolectric.buildService(ShareService::class.java).create()
        val callback = (shadowOf(connectivity).networkCallbacks - before).single()
        val ip = InetAddress.getByName("192.168.1.14")
        val link = LinkProperties::class.java.getConstructor().newInstance()
        val address = LinkAddress::class.java.getDeclaredConstructor(InetAddress::class.java, Int::class.javaPrimitiveType).newInstance(ip, 24)
        LinkProperties::class.java.getMethod("addLinkAddress", LinkAddress::class.java).invoke(link, address)
        LinkProperties::class.java.getMethod("addRoute", RouteInfo::class.java)
            .invoke(link, route("192.168.1.1"))
        val network = ShadowNetwork.newInstance(77)
        shadowOf(connectivity).setLinkProperties(network, link)
        assertEquals(false, Share.state.value.wifi)
        callback.onAvailable(network)
        rule.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(Share.state.value.wifi)
    }

    @Config(sdk = [24, 29, 30, 35])
    @Test fun onlyTheDataSimIsMeasuredBeforeAndroid11() {
        val second = Sim(2, 1, "MTN", 4, "4G", -90, null, usesData = false, inService = true)
        assertEquals(Build.VERSION.SDK_INT >= 30, canMeasure(second, several = true))
        assertTrue(canMeasure(second, several = false))
        assertTrue(canMeasure(second.copy(usesData = true), several = true))
    }

    @Test fun savedPasswordStaysOnTheRouter() {
        val router = "192.168.1.1"
        listOf("http://192.168.1.1/", "https://192.168.1.1/login.html", "http://192.168.1.1:8080/x").forEach { assertTrue(it, isRouter(it, router)) }
        listOf(
            null, "", "about:blank", "http://192.168.1.10/", "http://192.168.1.1.evil.com/", "http://192.168.1.1@evil.com/",
            "https://evil.com/?u=http://192.168.1.1/", "http://tplinkwifi.net/", "javascript:192.168.1.1", "file://192.168.1.1/x",
        ).forEach { assertEquals(it, false, isRouter(it, router)) }
        assertTrue(only(router, enter(Pass("admin", "s"))).startsWith("location.hostname === \"192.168.1.1\" ? ("))
    }
}
