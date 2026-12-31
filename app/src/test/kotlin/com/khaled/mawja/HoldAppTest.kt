package com.khaled.mawja

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import android.telephony.ServiceState
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSubscriptionManager
import java.time.Duration

/** التطبيق كاملًا: أول فتح، والخدمة بعد تشغيل الهاتف. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ar-w360dp-h780dp-xhdpi")
class HoldAppTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val app get() = RuntimeEnvironment.getApplication()

    /** ساعة المحاكاة لا تمشي وحدها، والقرص يعمل في خيط آخر. */
    private fun until(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            if (done()) return
            Thread.sleep(20)
        }
        rule.onRoot().printToLog("MawjaTest")
        fail()
    }

    /** الحلقة الحقيقية مع هاتف أندرويد وهمي ومودم وهمي. */
    @Test fun phoneIsBroughtBackUnlessACallIsOn() {
        val phone = app.getSystemService(TelephonyManager::class.java)
        val shadow = shadowOf(phone)
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        shadowOf(app.getSystemService(SubscriptionManager::class.java)).setActiveSubscriptionInfos(
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(1).setSimSlotIndex(0).setCarrierName("سيريتل").buildSubscriptionInfo(),
        )
        shadow.setTelephonyManagerForSubscriptionId(1, phone)
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        fun network(type: Int) {
            shadow.setDataNetworkType(type)
            shadow.setVoiceNetworkType(type)
            shadow.setServiceState(ServiceState().apply { setState(ServiceState.STATE_IN_SERVICE) })
        }
        val log = ArrayList<String>()
        Hold.modem = object : Modem {
            override suspend fun current(sim: Sim) = NetMode.Keep4.mask
            override suspend fun allow(sim: Sim, mask: Long, undo: Long) = log.add("all")
            override suspend fun lift(sim: Sim, mask: Long, full: Long) = log.add("only4").also { if (log.size < 4) network(TelephonyManager.NETWORK_TYPE_LTE) }
            override suspend fun keep(sim: Sim) = Unit
            override suspend fun read(subId: Int) = Cellular(app).sims().single()
        }
        val store = AppStore(app)
        runBlocking { store.setHold(1, NetMode.Keep4) }
        network(TelephonyManager.NETWORK_TYPE_LTE)
        val job = CoroutineScope(Dispatchers.Main).launch { Hold.watch(1, NetMode.Keep4) }
        fun pass(seconds: Long) = repeat((seconds * 10).toInt()) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(3) // قراءات الهاتف في خيط آخر.
        }
        pass(20)
        assertEquals("على 4G لا نفعل شيئًا", emptyList<String>(), log)

        network(TelephonyManager.NETWORK_TYPE_UMTS)
        shadow.setCallState(TelephonyManager.CALL_STATE_OFFHOOK)
        pass(30)
        assertEquals("مكالمة جارية", emptyList<String>(), log)

        shadow.setCallState(TelephonyManager.CALL_STATE_IDLE)
        pass(2)
        assertEquals(emptyList<String>(), log)
        until { log.size == 2 }
        assertEquals(listOf("only4", "all"), log)

        // الإشارة ثابتة دقيقتين ثم ينزل، والرفع هذه المرة لا ينجح، ثم يرن الهاتف في منتصفه.
        pass(120)
        network(TelephonyManager.NETWORK_TYPE_UMTS)
        log += "low"
        until { log.last() == "only4" }
        pass(3)
        assertEquals("ما زال يحاول", "only4", log.last())
        shadow.setCallState(TelephonyManager.CALL_STATE_RINGING)
        pass(1)
        assertEquals("عادت كل الأجيال فور الرنين", "all", log.last())
        pass(60)
        assertEquals(5, log.size)
        job.cancel()
        until { job.isCompleted }
    }

    /** سامسونج تعيد نوع الشبكة إلى أصله عند تبديل شريحة الإنترنت. */
    @Test fun aChoiceThePhoneChangesComesBack() {
        val phone = app.getSystemService(TelephonyManager::class.java)
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE)
        shadowOf(app.getSystemService(SubscriptionManager::class.java)).setActiveSubscriptionInfos(
            ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder().setId(7).setSimSlotIndex(0).setCarrierName("MTN").buildSubscriptionInfo(),
        )
        shadowOf(phone).setTelephonyManagerForSubscriptionId(7, phone)
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_TELEPHONY, true)
        var mask = NetMode.Only4.mask
        val written = ArrayList<Long>()
        Hold.modem = object : Modem {
            override suspend fun current(sim: Sim) = mask
            override suspend fun allow(sim: Sim, mask: Long, undo: Long) = written.add(mask).also { _ -> setMask(mask) }
            private fun setMask(next: Long) { mask = next }
            override suspend fun keep(sim: Sim) = Unit
            override suspend fun read(subId: Int) = Cellular(app).sims().single()
        }
        val store = AppStore(app)
        runBlocking { store.setHold(7, NetMode.Only4) }
        val job = CoroutineScope(Dispatchers.Main).launch { Hold.watch(7, NetMode.Only4) }
        fun pass() = repeat(80) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            Thread.sleep(3)
        }
        fun phoneResets() {
            mask = NetMode.Auto.mask
            app.sendBroadcast(Intent("android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED"))
            pass()
        }
        pass()
        assertEquals(emptyList<Long>(), written)
        repeat(3) { phoneResets() }
        assertEquals(List(3) { NetMode.Only4.mask }, written)
        assertEquals(NetMode.Only4.mask, mask)
        phoneResets()
        assertEquals("الرابعة: لا نعانده", 3, written.size)
        assertEquals(null, runBlocking { store.holds.first()[7] })
        job.cancel()
        until { job.isCompleted }
    }

    @Test fun cardsShowOnceAndAgainFromSettings() {
        until { runCatching { rule.onNodeWithText("تخطي").assertExists() }.isSuccess }
        rule.onNodeWithText("تخطي").performClick()
        until { runBlocking { AppStore(app).state.first().toured } }
        rule.activityRule.scenario.recreate()
        rule.onNodeWithText("تخطي").assertDoesNotExist()
        rule.onNodeWithContentDescription("الإعدادات").performClick()
        rule.onNodeWithText("بطاقات موجة").performScrollTo().performClick()
        rule.onNodeWithText("التالي").performClick()
        rule.onNodeWithText("2 / 30", substring = true).assertExists()
        rule.onNodeWithText("إغلاق").performClick()
        rule.onNodeWithText("من أنا").performScrollTo().performClick()
        rule.onNodeWithText("ادعم موجة").performScrollTo().performClick()
        rule.onNodeWithText("داخل سوريا", substring = true).assertExists()
    }

    @Test fun choiceIsKeptAndStartsTheServiceAfterBoot() {
        val store = AppStore(app)
        runBlocking {
            store.setHold(1, NetMode.Keep4)
            store.setHold(2, NetMode.Keep54)
            store.setHold(2, NetMode.Only3)
            store.setHold(3, NetMode.Auto)
            assertEquals(mapOf(1 to NetMode.Keep4, 2 to NetMode.Only3), store.holds.first())
        }
        while (shadowOf(app).nextStartedService != null) Unit
        HoldReceiver().onReceive(app, Intent("other"))
        app.sendBroadcast(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(app.packageName))
        until { shadowOf(app).peekNextStartedService()?.component?.className == HoldService::class.java.name }

        val service = Robolectric.buildService(HoldService::class.java, Intent()).create().startCommand(0, 1)
        val note = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.last { it.channelId == "hold" }
        assertEquals("تثبيت الشبكة", note.extras.getString(Notification.EXTRA_TITLE))
        assertNull(note.extras.getString(Notification.EXTRA_TEXT))
        assertEquals("إيقاف", note.actions.single().title.toString())
        assertTrue(HoldService.running)
        Hold.stop()
        until { runBlocking { store.holds.first().isEmpty() } }
        service.destroy()
        assertTrue(!HoldService.running)
    }
}
