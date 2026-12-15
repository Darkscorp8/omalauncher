package dev.omalauncher.jobs

import android.os.FileObserver
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import dev.omalauncher.upgrade.mapObjects
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class ApprovedRevision(
    val digest: String,
    val agent: String,
    val mode: JobMode,
    val approvedAtMs: Long,
)

data class PlannedOccurrence(
    val jobId: String,
    val revision: String,
    val scheduledAtMs: Long,
    val claimedAtMs: Long? = null,
)

data class JobSettings(
    val retentionCount: Int = DEFAULT_RETENTION,
    val dailyLimit: Int = DEFAULT_DAILY_LIMIT,
    val exactMode: Boolean = false,
) {
    companion object {
        const val DEFAULT_RETENTION = 20
        const val DEFAULT_DAILY_LIMIT = 50
    }
}

data class DailyRunCounter(
    val date: String,
    val count: Int,
)

enum class RunStatus(
    val wire: String,
) {
    RUNNING("running"),
    DONE("done"),
    FAILED("failed"),
    CANCELLED("cancelled"),
    INTERRUPTED("interrupted"),
    SKIPPED("skipped"),
    ;

    val isTerminal: Boolean get() = this != RUNNING

    companion object {
        fun parse(raw: String?): RunStatus? = entries.firstOrNull { it.wire == raw }
    }
}

data class RunApprovalEvent(
    val id: String,
    val summary: String,
    val decision: String,
    val atMs: Long,
)

data class RunRecord(
    val runId: String,
    val jobId: String,
    val revision: String,
    val agent: String,
    val mode: JobMode,
    val status: RunStatus,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val exitCode: Int? = null,
    val sessionId: String? = null,
    val summary: String? = null,
    val skipReason: String? = null,
    val runLate: Boolean = false,
    val approvals: List<RunApprovalEvent> = emptyList(),
)

data class JobEntry(
    val spec: JobSpec,
    val approved: Boolean,
    val paused: Boolean,
    val nextRunAtMs: Long?,
    val lastRun: RunRecord?,
)

