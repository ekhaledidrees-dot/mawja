package com.khaled.mawja

import android.content.Context
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** بلاطة الإعدادات السريعة: تثبيت 4G على شريحة الإنترنت، ولمسة ثانية تعيد التلقائي. */
class ModeTile : TileService() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Language.wrap(base))

    private val cellular by lazy { Cellular(applicationContext) }

    override fun onStartListening() {
        // الوصل بعملية التحكم يأخذ لحظة بعد تشغيل التطبيق، وقبله لا نعرف الحالة.
        scope.launch { show(if (ready()) locked() else null) }
    }

    override fun onClick() {
        scope.launch {
            val sim = dataSim()
            val locked = if (sim != null && ready()) locked() else null
            if (sim == null || locked == null) return@launch openApp()
            // تغيير الشبكة يقطع المكالمة الجارية.
            if (cellular.inCall()) return@launch openApp()
            show(!locked)
            Hold.switch(PhoneModem(cellular), sim, if (locked) NetMode.Auto else NetMode.Only4)
            show(locked())
        }
    }

    private suspend fun ready(): Boolean {
        Power.refreshState()
        return withTimeoutOrNull(4_000) { Power.state.first { it == PowerState.Ready } } != null
    }

    private suspend fun dataSim() = withContext(Dispatchers.IO) {
        cellular.sims().let { list -> list.firstOrNull(Sim::usesData) ?: list.firstOrNull() }
    }

    /** null: لا نعرف، لأن التحكم غير مفعّل. */
    private suspend fun locked(): Boolean? {
        val sim = dataSim() ?: return null
        ModeSwitch.wanted.value[sim.subId]?.let { return it == NetMode.Only4 || it.floor == 4 }
        val mask = Power.use { it.getAllowed(sim.slot, sim.subId) }?.takeIf { it > 0 } ?: return null
        val kept = AppStore(applicationContext).holds.first()[sim.subId]
        return NetMode.of(mask, kept = kept).let { it == NetMode.Only4 || it?.floor == 4 }
    }

    private fun show(locked: Boolean?) {
        val tile = qsTile ?: return
        tile.state = if (locked == true) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_4g)
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        // المراقبة والرجوع التلقائي يكملان بعد إغلاق لوحة الإعدادات.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }
}
