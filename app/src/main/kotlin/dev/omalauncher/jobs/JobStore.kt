package dev.omalauncher.jobs

import android.os.FileObserver
import android.util.Log
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.DirectoryWatcher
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
import java.util.concurrent.Executor

data class ApprovedRevision(
    val digest: String,
    val agent: String,
    val mode: JobMode,
    val approvedAtMs: Long,
    val spec: JobSpec? = null,
)

data class PlannedOccurrence(
    val jobId: String,
    val revision: String,
    val scheduledAtMs: Long,
    val claimedAtMs: Long? = null,
)

data class JobSettings(
    val retentionCount: Int = DEFAULT_RETENTION,
    val retentionBytes: Long = DEFAULT_RETENTION_BYTES,
    val dailyLimit: Int = DEFAULT_DAILY_LIMIT,
    val maxConcurrentRuns: Int = DEFAULT_MAX_CONCURRENT,
    val exactMode: Boolean = false,
) {
    companion object {
        const val DEFAULT_RETENTION = 20
        const val DEFAULT_RETENTION_BYTES = 50L * 1024L * 1024L
        const val DEFAULT_DAILY_LIMIT = 50
        const val DEFAULT_MAX_CONCURRENT = 2
    }
}

data class DailyRunCounter(
    val date: String,
    val count: Int,
)

enum class RunStatus(
    val wire: String,
) {
    QUEUED("queued"),
    RUNNING("running"),
    WAITING_FOR_USER("waiting-for-user"),
    DONE("done"),
    FAILED("failed"),
    CANCELLED("cancelled"),
    INTERRUPTED("interrupted"),
    PAUSED("paused"),
    SKIPPED("skipped"),
    ;

    val isActive: Boolean get() = this == QUEUED || this == RUNNING || this == WAITING_FOR_USER
    val isTerminal: Boolean get() = !isActive

    companion object {
        fun parse(raw: String?): RunStatus? = entries.firstOrNull { it.wire == raw }
    }
}

enum class RunSource(
    val wire: String,
) {
    MANUAL("manual"),
    SCHEDULED("scheduled"),
    PROMPT("prompt"),
    VOICE("voice"),
    SHARE("share"),
    CLI("cli"),
    ;

    companion object {
        fun parse(raw: String?): RunSource? = entries.firstOrNull { it.wire == raw }
    }
}

enum class RunSkip(
    val wire: String,
) {
    UNKNOWN_AGENT("unknown-agent"),
    UNSUPPORTED_MODE("unsupported-mode"),
    LINUX_STOPPED("linux-stopped"),
    DAILY_LIMIT("daily-limit"),
    PROJECT("project"),
    STAGING_FAILED("staging-failed"),
    ATTACHMENTS_FAILED("attachments-failed"),
    APPROVAL("approval"),
    DEFERRED("deferred"),
    ;

    companion object {
        fun parse(raw: String?): RunSkip? = entries.firstOrNull { it.wire == raw }
    }
}

enum class RunFailureKind(
    val wire: String,
) {
    EXIT("exit"),
    TIMED_OUT("timed-out"),
    AGENT_ERROR("agent-error"),
    ;

    companion object {
        fun parse(raw: String?): RunFailureKind? = entries.firstOrNull { it.wire == raw }
    }
}

data class RunFailure(
    val kind: RunFailureKind,
    val args: List<String> = emptyList(),
) {
    companion object {
        fun exit(code: Int) = RunFailure(RunFailureKind.EXIT, listOf(code.toString()))

        fun timedOut(minutes: Int) = RunFailure(RunFailureKind.TIMED_OUT, listOf(minutes.toString()))

        fun agentError(text: String) = RunFailure(RunFailureKind.AGENT_ERROR, listOf(text))
    }
}

data class RunTimelineEvent(
    val kind: String,
    val atMs: Long,
    val args: List<String> = emptyList(),
    val message: String = "",
    val node: String? = null,
    val parent: String? = null,
)

data class RunMetrics(
    val queueWaitMs: Long? = null,
    val elapsedMs: Long? = null,
    val transferCount: Int? = null,
    val transferBytes: Long? = null,
    val ownedProcesses: Int? = null,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val costUsd: Double? = null,
)

enum class RunStagingStatus(
    val wire: String,
    val staged: Boolean,
) {
    NONE("none", staged = false),
    STAGED("staged", staged = true),
    APPLIED("applied", staged = true),
    DISCARDED("discarded", staged = true),
    CONFLICT("conflict", staged = true),
    DIRECT_WRITE("direct-write", staged = false),
    ;

    companion object {
        fun parse(raw: String?): RunStagingStatus? = entries.firstOrNull { it.wire == raw }
    }
}