class JobStore(
    val jobsDir: File,
    val runsDir: File,
    private val stateFile: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val lock = Any()
    private val errorsDir get() = File(jobsDir, ".errors")

    private var approvals = LinkedHashMap<String, ApprovedRevision>()
    private var occurrences = LinkedHashMap<String, PlannedOccurrence>()
    private var dailyCounter = DailyRunCounter(dateString(clock()), 0)
    private var settings = JobSettings()
    private val specs = LinkedHashMap<String, JobSpec>()
    private val parseErrors = LinkedHashMap<String, String>()
    private val notifiedUnapproved = HashSet<String>()

    private var observer: FileObserver? = null
    var onApprovalNeeded: ((JobSpec) -> Unit)? = null
    var onChanged: (() -> Unit)? = null

    private val _entries = MutableStateFlow<List<JobEntry>>(emptyList())
    val entries: StateFlow<List<JobEntry>> = _entries.asStateFlow()

    init {
        jobsDir.mkdirs()
        runsDir.mkdirs()
        loadStateLocked()
        reload()
    }

    fun startWatching() {
        if (observer != null) return
        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.DELETE or FileObserver.MOVED_FROM
        @Suppress("DEPRECATION")
        val obs =
            object : FileObserver(jobsDir.path, mask) {
                override fun onEvent(
                    event: Int,
                    path: String?,
                ) {
                    if (path == null || path.startsWith(".")) return
                    if (path.endsWith(".toml")) reload()
                }
            }
        obs.startWatching()
        observer = obs
    }

    fun stopWatching() {
        observer?.stopWatching()
        observer = null
    }

    fun reload() {
        val newlyUnapproved = ArrayList<JobSpec>()
        val snapshot: List<JobEntry>
        synchronized(lock) {
            specs.clear()
            parseErrors.clear()
            val files =
                jobsDir
                    .listFiles { f -> f.isFile && f.name.endsWith(".toml") && !f.name.startsWith(".") }
                    ?.sortedBy { it.name }
                    ?: emptyList()
            val seenErrors = HashSet<String>()
            for (file in files) {
                val id = file.nameWithoutExtension
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                val parsed = JobToml.parse(id, text)
                parsed.onSuccess { spec ->
                    specs[id] = spec
                    clearErrorFile(id)
                    val digest = JobToml.digest(spec)
                    val approved = approvals[id]?.digest == digest
                    if (!approved && notifiedUnapproved.add("$id:$digest")) {
                        newlyUnapproved += spec
                    }
                }.onFailure { err ->
                    val msg = err.message ?: "invalid job"
                    parseErrors[id] = msg
                    seenErrors += "$id.txt"
                    writeErrorFile(id, msg)
                }
            }
            errorsDir.listFiles()?.forEach { f ->
                if (f.name !in seenErrors) f.delete()
            }
            snapshot = buildEntriesLocked()
        }
        _entries.value = snapshot
        newlyUnapproved.forEach { onApprovalNeeded?.invoke(it) }
        onChanged?.invoke()
    }

    fun currentEntries(): List<JobEntry> = synchronized(lock) { buildEntriesLocked() }

    fun find(id: String): JobEntry? = synchronized(lock) { buildEntriesLocked().firstOrNull { it.spec.id == id } }

    fun errors(): Map<String, String> = synchronized(lock) { parseErrors.toMap() }

    fun settings(): JobSettings = synchronized(lock) { settings }

    fun updateSettings(transform: (JobSettings) -> JobSettings) {
        val snapshot: List<JobEntry>
        synchronized(lock) {
            settings = transform(settings).let {
                it.copy(
                    retentionCount = it.retentionCount.coerceIn(1, 200),
                    dailyLimit = it.dailyLimit.coerceIn(1, 1000),
                )
            }
            saveStateLocked()
            snapshot = buildEntriesLocked()
        }
        _entries.value = snapshot
        onChanged?.invoke()
    }

    fun saveFromUi(
        spec: JobSpec,
        resolvedAgent: String,
        resolvedMode: JobMode,
    ) {
        val clean = spec.copy(version = JobSpec.CURRENT_VERSION)
        val file = File(jobsDir, "${clean.id}.toml")
        AtomicFiles.write(file, JobToml.encode(clean).toByteArray())
        synchronized(lock) {
            val digest = JobToml.digest(clean)
            approvals[clean.id] = ApprovedRevision(digest, resolvedAgent, resolvedMode, clock())
            notifiedUnapproved.add("${clean.id}:$digest")
            saveStateLocked()
        }
        reload()
    }

    fun saveFromGuest(spec: JobSpec) {
        val clean = spec.copy(version = JobSpec.CURRENT_VERSION, paused = true)
        val file = File(jobsDir, "${clean.id}.toml")
        AtomicFiles.write(file, JobToml.encode(clean).toByteArray())
        reload()
    }

    fun approve(
        id: String,
        resolvedAgent: String,
        resolvedMode: JobMode,
    ): Boolean {
        val spec = synchronized(lock) { specs[id] } ?: return false
        val updated = if (spec.paused) spec.copy(paused = false) else spec
        if (updated != spec) {
            AtomicFiles.write(File(jobsDir, "$id.toml"), JobToml.encode(updated).toByteArray())
        }
        synchronized(lock) {
            val digest = JobToml.digest(updated)
            approvals[id] = ApprovedRevision(digest, resolvedAgent, resolvedMode, clock())
            notifiedUnapproved.add("$id:$digest")
            saveStateLocked()
        }
        reload()
        return true
    }

    fun setPaused(
        id: String,
        paused: Boolean,
    ): Boolean {
        val spec = synchronized(lock) { specs[id] } ?: return false
        val updated = spec.copy(paused = paused)
        val file = File(jobsDir, "$id.toml")
        val wasApproved = synchronized(lock) { isApprovedLocked(spec) }
        AtomicFiles.write(file, JobToml.encode(updated).toByteArray())
        synchronized(lock) {
            if (wasApproved) {
                val prev = approvals[id]
                if (prev != null) {
                    approvals[id] = prev.copy(digest = JobToml.digest(updated))
                    notifiedUnapproved.add("$id:${JobToml.digest(updated)}")
                    saveStateLocked()
                }
            }
        }
        reload()
        return true
    }

    fun delete(id: String): Boolean {
        val file = File(jobsDir, "$id.toml")
        val existed = file.exists()
        file.delete()
        clearErrorFile(id)
        synchronized(lock) {
            approvals.remove(id)
            occurrences.remove(id)
            saveStateLocked()
        }
        reload()
        return existed
    }

    fun approvalFor(id: String): ApprovedRevision? =
        synchronized(lock) {
            val spec = specs[id] ?: return null
            val rev = approvals[id] ?: return null
            if (rev.digest == JobToml.digest(spec)) rev else null
        }

    fun planOccurrence(
        jobId: String,
        revision: String,
        scheduledAtMs: Long,
    ): PlannedOccurrence {
        synchronized(lock) {
            val existing = occurrences[jobId]
            if (existing != null && existing.revision == revision && existing.scheduledAtMs == scheduledAtMs) {
                return existing
            }
            val planned = PlannedOccurrence(jobId, revision, scheduledAtMs, claimedAtMs = null)
            occurrences[jobId] = planned
            saveStateLocked()
            return planned
        }
    }

    fun plannedOccurrence(jobId: String): PlannedOccurrence? = synchronized(lock) { occurrences[jobId] }

    fun claimOccurrence(
        jobId: String,
        revision: String,
        scheduledAtMs: Long,
    ): Boolean {
        synchronized(lock) {
            val current = occurrences[jobId]
            if (current != null &&
                current.revision == revision &&
                current.scheduledAtMs == scheduledAtMs &&
                current.claimedAtMs != null
            ) {
                return false
            }
            occurrences[jobId] = PlannedOccurrence(jobId, revision, scheduledAtMs, claimedAtMs = clock())
            saveStateLocked()
            return true
        }
    }

    fun clearOccurrence(jobId: String) {
        synchronized(lock) {
            if (occurrences.remove(jobId) != null) saveStateLocked()
        }
    }

    fun canRunToday(): Boolean =
        synchronized(lock) {
            rolloverDayLocked()
            dailyCounter.count < settings.dailyLimit
        }

    fun recordDailyRun() {
        synchronized(lock) {
            rolloverDayLocked()
            dailyCounter = dailyCounter.copy(count = dailyCounter.count + 1)
            saveStateLocked()
        }
    }

    fun dailyRunCount(): Int =
        synchronized(lock) {
            rolloverDayLocked()
            dailyCounter.count
        }

    fun runDir(
        jobId: String,
        runId: String,
    ): File = File(File(runsDir, jobId), runId)

    fun saveRun(record: RunRecord) {
        val dir = runDir(record.jobId, record.runId).apply { mkdirs() }
        Versioned.writeFile(File(dir, RUN_FILE), RUN_VERSION, encodeRun(record))
        pruneRuns(record.jobId)
        val snapshot = synchronized(lock) { buildEntriesLocked() }
        _entries.value = snapshot
        onChanged?.invoke()
    }

    fun readRun(
        jobId: String,
        runId: String,
    ): RunRecord? {
        val file = File(runDir(jobId, runId), RUN_FILE)
        val json = Versioned.readFile(file, RUN_VERSION) ?: return null
        return decodeRun(json)
    }

    fun readRunLog(
        jobId: String,
        runId: String,
    ): String {
        val file = File(runDir(jobId, runId), LOG_FILE)
        return if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
    }

    fun appendRunLog(
        jobId: String,
        runId: String,
        line: String,
    ) {
        val dir = runDir(jobId, runId).apply { mkdirs() }
        File(dir, LOG_FILE).appendText(line + "\n")
    }

    fun listRuns(jobId: String): List<RunRecord> {
        val jobRuns = File(runsDir, jobId)
        if (!jobRuns.isDirectory) return emptyList()
        return jobRuns
            .listFiles { f -> f.isDirectory }
            ?.mapNotNull { dir ->
                val json = Versioned.readFile(File(dir, RUN_FILE), RUN_VERSION) ?: return@mapNotNull null
                decodeRun(json)
            }
            ?.sortedByDescending { it.startedAtMs }
            ?: emptyList()
    }

    fun markInterruptedOnStartup(): List<RunRecord> {
        val interrupted = ArrayList<RunRecord>()
        val jobDirs = runsDir.listFiles { f -> f.isDirectory } ?: return emptyList()
        for (jobDir in jobDirs) {
            val runDirs = jobDir.listFiles { f -> f.isDirectory } ?: continue
            for (dir in runDirs) {
                val file = File(dir, RUN_FILE)
                val json = Versioned.readFile(file, RUN_VERSION) ?: continue
                val rec = decodeRun(json) ?: continue
                if (rec.status == RunStatus.RUNNING) {
                    val updated =
                        rec.copy(
                            status = RunStatus.INTERRUPTED,
                            finishedAtMs = clock(),
                            summary = rec.summary ?: "Interrupted by app restart",
                        )
                    Versioned.writeFile(file, RUN_VERSION, encodeRun(updated))
                    interrupted += updated
                }
            }
        }
        if (interrupted.isNotEmpty()) {
            val snapshot = synchronized(lock) { buildEntriesLocked() }
            _entries.value = snapshot
        }
        return interrupted
    }

    private fun pruneRuns(jobId: String) {
        val keep = synchronized(lock) { settings.retentionCount }
        val runs = listRuns(jobId)
        if (runs.size <= keep) return
        for (old in runs.drop(keep)) {
            LauncherData.deleteTree(runDir(jobId, old.runId))
        }
    }

    private fun isApprovedLocked(spec: JobSpec): Boolean = approvals[spec.id]?.digest == JobToml.digest(spec)

    private fun buildEntriesLocked(): List<JobEntry> {
        val now = clock()
        val z = zone()
        return specs.values.map { spec ->
            val approved = isApprovedLocked(spec)
            val paused = spec.paused || !approved
            val parsedSchedule = Schedule.parse(spec.schedule).getOrNull()
            val next = if (!paused && parsedSchedule != null) Schedule.next(parsedSchedule, now, z) else null
            val last = listRuns(spec.id).firstOrNull()
            JobEntry(spec = spec, approved = approved, paused = paused, nextRunAtMs = next, lastRun = last)
        }
    }

    private fun rolloverDayLocked() {
        val today = dateString(clock())
        if (dailyCounter.date != today) {
            dailyCounter = DailyRunCounter(today, 0)
        }
    }

    private fun dateString(ms: Long): String = DateTimeFormatter.ISO_LOCAL_DATE.withZone(zone()).format(Instant.ofEpochMilli(ms))

    private fun writeErrorFile(
        id: String,
        message: String,
    ) {
        errorsDir.mkdirs()
        AtomicFiles.write(File(errorsDir, "$id.txt"), message.toByteArray())
    }

    private fun clearErrorFile(id: String) {
        File(errorsDir, "$id.txt").delete()
    }

    private fun loadStateLocked() {
        val json = Versioned.readFile(stateFile, STATE_VERSION) ?: return
        approvals.clear()
        json.optJSONObject("approvals")?.mapEntries { _, obj ->
            val digest = obj.optString("digest")
            val agent = obj.optString("agent")
            val mode = JobMode.parse(obj.optString("mode")) ?: return@mapEntries null
            val at = obj.optLong("approvedAtMs")
            if (digest.isEmpty() || agent.isEmpty()) null else ApprovedRevision(digest, agent, mode, at)
        }?.let { approvals.putAll(it) }

        occurrences.clear()
        json.optJSONObject("occurrences")?.mapEntries { _, obj ->
            val jobId = obj.optString("jobId")
            val rev = obj.optString("revision")
            val scheduled = obj.optLong("scheduledAtMs")
            val claimed = if (obj.has("claimedAtMs") && !obj.isNull("claimedAtMs")) obj.optLong("claimedAtMs") else null
            if (jobId.isEmpty() || rev.isEmpty()) null else PlannedOccurrence(jobId, rev, scheduled, claimed)
        }?.let { occurrences.putAll(it) }

        json.optJSONObject("daily")?.let { d ->
            val date = d.optString("date").ifEmpty { dateString(clock()) }
            val count = d.optInt("count", 0).coerceAtLeast(0)
            dailyCounter = DailyRunCounter(date, count)
        }

        json.optJSONObject("settings")?.let { s ->
            settings =
                JobSettings(
                    retentionCount = s.optInt("retentionCount", JobSettings.DEFAULT_RETENTION).coerceIn(1, 200),
                    dailyLimit = s.optInt("dailyLimit", JobSettings.DEFAULT_DAILY_LIMIT).coerceIn(1, 1000),
                    exactMode = s.optBoolean("exactMode", false),
                )
        }
    }

    private fun saveStateLocked() {
        val approvalsJson = JSONObject()
        for ((id, rev) in approvals) {
            approvalsJson.put(
                id,
                JSONObject()
                    .put("digest", rev.digest)
                    .put("agent", rev.agent)
                    .put("mode", rev.mode.wire)
                    .put("approvedAtMs", rev.approvedAtMs),
            )
        }
        val occJson = JSONObject()
        for ((id, occ) in occurrences) {
            val o =
                JSONObject()
                    .put("jobId", occ.jobId)
                    .put("revision", occ.revision)
                    .put("scheduledAtMs", occ.scheduledAtMs)
            if (occ.claimedAtMs != null) o.put("claimedAtMs", occ.claimedAtMs)
            occJson.put(id, o)
        }
        val dailyJson =
            JSONObject()
                .put("date", dailyCounter.date)
                .put("count", dailyCounter.count)
        val settingsJson =
            JSONObject()
                .put("retentionCount", settings.retentionCount)
                .put("dailyLimit", settings.dailyLimit)
                .put("exactMode", settings.exactMode)
        val root =
            JSONObject()
                .put("approvals", approvalsJson)
                .put("occurrences", occJson)
                .put("daily", dailyJson)
                .put("settings", settingsJson)
        Versioned.writeFile(stateFile, STATE_VERSION, root)
    }

    private fun encodeRun(r: RunRecord): JSONObject {
        val approvalsArr = JSONArray()
        for (a in r.approvals) {
            approvalsArr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("summary", a.summary)
                    .put("decision", a.decision)
                    .put("atMs", a.atMs),
            )
        }
        return JSONObject()
            .put("runId", r.runId)
            .put("jobId", r.jobId)
            .put("revision", r.revision)
            .put("agent", r.agent)
            .put("mode", r.mode.wire)
            .put("status", r.status.wire)
            .put("startedAtMs", r.startedAtMs)
            .apply {
                r.finishedAtMs?.let { put("finishedAtMs", it) }
                r.exitCode?.let { put("exitCode", it) }
                r.sessionId?.let { put("sessionId", it) }
                r.summary?.let { put("summary", it) }
                r.skipReason?.let { put("skipReason", it) }
                if (r.runLate) put("runLate", true)
                if (approvalsArr.length() > 0) put("approvals", approvalsArr)
            }
    }

    private fun decodeRun(json: JSONObject): RunRecord? {
        val runId = json.optString("runId").ifEmpty { return null }
        val jobId = json.optString("jobId").ifEmpty { return null }
        val status = RunStatus.parse(json.optString("status")) ?: return null
        val mode = JobMode.parse(json.optString("mode")) ?: JobMode.READ_ONLY
        val approvals =
            json.optJSONArray("approvals")?.mapObjects { obj ->
                RunApprovalEvent(
                    id = obj.optString("id"),
                    summary = obj.optString("summary"),
                    decision = obj.optString("decision"),
                    atMs = obj.optLong("atMs"),
                )
            } ?: emptyList()
        return RunRecord(
            runId = runId,
            jobId = jobId,
            revision = json.optString("revision"),
            agent = json.optString("agent"),
            mode = mode,
            status = status,
            startedAtMs = json.optLong("startedAtMs"),
            finishedAtMs = if (json.has("finishedAtMs") && !json.isNull("finishedAtMs")) json.optLong("finishedAtMs") else null,
            exitCode = if (json.has("exitCode") && !json.isNull("exitCode")) json.optInt("exitCode") else null,
            sessionId = json.optString("sessionId").ifEmpty { null },
            summary = json.optString("summary").ifEmpty { null },
            skipReason = json.optString("skipReason").ifEmpty { null },
            runLate = json.optBoolean("runLate", false),
            approvals = approvals,
        )
    }

    companion object {
        const val STATE_FILE = "jobs-state.json"
        const val RUN_FILE = "run.json"
        const val LOG_FILE = "log.txt"
        private const val STATE_VERSION = 1
        private const val RUN_VERSION = 1
    }
}
