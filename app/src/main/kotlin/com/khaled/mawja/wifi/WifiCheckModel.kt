package com.khaled.mawja.wifi

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khaled.mawja.AppStore
import com.khaled.mawja.Guard
import com.khaled.mawja.Outage
import com.khaled.mawja.Power
import com.khaled.mawja.router.RouterState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WifiCheckState(
    val running: Boolean = false,
    val done: Int = 0,
    val current: Item? = null,
    val findings: List<WifiFinding> = emptyList(),
    /** ما تبدّل عن الفحص السابق. ‏null: هذا أول فحص. */
    val changed: List<Changed>? = null,
    /** ضغط المستخدم إصلاحًا بعد آخر فحص. */
    val touched: Boolean = false,
) {
    val total get() = Item.entries.size
}

/** يعيش مع النشاط: تدوير الشاشة وترك التبويب لا يوقفان الفحص. */
class WifiCheckModel(application: Application) : AndroidViewModel(application) {
    private val probe = WifiProbe(application)
    private val guard = Guard(application)
    private val _state = MutableStateFlow(WifiCheckState())
    val state = _state.asStateFlow()
    private var job: Job? = null

    fun run(router: () -> RouterState?) {
        if (_state.value.running) return
        launch { measure(router) }
    }

    fun stop() {
        job?.cancel()
    }

    /** إصلاح في شاشة أخرى: المقارنة تنتظر الفحص التالي. */
    fun touched() = _state.update { it.copy(touched = true) }

    /** ما يصلحه التطبيق بنفسه، ثم فحص يقول ما تغيّر. */
    fun fix(fix: Fix, router: () -> RouterState?) {
        if (_state.value.running) return
        touched()
        launch {
            when (fix) {
                Fix.Rejoin -> if (Power.use { it.renewWifi() } == true) probe.settle()
                Fix.Dns -> guard.repairNames()
                else -> return@launch
            }
            measure(router)
        }
    }

    private fun launch(block: suspend () -> Unit) {
        _state.update { it.copy(running = true, done = 0, current = null) }
        job = viewModelScope.launch {
            try {
                block()
            } finally {
                _state.update { it.copy(running = false, current = null) }
            }
        }
    }

    private suspend fun measure(router: () -> RouterState?) {
        val app = AppStore(getApplication()).state.first()
        val drops = if (app.logging) drops(app.outages, System.currentTimeMillis()).takeIf { it > 0 || app.outages.isNotEmpty() } else null // سجل بدأ الآن لا يقول شيئًا بعد.
        val facts = probe.run(router(), drops) { done, item -> _state.update { it.copy(done = maxOf(it.done, done), current = item) } }
        val findings = WifiAudit.of(facts)
        _state.update { old ->
            old.copy(findings = findings, changed = if (old.touched && old.findings.isNotEmpty()) WifiAudit.changed(old.findings, findings) else null, touched = false)
        }
    }

    companion object {
        fun drops(log: List<Outage>, now: Long) = log.count { it.wifi && now - it.end < 86_400_000 }
    }
}