data class RunAttachment(
    val name: String,
    val stagedPath: String,
    val bytes: Long,
    val mimeType: String? = null,
)

data class RunApprovalEvent(
    val id: String,
    val summary: String,
    val decision: String,
    val atMs: Long,
)

data class RunChangedFile(
    val path: String,
    val added: Int?,
    val removed: Int?,
)

data class RunRecord(
    val runId: String,
    val jobId: String?,
    val revision: String,
    val agent: String,
    val mode: JobMode,
    val status: RunStatus,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val exitCode: Int? = null,
    val sessionId: String? = null,
    val terminalSessionId: String? = null,
    val summary: String? = null,
    val skipReason: String? = null,
    val runLate: Boolean = false,
    val approvals: List<RunApprovalEvent> = emptyList(),
    val projectId: String? = null,
    val workdir: String? = null,
    val source: RunSource = RunSource.MANUAL,
    val prompt: String? = null,
    val error: String? = null,
    val failure: RunFailure? = null,
    val queuedAtMs: Long? = null,
    val resumedFromRunId: String? = null,
    val resumedByRunId: String? = null,
    val pinned: Boolean = false,
    val timeline: List<RunTimelineEvent> = emptyList(),
    val metrics: RunMetrics? = null,
    val stagingStatus: RunStagingStatus = RunStagingStatus.NONE,
    val attachments: List<RunAttachment> = emptyList(),
    val changedFiles: List<RunChangedFile>? = null,
    val title: String? = null,
)

