package com.khaled.mawja

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.khaled.mawja.house.Housekeeper
import com.khaled.mawja.house.Houses
import com.khaled.mawja.house.Rules
import com.khaled.mawja.router.RouterWatch
import com.khaled.mawja.router.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalTime

/** جولة واحدة كل ربع ساعة لحد البيانات وسجل الانقطاع معًا: إيقاظ واحد للهاتف لا اثنان. لا تعمل إن لم يُفعّل شيء. */
class WatchJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val works = java.util.concurrent.ConcurrentHashMap<Int, Job>()

    override fun onStartJob(parameters: JobParameters): Boolean {
        works[parameters.jobId] = scope.launch {
            // السجل أولًا وعلى حدة: إعادة وصل التحكم قد تأخذ دقيقة.
            val log = launch { runCatching { Outages.sample() } }
            runCatching { Planner.check() }
            runCatching { RouterWatch.check(applicationContext) }
            runCatching { Housekeeper.check(applicationContext) }
            log.join()
            jobFinished(parameters, false)
            works.remove(parameters.jobId)
            // جدولة مهمة بالرقم نفسه توقف الجارية، فننتظر حتى لا يعمل شيء.
            sync(applicationContext, edge = works.isEmpty())
        }
        return true
    }

    override fun onStopJob(parameters: JobParameters): Boolean {
        works.remove(parameters.jobId)?.cancel()
        return true
    }

    companion object {
        /** edge: جدول موعد التغيير القادم أيضًا. لا يُطلب من داخل مهمة ما زالت تعمل. */
        suspend fun sync(context: Context, edge: Boolean = true) {
            val store = AppStore(context)
            val plan = store.plan.first()
            val house = Houses.load(context)
            val on = plan.limit > 0 || plan.cut != 0L || store.logging.first() || (store.routerWatch.first() && Vault(context).any()) || house.active
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!on) {
                jobs.cancel(EDGE)
                return jobs.cancel(ID)
            }
            // وقت النوم وبداية اليوم لا ينتظران ربع الساعة.
            if (edge && house.active) {
                val wait = LocalTime.now().let { Rules.untilNext(house, it.hour * 60 + it.minute) * 60_000L - it.second * 1_000L }
                jobs.schedule(JobInfo.Builder(EDGE, ComponentName(context, WatchJob::class.java)).setMinimumLatency(wait).setOverrideDeadline(wait + 120_000).build())
            }
            if (jobs.getPendingJob(ID) != null) return
            // بلا شرط شبكة: الانقطاع نفسه هو ما نبحث عنه.
            jobs.schedule(JobInfo.Builder(ID, ComponentName(context, WatchJob::class.java)).setPeriodic(15 * 60_000L).setPersisted(true).build())
        }

        private const val ID = 2
        private const val EDGE = 6
    }
}
