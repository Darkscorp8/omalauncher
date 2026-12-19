package dev.omalauncher.jobs

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import dev.omalauncher.App
import dev.omalauncher.system.declares

interface JobScheduleBackend {
    fun scheduleStandard(
        jobId: String,
        delayMs: Long,
        persisted: Boolean,
        revision: String? = null,
        scheduledAtMs: Long? = null,
    )

    fun scheduleExact(
        jobId: String,
        triggerAtMs: Long,
        revision: String? = null,
    ): Boolean

    fun cancel(jobId: String)

    fun canUseExact(): Boolean
}

class AndroidJobScheduleBackend(
    private val context: Context,
) : JobScheduleBackend {
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)

    override fun canUseExact(): Boolean {
        if (!context.declares(Manifest.permission.SCHEDULE_EXACT_ALARM)) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()
    }

    @SuppressLint("MissingPermission")
    override fun scheduleStandard(
        jobId: String,
        delayMs: Long,
        persisted: Boolean,
        revision: String?,
        scheduledAtMs: Long?,
    ) {
        val extras =
            PersistableBundle().apply {
                putString(EXTRA_JOB_ID, jobId)
                if (revision != null) putString(EXTRA_REVISION, revision)
                if (scheduledAtMs != null) putLong(EXTRA_SCHEDULED_AT_MS, scheduledAtMs)
            }
        val info =
            JobInfo
                .Builder(platformId(jobId), ComponentName(context, AgentJobService::class.java))
                .setMinimumLatency(delayMs.coerceAtLeast(0L))
                .setPersisted(persisted && context.declares(Manifest.permission.RECEIVE_BOOT_COMPLETED))
                .setExtras(extras)
                .build()
        scheduler.schedule(info)
    }

    override fun scheduleExact(
        jobId: String,
        triggerAtMs: Long,
        revision: String?,
    ): Boolean {
        if (!canUseExact()) return false
        return runCatching {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, alarmIntent(jobId, revision, triggerAtMs))
            true
        }.getOrDefault(false)
    }

    override fun cancel(jobId: String) {
        scheduler.cancel(platformId(jobId))
        alarms.cancel(alarmIntent(jobId))
    }

    private fun alarmIntent(
        jobId: String,
        revision: String? = null,
        scheduledAtMs: Long? = null,
    ): PendingIntent {
        val intent =
            Intent(context, JobAlarmReceiver::class.java).apply {
                action = ACTION_RUN_ALARM
                putExtra(EXTRA_JOB_ID, jobId)
                if (revision != null) putExtra(EXTRA_REVISION, revision)
                if (scheduledAtMs != null) putExtra(EXTRA_SCHEDULED_AT_MS, scheduledAtMs)
            }
        return PendingIntent.getBroadcast(
            context,
            platformId(jobId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun platformId(jobId: String): Int = 20_000 + (jobId.hashCode() and 0x7FFF)

    companion object {
        const val ACTION_RUN_ALARM = "dev.omalauncher.action.RUN_AGENT_JOB_ALARM"
        const val EXTRA_JOB_ID = "job_id"
        const val EXTRA_REVISION = "revision"
        const val EXTRA_SCHEDULED_AT_MS = "scheduled_at_ms"
    }
}

class JobCoordinator(
    private val store: JobStore,
    private val runner: JobRunner,
    private val backend: JobScheduleBackend,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun canUseExact(): Boolean = backend.canUseExact()

    fun reconcile(recoverMissed: Boolean = true) {
        val now = clock()
        val entries = store.currentEntries()
        for (entry in entries) {
            reconcileEntry(entry, now, recoverMissed)
        }
    }

    private fun scheduleBackend(
        entry: JobEntry,
        triggerAtMs: Long,
        now: Long,
        digest: String,
    ) {
        val id = entry.spec.id
        val wantExact = entry.spec.exact && store.settings().exactMode && backend.canUseExact()
        val scheduledExact = wantExact && backend.scheduleExact(id, triggerAtMs, digest)
        if (!scheduledExact) {
            backend.scheduleStandard(
                id,
                (triggerAtMs - now).coerceAtLeast(0L),
                persisted = true,
                revision = digest,
                scheduledAtMs = triggerAtMs,
            )
        }
    }

    private fun reconcileEntry(
        entry: JobEntry,
        now: Long,
        recoverMissed: Boolean,
    ) {
        val id = entry.spec.id
        if (entry.paused || !entry.approved) {
            backend.cancel(id)
            store.clearOccurrence(id)
            return
        }
        val digest = JobToml.digest(entry.spec)
        val existingPlanned = store.plannedOccurrence(id)
        if (existingPlanned != null &&
            existingPlanned.revision == digest &&
            existingPlanned.claimedAtMs == null
        ) {
            val isPendingDelivery = isIncomingDelivery(id, digest, existingPlanned.scheduledAtMs)
            if (recoverMissed && !isPendingDelivery && now - existingPlanned.scheduledAtMs >= MISSED_GRACE_MS) {
                if (store.claimOccurrence(id, digest, existingPlanned.scheduledAtMs)) {
                    if (entry.spec.onMissed == MissedPolicy.RUN_ONCE) {
                        runner.startJob(entry.spec, runLate = true, source = RunSource.SCHEDULED)
                    }
                }
            } else {
                if (recoverMissed || existingPlanned.scheduledAtMs > now) {
                    scheduleBackend(entry, existingPlanned.scheduledAtMs, now, digest)
                }
                return
            }
        }
        val nextMs = entry.nextRunAtMs
        if (nextMs != null) {
            store.planOccurrence(id, digest, nextMs)
            scheduleBackend(entry, nextMs, now, digest)
        } else {
            backend.cancel(id)
        }
    }

    fun dispatchScheduled(
        jobId: String,
        expectedRevision: String? = null,
        expectedScheduledAtMs: Long? = null,
    ) {
        clearIncomingDelivery(jobId)
        val now = clock()
        val entry = store.find(jobId) ?: return
        if (entry.paused || !entry.approved) {
            backend.cancel(jobId)
            store.clearOccurrence(jobId)
            return
        }
        val digest = JobToml.digest(entry.spec)
        val planned = store.plannedOccurrence(jobId)
        if (expectedRevision != null && planned?.revision != expectedRevision) return
        if (expectedScheduledAtMs != null && planned?.scheduledAtMs != expectedScheduledAtMs) return
        if (planned != null &&
            planned.revision == digest &&
            planned.claimedAtMs == null &&
            planned.scheduledAtMs <= now
        ) {
            if (!store.claimOccurrence(jobId, digest, planned.scheduledAtMs)) return
            val late = now - planned.scheduledAtMs > LATE_THRESHOLD_MS
            runner.startJob(entry.spec, runLate = late, source = RunSource.SCHEDULED)
        }
        reconcileEntry(entry, now, recoverMissed = false)
    }

    companion object {
        private const val MISSED_GRACE_MS = 10_000L
        private const val LATE_THRESHOLD_MS = 60_000L

        private data class IncomingDelivery(
            val jobId: String,
            val revision: String?,
            val scheduledAtMs: Long?,
        )

        private val incomingDeliveries = java.util.concurrent.ConcurrentHashMap<String, IncomingDelivery>()

        fun noteIncomingDelivery(
            jobId: String,
            revision: String?,
            scheduledAtMs: Long?,
        ) {
            incomingDeliveries[jobId] = IncomingDelivery(jobId, revision, scheduledAtMs)
        }

        private fun clearIncomingDelivery(jobId: String) {
            incomingDeliveries.remove(jobId)
        }

        private fun isIncomingDelivery(
            jobId: String,
            revision: String,
            scheduledAtMs: Long,
        ): Boolean {
            val d = incomingDeliveries[jobId] ?: return false
            if (d.revision != null && d.revision != revision) return false
            if (d.scheduledAtMs != null && d.scheduledAtMs != scheduledAtMs) return false
            return true
        }
    }
}

class AgentJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val jobId = params.extras.getString(AndroidJobScheduleBackend.EXTRA_JOB_ID) ?: return false
        val revision = params.extras.getString(AndroidJobScheduleBackend.EXTRA_REVISION)
        val scheduledAtMs =
            if (params.extras.containsKey(AndroidJobScheduleBackend.EXTRA_SCHEDULED_AT_MS)) {
                params.extras.getLong(AndroidJobScheduleBackend.EXTRA_SCHEDULED_AT_MS)
            } else {
                null
            }
        val app = application as? App ?: return false
        JobCoordinator.noteIncomingDelivery(jobId, revision, scheduledAtMs)
        app.whenStarted { it.jobCoordinator.dispatchScheduled(jobId, revision, scheduledAtMs) }
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}

class JobAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val jobId = intent.getStringExtra(AndroidJobScheduleBackend.EXTRA_JOB_ID) ?: return
        val revision = intent.getStringExtra(AndroidJobScheduleBackend.EXTRA_REVISION)
        val scheduledAtMs =
            if (intent.hasExtra(AndroidJobScheduleBackend.EXTRA_SCHEDULED_AT_MS)) {
                intent.getLongExtra(AndroidJobScheduleBackend.EXTRA_SCHEDULED_AT_MS, -1L).takeIf { it >= 0L }
            } else {
                null
            }
        val app = context.applicationContext as? App ?: return
        JobCoordinator.noteIncomingDelivery(jobId, revision, scheduledAtMs)
        app.whenStarted { it.jobCoordinator.dispatchScheduled(jobId, revision, scheduledAtMs) }
    }
}

class JobBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as? App ?: return
        app.whenStarted { it.jobCoordinator.reconcile() }
    }
}