data class JobEntry(
    val spec: JobSpec,
    val approved: Boolean,
    val needsApproval: Boolean,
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
    private val runFileWriter: Executor = Executor { it.run() },
) {
    private val lock = Any()
    private val errorsDir get() = File(jobsDir, ".errors")

    private var approvals = LinkedHashMap<String, ApprovedRevision>()
    private var occurrences = LinkedHashMap<String, PlannedOccurrence>()
    private var dailyCounter = DailyRunCounter(dateString(clock()), 0)
    private var settings = JobSettings()
    private class PreparedSpec(
        val spec: JobSpec,
        val digest: String,
        val schedule: JobSchedule,
    )

    private val specs = LinkedHashMap<String, PreparedSpec>()
    private val parseErrors = LinkedHashMap<String, String>()
    private val notifiedUnapproved = HashSet<String>()
    private var backgroundRunsMigrationPending = false
    private val runIndex: MutableMap<String, MutableMap<String, RunRecord>> by lazy { loadRunIndex() }

    private var observer: AutoCloseable? = null
    var onApprovalNeeded: ((JobSpec) -> Unit)? = null
    var onChanged: (() -> Unit)? = null

    private val _entries = MutableStateFlow<List<JobEntry>>(emptyList())
    val entries: StateFlow<List<JobEntry>> = _entries.asStateFlow()

    init {
        jobsDir.mkdirs()
        runsDir.mkdirs()
        loadStateLocked()
        if (backgroundRunsMigrationPending) migrateBackgroundJobs()
        reload()
    }

    fun startWatching() {
        if (observer != null) return
        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.DELETE or FileObserver.MOVED_FROM
        observer =
            DirectoryWatcher.shared.watch(jobsDir, mask) { _, path ->
                if (path != null && !path.startsWith(".") && path.endsWith(".toml")) reload()
            }
    }

    fun stopWatching() {
        observer?.close()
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
            var stateChanged = false
            for (file in files) {
                val id = file.nameWithoutExtension
                val text = runCatching { file.readText() }.getOrNull() ?: continue
                val parsed = JobToml.parsePrepared(id, text)
                parsed.onSuccess { (spec, schedule) ->
                    val digest = JobToml.digest(spec)
                    specs[id] = PreparedSpec(spec, digest, schedule)
                    clearErrorFile(id)
                    if (adoptLegacyRevisionLocked(id, spec, digest)) stateChanged = true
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
            if (stateChanged) saveStateLocked()
            snapshot = buildEntriesLocked()
        }
        _entries.value = snapshot
        newlyUnapproved.forEach { onApprovalNeeded?.invoke(it) }
        onChanged?.invoke()
    }

    fun currentEntries(): List<JobEntry> = synchronized(lock) { buildEntriesLocked() }

    fun find(id: String): JobEntry? =
        synchronized(lock) {
            val now = clock()
            val z = zone()
            if (now < Long.MIN_VALUE + ENTRY_LOOKUP_EDGE_MARGIN_MS || now > Long.MAX_VALUE - ENTRY_LOOKUP_EDGE_MARGIN_MS) {
                specs.values.map { buildEntryLocked(it, now, z) }.firstOrNull { it.spec.id == id }
            } else {
                specs[id]?.let { buildEntryLocked(it, now, z) }
            }
        }

    fun errors(): Map<String, String> = synchronized(lock) { parseErrors.toMap() }

    fun settings(): JobSettings = synchronized(lock) { settings }

    fun updateSettings(transform: (JobSettings) -> JobSettings) {
        val snapshot: List<JobEntry>
        synchronized(lock) {
            settings = transform(settings).let {
                it.copy(
                    retentionCount = it.retentionCount.coerceIn(1, 200),
                    retentionBytes = it.retentionBytes.coerceIn(1024L * 1024L, 1024L * 1024L * 1024L),
                    dailyLimit = it.dailyLimit.coerceIn(1, 1000),
                    maxConcurrentRuns = it.maxConcurrentRuns.coerceIn(1, 8),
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
        val clean = spec.normalized().copy(version = JobSpec.CURRENT_VERSION)
        val file = File(jobsDir, "${clean.id}.toml")
        AtomicFiles.write(file, JobToml.encode(clean).toByteArray())
        synchronized(lock) {
            val digest = JobToml.digest(clean)
            approvals[clean.id] = ApprovedRevision(digest, resolvedAgent, resolvedMode, clock(), spec = clean)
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
        expectedDigest: String? = null,
    ): Boolean {
        val spec = synchronized(lock) { specs[id]?.spec } ?: return false
        if (expectedDigest != null && JobToml.digest(spec) != expectedDigest) return false
        val updated = if (spec.paused) spec.copy(paused = false) else spec
        if (updated != spec) {
            AtomicFiles.write(File(jobsDir, "$id.toml"), JobToml.encode(updated).toByteArray())
        }
        synchronized(lock) {
            val digest = JobToml.digest(updated)
            approvals[id] = ApprovedRevision(digest, resolvedAgent, resolvedMode, clock(), spec = updated)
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
        val spec = synchronized(lock) { specs[id]?.spec } ?: return false
        AtomicFiles.write(File(jobsDir, "$id.toml"), JobToml.encode(spec.copy(paused = paused)).toByteArray())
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
            if (rev.digest == spec.digest) rev else null
        }

    fun approvalRecord(id: String): ApprovedRevision? = synchronized(lock) { approvals[id] }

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
            if (current == null ||
                current.revision != revision ||
                current.scheduledAtMs != scheduledAtMs ||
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
        jobId: String?,
        runId: String,
    ): File = runDirIn(groupOf(jobId), runId)

    private fun runDirIn(
        group: String,
        dirName: String,
    ): File = File(File(runsDir, group), dirName)

    private fun writeRunLocked(
        group: String,
        dirName: String,
        record: RunRecord,
    ) {
        val json = encodeRun(record)
        setIndexLocked(group, dirName, decodeRun(json, group))
        val dir = runDirIn(group, dirName)
        runFileWriter.execute { writeRunFile(dir, json) }
    }

    private fun writeRunFile(
        dir: File,
        json: JSONObject,
    ) {
        dir.mkdirs()
        Versioned.writeFile(File(dir, RUN_FILE), RUN_VERSION, json)
    }

    private fun saveRunLocked(record: RunRecord) {
        val group = groupOf(record.jobId)
        writeRunLocked(group, record.runId, record)
        if (record.status.isTerminal) runFileWriter.execute { pruneRuns(group) }
    }

    fun saveRun(record: RunRecord) {
        val snapshot =
            synchronized(lock) {
                saveRunLocked(record)
                buildEntriesLocked()
            }
        _entries.value = snapshot
        onChanged?.invoke()
    }

    fun readRun(
        jobId: String?,
        runId: String,
    ): RunRecord? = synchronized(lock) { runIndex[groupOf(jobId)]?.get(runId) }

    fun readRunLog(
        jobId: String?,
        runId: String,
    ): String {
        val file = File(runDir(jobId, runId), LOG_FILE)
        return if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
    }

    fun appendRunLog(
        jobId: String?,
        runId: String,
        line: String,
    ) {
        val dir = runDir(jobId, runId)
        runFileWriter.execute {
            dir.mkdirs()
            File(dir, LOG_FILE).appendText(line + "\n")
        }
    }

    fun listRuns(jobId: String): List<RunRecord> = synchronized(lock) { listGroupLocked(jobId) }

    fun listFreeRuns(): List<RunRecord> = synchronized(lock) { listGroupLocked(FREE_RUNS_DIR) }

    private fun listGroupLocked(group: String): List<RunRecord> =
        runIndex[group]?.values?.sortedByDescending { it.startedAtMs } ?: emptyList()

    fun listAllRuns(projectId: String? = null): List<RunRecord> = synchronized(lock) { allRunsLocked(projectId) }

    private fun allRunsLocked(projectId: String? = null): List<RunRecord> =
        runIndex.values
            .flatMap { it.values }
            .filter { projectId == null || it.projectId == projectId }
            .sortedByDescending { it.startedAtMs }

    fun latestSessionId(
        projectId: String,
        agentBin: String,
    ): String? =
        synchronized(lock) {
            var newest: RunRecord? = null
            for (group in runIndex.values) {
                for (run in group.values) {
                    if (run.projectId != projectId || run.agent != agentBin || run.sessionId.isNullOrBlank()) continue
                    if (newest == null || run.startedAtMs > newest.startedAtMs) newest = run
                }
            }
            newest?.sessionId
        }

    fun setRunPinned(
        jobId: String?,
        runId: String,
        pinned: Boolean,
    ): Boolean {
        synchronized(lock) {
            val rec = runIndex[groupOf(jobId)]?.get(runId) ?: return false
            if (rec.pinned == pinned) return true
            saveRunLocked(rec.copy(pinned = pinned))
        }
        publishRuns()
        return true
    }

    fun markResumedBy(
        jobId: String?,
        oldRunId: String,
        newRunId: String,
    ) {
        synchronized(lock) {
            val rec = runIndex[groupOf(jobId)]?.get(oldRunId) ?: return
            if (rec.resumedByRunId == newRunId) return
            saveRunLocked(
                rec.copy(
                    resumedByRunId = newRunId,
                    timeline = rec.timeline + RunTimelineEvent("resumed", clock()),
                ),
            )
        }
        publishRuns()
    }

    fun eraseHistory(
        jobId: String? = null,
        includePinned: Boolean = false,
    ): Int {
        val deleted =
            synchronized(lock) {
                val targets = if (jobId != null) listGroupLocked(jobId) else allRunsLocked()
                var count = 0
                for (rec in targets) {
                    if (!rec.status.isTerminal) continue
                    if (rec.pinned && !includePinned) continue
                    removeRunLocked(rec.jobId, rec.runId)
                    count++
                }
                count
            }
        publishRuns()
        return deleted
    }

    fun deleteRun(
        jobId: String?,
        runId: String,
    ) {
        synchronized(lock) { removeRunLocked(jobId, runId) }
        publishRuns()
    }

    private fun publishRuns() {
        val snapshot = synchronized(lock) { buildEntriesLocked() }
        _entries.value = snapshot
        onChanged?.invoke()
    }

    private fun removeRunLocked(
        jobId: String?,
        runId: String,
    ) {
        val group = groupOf(jobId)
        runIndex[group]?.get(runId)?.resumedFromRunId?.let { parentId -> clearResumedByLocked(jobId, parentId, runId) }
        setIndexLocked(group, runId, null)
        val dir = runDirIn(group, runId)
        runFileWriter.execute { LauncherData.deleteTree(dir) }
    }

    private fun clearResumedByLocked(
        jobId: String?,
        parentId: String,
        continuationId: String,
    ) {
        val group = groupOf(jobId)
        val parent = runIndex[group]?.get(parentId) ?: return
        if (parent.resumedByRunId != continuationId) return
        writeRunLocked(group, parentId, parent.copy(resumedByRunId = null))
    }

    fun totalRunBytes(): Long {
        if (!runsDir.isDirectory) return 0L
        return dirSize(runsDir)
    }

    fun markInterruptedOnStartup(): List<RunRecord> {
        val interrupted = ArrayList<RunRecord>()
        synchronized(lock) {
            val active =
                runIndex.flatMap { (group, runs) ->
                    runs.filterValues { it.status.isActive }.map { Triple(group, it.key, it.value) }
                }
            for ((group, dirName, rec) in active) {
                val now = clock()
                val updated =
                    rec.copy(
                        status = RunStatus.INTERRUPTED,
                        finishedAtMs = now,
                        timeline = rec.timeline + RunTimelineEvent("interrupted", now),
                    )
                writeRunLocked(group, dirName, updated)
                interrupted += updated
            }
        }
        if (interrupted.isNotEmpty()) {
            val snapshot = synchronized(lock) { buildEntriesLocked() }
            _entries.value = snapshot
        }
        return interrupted
    }

    private fun pruneRuns(group: String) {
        val diskBytes = totalRunBytes()
        synchronized(lock) { pruneRunsLocked(group, diskBytes) }
        publishRuns()
    }

    private fun pruneRunsLocked(
        group: String,
        diskBytes: Long,
    ) {
        val keep = settings.retentionCount
        val maxBytes = settings.retentionBytes
        val anchors by lazy { sessionAnchors(allRunsLocked()) }
        val runs = listGroupLocked(group).filter { it.status.isTerminal && !it.pinned && it.runId !in anchors }
        var total = diskBytes
        if (runs.size > keep) {
            for (old in runs.drop(keep)) {
                total -= dirSize(runDir(old.jobId, old.runId))
                removeRunLocked(old.jobId, old.runId)
            }
        }
        if (total > maxBytes) {
            val allPrunable =
                allRunsLocked()
                    .filter { it.status.isTerminal && !it.pinned && it.runId !in anchors }
                    .sortedBy { it.startedAtMs }
            for (old in allPrunable) {
                if (total <= maxBytes) break
                val sz = dirSize(runDir(old.jobId, old.runId))
                removeRunLocked(old.jobId, old.runId)
                total -= sz
            }
        }
    }

    private fun setIndexLocked(
        group: String,
        dirName: String,
        record: RunRecord?,
    ) {
        val runs = runIndex.getOrPut(group) { LinkedHashMap() }
        if (record == null) runs.remove(dirName) else runs[dirName] = record
    }

    private fun loadRunIndex(): MutableMap<String, MutableMap<String, RunRecord>> {
        val index = HashMap<String, MutableMap<String, RunRecord>>()
        runsDir.listFiles { f -> f.isDirectory }?.forEach { groupDir ->
            val runs = LinkedHashMap<String, RunRecord>()
            groupDir.listFiles { f -> f.isDirectory }?.forEach { dir ->
                readIndexEntry(groupDir.name, dir)?.let { runs[dir.name] = it }
            }
            index[groupDir.name] = runs
        }
        return index
    }

    private fun readIndexEntry(
        group: String,
        dir: File,
    ): RunRecord? = readRunJson(File(dir, RUN_FILE))?.let { decodeRun(it, group) }

    private fun sessionAnchors(runs: List<RunRecord>): Set<String> =
        runs
            .filter { it.projectId != null && !it.sessionId.isNullOrBlank() }
            .groupBy { it.projectId to it.agent }
            .values
            .mapNotNullTo(HashSet()) { sameAgent -> sameAgent.maxByOrNull { it.startedAtMs }?.runId }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    private fun readRunJson(file: File): JSONObject? {
        val raw = runCatching { if (file.isFile) file.readText() else null }.getOrNull() ?: return null
        return Versioned.read(raw, RUN_VERSION) { from, data ->
            if (from in 1..8) data else error("no migration from v$from")
        } as? JSONObject
    }

    private fun groupOf(jobId: String?): String = jobId ?: FREE_RUNS_DIR

    private fun migrateBackgroundJobs() {
        val ids = synchronized(lock) { backgroundJobCandidatesLocked() }
        var failed = false
        for (id in ids) {
            runCatching { migrateBackgroundJob(id) }.onFailure {
                failed = true
                Log.w("jobs", "background job $id was not moved", it)
            }
        }
        synchronized(lock) {
            backgroundRunsMigrationPending = failed
            saveStateLocked()
        }
    }

    private fun backgroundJobCandidatesLocked(): List<String> {
        val fromTomls = jobsDir.listFiles { f -> f.isFile && f.name.endsWith(".toml") }?.map { it.nameWithoutExtension }.orEmpty()
        val fromRuns = runsDir.listFiles { f -> f.isDirectory }?.map { it.name }.orEmpty()
        return (fromTomls + fromRuns + approvals.keys + occurrences.keys)
            .filter { BACKGROUND_JOB_ID.matches(it) }
            .distinct()
            .sorted()
    }

    private fun migrateBackgroundJob(id: String) {
        val jobFile = File(jobsDir, "$id.toml")
        val spec: JobSpec? =
            if (jobFile.isFile) {
                JobToml.parse(id, jobFile.readText()).getOrNull() ?: return
            } else {
                null
            }
        if (spec != null && spec.schedule.isNotEmpty()) return
        val runDirs = File(runsDir, id).listFiles { f -> f.isDirectory }?.toList().orEmpty()
        val (promptRuns, otherRuns) =
            synchronized(lock) {
                val indexed = runIndex[id].orEmpty()
                runDirs.partition { dir -> indexed[dir.name]?.source == RunSource.PROMPT }
            }
        if (spec != null && promptRuns.isEmpty()) return
        if (promptRuns.isNotEmpty()) {
            synchronized(lock) {
                for (dir in otherRuns + promptRuns) moveRunToFree(id, dir)
                LauncherData.deleteTree(File(runsDir, id))
                runIndex.remove(id)
            }
            check(!jobFile.exists() || jobFile.delete()) { "${jobFile.name} was not removed" }
        }
        synchronized(lock) {
            approvals.remove(id)
            occurrences.remove(id)
        }
    }

    private fun moveRunToFree(
        jobId: String,
        source: File,
    ) {
        val freeDir = File(runsDir, FREE_RUNS_DIR).apply { mkdirs() }
        val target = File(freeDir, source.name)
        synchronized(lock) {
            runIndex[jobId]?.get(source.name)?.let { record ->
                val moved =
                    record.copy(
                        jobId = null,
                        source = RunSource.PROMPT,
                        attachments =
                            record.attachments.map { att ->
                                att.copy(stagedPath = att.stagedPath.replaceFirst(source.absolutePath, target.absolutePath))
                            },
                    )
                writeRunFile(runDirIn(jobId, source.name), encodeRun(moved))
            }
            LauncherData.deleteTree(target)
            check(source.renameTo(target)) { "run ${source.name} did not move" }
            setIndexLocked(jobId, source.name, null)
            setIndexLocked(FREE_RUNS_DIR, target.name, readIndexEntry(FREE_RUNS_DIR, target))
        }
    }

    private fun JSONObject.optNullableInt(name: String): Int? = if (has(name) && !isNull(name)) optInt(name) else null

    private fun adoptLegacyRevisionLocked(
        id: String,
        spec: JobSpec,
        current: String,
    ): Boolean {
        val rev = approvals[id]?.takeIf { it.spec == null && it.digest != current }
        val occ = occurrences[id]?.takeIf { it.revision != current }
        if (rev == null && occ == null) return false
        val legacy = JobToml.legacyDigest(spec)
        var changed = false
        if (rev?.digest == legacy) {
            approvals[id] = rev.copy(digest = current)
            changed = true
        }
        if (occ?.revision == legacy) {
            occurrences[id] = occ.copy(revision = current)
            changed = true
        }
        return changed
    }

    private fun buildEntriesLocked(): List<JobEntry> {
        val now = clock()
        val z = zone()
        return specs.values.map { buildEntryLocked(it, now, z) }
    }

    private fun buildEntryLocked(
        prepared: PreparedSpec,
        now: Long,
        z: ZoneId,
    ): JobEntry {
        val spec = prepared.spec
        val approval = approvals[spec.id]
        val approved = approval?.digest == prepared.digest
        val needsApproval = !approved || approval.spec == null
        val paused = spec.paused || !approved
        val next = if (!paused) Schedule.next(prepared.schedule, now, z) else null
        val last = runIndex[spec.id]?.values?.maxByOrNull { it.startedAtMs }
        return JobEntry(
            spec = spec,
            approved = approved,
            needsApproval = needsApproval,
            paused = paused,
            nextRunAtMs = next,
            lastRun = last,
        )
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
        val json =
            Versioned.read(stateFile.takeIf { it.exists() }?.readText(), STATE_VERSION) { from, data ->
                when (from) {
                    1 -> data
                    STATE_VERSION_BEFORE_BACKGROUND_RUNS -> {
                        backgroundRunsMigrationPending = true
                        data
                    }
                    else -> error("no migration from v$from")
                }
            } as? JSONObject ?: return
        approvals.clear()
        json.optJSONObject("approvals")?.mapEntries { id, obj ->
            val digest = obj.optString("digest")
            val agent = obj.optString("agent")
            val mode = JobMode.parse(obj.optString("mode")) ?: return@mapEntries null
            val at = obj.optLong("approvedAtMs")
            val snapshot =
                obj.optString("spec").takeIf { it.isNotEmpty() }?.let { text ->
                    JobToml.parse(id, text).getOrNull()?.takeIf { JobToml.digest(it) == digest } ?: return@mapEntries null
                }
            if (digest.isEmpty() || agent.isEmpty()) null else ApprovedRevision(digest, agent, mode, at, snapshot)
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
                    retentionBytes = s.optLong("retentionBytes", JobSettings.DEFAULT_RETENTION_BYTES).coerceIn(1024L * 1024L, 1024L * 1024L * 1024L),
                    dailyLimit = s.optInt("dailyLimit", JobSettings.DEFAULT_DAILY_LIMIT).coerceIn(1, 1000),
                    maxConcurrentRuns = s.optInt("maxConcurrentRuns", JobSettings.DEFAULT_MAX_CONCURRENT).coerceIn(1, 8),
                    exactMode = s.optBoolean("exactMode", false),
                )
        }
    }

    private fun saveStateLocked() {
        val approvalsJson = JSONObject()
        for ((id, rev) in approvals) {
            val o =
                JSONObject()
                    .put("digest", rev.digest)
                    .put("agent", rev.agent)
                    .put("mode", rev.mode.wire)
                    .put("approvedAtMs", rev.approvedAtMs)
            rev.spec?.let { o.put("spec", JobToml.encode(it)) }
            approvalsJson.put(id, o)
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
                .put("retentionBytes", settings.retentionBytes)
                .put("dailyLimit", settings.dailyLimit)
                .put("maxConcurrentRuns", settings.maxConcurrentRuns)
                .put("exactMode", settings.exactMode)
        val root =
            JSONObject()
                .put("approvals", approvalsJson)
                .put("occurrences", occJson)
                .put("daily", dailyJson)
                .put("settings", settingsJson)
        val version = if (backgroundRunsMigrationPending) STATE_VERSION_BEFORE_BACKGROUND_RUNS else STATE_VERSION
        Versioned.writeFile(stateFile, version, root)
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
        val timelineArr = JSONArray()
        for (t in r.timeline) {
            timelineArr.put(
                JSONObject()
                    .put("kind", t.kind)
                    .put("atMs", t.atMs)
                    .apply {
                        if (t.args.isNotEmpty()) put("args", JSONArray(t.args))
                        if (t.message.isNotEmpty()) put("message", t.message)
                        t.node?.let { put("node", it) }
                        t.parent?.let { put("parent", it) }
                    },
            )
        }
        val attachArr = JSONArray()
        for (att in r.attachments) {
            attachArr.put(
                JSONObject()
                    .put("name", att.name)
                    .put("stagedPath", att.stagedPath)
                    .put("bytes", att.bytes)
                    .apply { att.mimeType?.let { put("mimeType", it) } },
            )
        }
        return JSONObject()
            .put("runId", r.runId)
            .put("revision", r.revision)
            .put("agent", r.agent)
            .put("mode", r.mode.wire)
            .put("status", r.status.wire)
            .put("startedAtMs", r.startedAtMs)
            .put("source", r.source.wire)
            .put("stagingStatus", r.stagingStatus.wire)
            .apply {
                r.jobId?.let { put("jobId", it) }
                r.finishedAtMs?.let { put("finishedAtMs", it) }
                r.exitCode?.let { put("exitCode", it) }
                r.sessionId?.let { put("sessionId", it) }
                r.terminalSessionId?.let { put("terminalSessionId", it) }
                r.summary?.let { put("summary", it) }
                r.skipReason?.let { put("skipReason", it) }
                if (r.runLate) put("runLate", true)
                if (approvalsArr.length() > 0) put("approvals", approvalsArr)
                r.projectId?.let { put("projectId", it) }
                r.workdir?.let { put("workdir", it) }
                r.prompt?.let { put("prompt", it) }
                r.title?.let { put("title", it) }
                r.failure?.let { f ->
                    put("failure", JSONObject().put("kind", f.kind.wire).put("args", JSONArray(f.args)))
                }
                r.queuedAtMs?.let { put("queuedAtMs", it) }
                r.resumedFromRunId?.let { put("resumedFromRunId", it) }
                r.resumedByRunId?.let { put("resumedByRunId", it) }
                if (r.pinned) put("pinned", true)
                if (timelineArr.length() > 0) put("timeline", timelineArr)
                r.metrics?.let { m ->
                    val mj = JSONObject()
                    m.queueWaitMs?.let { mj.put("queueWaitMs", it) }
                    m.elapsedMs?.let { mj.put("elapsedMs", it) }
                    m.transferCount?.let { mj.put("transferCount", it) }
                    m.transferBytes?.let { mj.put("transferBytes", it) }
                    m.ownedProcesses?.let { mj.put("ownedProcesses", it) }
                    m.inputTokens?.let { mj.put("inputTokens", it) }
                    m.outputTokens?.let { mj.put("outputTokens", it) }
                    m.costUsd?.let { mj.put("costUsd", it) }
                    put("metrics", mj)
                }
                if (attachArr.length() > 0) put("attachments", attachArr)
                r.changedFiles?.let { files ->
                    val filesArr = JSONArray()
                    for (f in files) {
                        filesArr.put(
                            JSONObject()
                                .put("path", f.path)
                                .apply {
                                    f.added?.let { put("added", it) }
                                    f.removed?.let { put("removed", it) }
                                },
                        )
                    }
                    put("changedFiles", filesArr)
                }
            }
    }

    private fun decodeFailure(obj: JSONObject): RunFailure? {
        val kind = RunFailureKind.parse(obj.optString("kind")) ?: return null
        val args = obj.optJSONArray("args")?.let { arr -> List(arr.length()) { arr.optString(it) } } ?: emptyList()
        return RunFailure(kind, args)
    }

    private fun decodeRun(
        json: JSONObject,
        group: String,
    ): RunRecord? {
        val runId = json.optString("runId").ifEmpty { return null }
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
        val timeline =
            json.optJSONArray("timeline")?.mapObjects { obj ->
                RunTimelineEvent(
                    kind = obj.optString("kind"),
                    atMs = obj.optLong("atMs"),
                    args = obj.optJSONArray("args")?.let { arr -> List(arr.length()) { arr.optString(it) } } ?: emptyList(),
                    message = obj.optString("message"),
                    node = obj.optString("node").ifEmpty { null },
                    parent = obj.optString("parent").ifEmpty { null },
                )
            } ?: emptyList()
        val attachments =
            json.optJSONArray("attachments")?.mapObjects { obj ->
                val name = obj.optString("name").ifEmpty { return@mapObjects null }
                val path = obj.optString("stagedPath").ifEmpty { return@mapObjects null }
                RunAttachment(
                    name = name,
                    stagedPath = path,
                    bytes = obj.optLong("bytes"),
                    mimeType = obj.optString("mimeType").ifEmpty { null },
                )
            } ?: emptyList()
        val metrics =
            json.optJSONObject("metrics")?.let { m ->
                RunMetrics(
                    queueWaitMs = if (m.has("queueWaitMs") && !m.isNull("queueWaitMs")) m.optLong("queueWaitMs") else null,
                    elapsedMs = if (m.has("elapsedMs") && !m.isNull("elapsedMs")) m.optLong("elapsedMs") else null,
                    transferCount = if (m.has("transferCount") && !m.isNull("transferCount")) m.optInt("transferCount") else null,
                    transferBytes = if (m.has("transferBytes") && !m.isNull("transferBytes")) m.optLong("transferBytes") else null,
                    ownedProcesses = if (m.has("ownedProcesses") && !m.isNull("ownedProcesses")) m.optInt("ownedProcesses") else null,
                    inputTokens = if (m.has("inputTokens") && !m.isNull("inputTokens")) m.optLong("inputTokens") else null,
                    outputTokens = if (m.has("outputTokens") && !m.isNull("outputTokens")) m.optLong("outputTokens") else null,
                    costUsd = if (m.has("costUsd") && !m.isNull("costUsd")) m.optDouble("costUsd") else null,
                )
            }
        val changedFiles =
            json.optJSONArray("changedFiles")?.mapObjects { obj ->
                val path = obj.optString("path").ifEmpty { return@mapObjects null }
                RunChangedFile(
                    path = path,
                    added = obj.optNullableInt("added"),
                    removed = obj.optNullableInt("removed"),
                )
            }
        return RunRecord(
            runId = runId,
            jobId = group.takeUnless { it == FREE_RUNS_DIR },
            revision = json.optString("revision"),
            agent = json.optString("agent"),
            mode = mode,
            status = status,
            startedAtMs = json.optLong("startedAtMs"),
            finishedAtMs = if (json.has("finishedAtMs") && !json.isNull("finishedAtMs")) json.optLong("finishedAtMs") else null,
            exitCode = if (json.has("exitCode") && !json.isNull("exitCode")) json.optInt("exitCode") else null,
            sessionId = json.optString("sessionId").ifEmpty { null },
            terminalSessionId = json.optString("terminalSessionId").ifEmpty { null },
            summary = json.optString("summary").ifEmpty { null },
            skipReason = json.optString("skipReason").ifEmpty { null },
            runLate = json.optBoolean("runLate", false),
            approvals = approvals,
            projectId = json.optString("projectId").ifEmpty { null },
            workdir = json.optString("workdir").ifEmpty { null },
            source = RunSource.parse(json.optString("source")) ?: RunSource.MANUAL,
            prompt = json.optString("prompt").ifEmpty { null },
            title = json.optString("title").ifEmpty { null },
            error = json.optString("error").ifEmpty { null },
            failure = json.optJSONObject("failure")?.let { decodeFailure(it) },
            queuedAtMs = if (json.has("queuedAtMs") && !json.isNull("queuedAtMs")) json.optLong("queuedAtMs") else null,
            resumedFromRunId = json.optString("resumedFromRunId").ifEmpty { null },
            resumedByRunId = json.optString("resumedByRunId").ifEmpty { null },
            pinned = json.optBoolean("pinned", false),
            timeline = timeline,
            metrics = metrics,
            stagingStatus = RunStagingStatus.parse(json.optString("stagingStatus")) ?: RunStagingStatus.NONE,
            attachments = attachments,
            changedFiles = changedFiles,
        )
    }

    companion object {
        const val STATE_FILE = "jobs-state.json"
        const val RUN_FILE = "run.json"
        const val LOG_FILE = "log.txt"
        const val FREE_RUNS_DIR = "_free"
        private const val ENTRY_LOOKUP_EDGE_MARGIN_MS = 6L * 366 * 24 * 60 * 60 * 1000
        private const val STATE_VERSION = 3
        private const val STATE_VERSION_BEFORE_BACKGROUND_RUNS = 2
        private const val RUN_VERSION = 9
        private val BACKGROUND_JOB_ID = Regex("bg-[0-9]+")
    }
}
