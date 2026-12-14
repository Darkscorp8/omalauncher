package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.EvalTrace
import dev.omalauncher.widgets.lang.Host
import dev.omalauncher.widgets.lang.SourceSite
import kotlin.math.max

enum class SampleKind(
    val label: String,
) {
    EVAL("eval"),
    LAYOUT("layout"),
    DRAW("draw"),
    EXTERNAL_IO("io"),
}

data class ProfileSampleKey(
    val kind: SampleKind,
    val file: String?,
    val line: Int,
    val col: Int,
    val symbol: String?,
    val callFile: String?,
    val callLine: Int,
    val callCol: Int,
    val callSymbol: String?,
)

data class ProfileEntry(
    val key: ProfileSampleKey,
    val count: Long,
    val inclusiveNanos: Long,
    val selfNanos: Long,
)

data class RevisionProfile(
    val widgetName: String,
    val sourceDigest: String,
    val evalCount: Long,
    val evalNanos: Long,
    val layoutCount: Long,
    val layoutNanos: Long,
    val drawCount: Long,
    val drawNanos: Long,
    val ioWaitCount: Long,
    val ioWaitNanos: Long,
    val droppedKeys: Int,
    val entries: List<ProfileEntry>,
)

data class ProfileSnapshot(
    val active: Boolean,
    val startedAtMs: Long,
    val expiresAtMs: Long,
    val droppedRevisions: Int,
    val revisions: List<RevisionProfile>,
)

object OwlProfiler {
    const val DEFAULT_TTL_MS = 5 * 60_000L
    const val MAX_REVISIONS = 32
    const val MAX_ENTRIES_PER_REVISION = 256

    @JvmField @Volatile var enabled: Boolean = false

    @Volatile internal var clockMs: () -> Long = System::currentTimeMillis

    @Volatile internal var clockNanos: () -> Long = System::nanoTime

    private val lock = Any()
    private var startedAtMs = 0L
    private var expiresAtMs = 0L
    private var droppedRevisions = 0
    private val revisions = LinkedHashMap<RevisionId, RevisionBucket>()
    private val stack =
        object : ThreadLocal<FrameStack>() {
            override fun initialValue() = FrameStack()
        }

    private data class RevisionId(
        val widgetName: String,
        val sourceDigest: String,
    )

    private class SampleBucket(
        var count: Long = 0L,
        var inclusiveNanos: Long = 0L,
        var selfNanos: Long = 0L,
    )

    private class RevisionBucket(
        val id: RevisionId,
    ) {
        var evalCount = 0L
        var evalNanos = 0L
        var layoutCount = 0L
        var layoutNanos = 0L
        var drawCount = 0L
        var drawNanos = 0L
        var ioWaitCount = 0L
        var ioWaitNanos = 0L
        var droppedKeys = 0
        val entries = LinkedHashMap<ProfileSampleKey, SampleBucket>()
    }

    private class Frame(
        var widgetName: String = "",
        var sourceDigest: String = "",
        var kind: SampleKind = SampleKind.EVAL,
        var defSite: SourceSite? = null,
        var callSite: SourceSite? = null,
        var startNanos: Long = 0L,
        var childNanos: Long = 0L,
    )

    private class FrameStack {
        private var frames = Array(16) { Frame() }
        var depth = 0

        fun push(
            widgetName: String,
            sourceDigest: String,
            kind: SampleKind,
            defSite: SourceSite?,
            callSite: SourceSite?,
            startNanos: Long,
        ): Frame {
            if (depth == frames.size) {
                val old = frames
                frames = Array(old.size * 2) { i -> if (i < old.size) old[i] else Frame() }
            }
            return frames[depth++].also {
                it.widgetName = widgetName
                it.sourceDigest = sourceDigest
                it.kind = kind
                it.defSite = defSite
                it.callSite = callSite
                it.startNanos = startNanos
                it.childNanos = 0L
            }
        }

        fun pop(): Frame? = if (depth > 0) frames[--depth] else null

        fun peek(): Frame? = if (depth > 0) frames[depth - 1] else null

        fun clear() {
            depth = 0
        }
    }

    private val traceListener =
        object : EvalTrace.Listener {
            override fun <T> call(
                host: Host,
                defSite: SourceSite?,
                callSite: SourceSite?,
                block: () -> T,
            ): T {
                if (!checkActive()) return block()
                val inst = host as? WidgetInstance
                val widgetName = inst?.program?.name ?: ""
                val digest = inst?.program?.sourceDigest ?: ""
                return measure(widgetName, digest, SampleKind.EVAL, defSite, callSite, block)
            }
        }

    fun start(ttlMs: Long = DEFAULT_TTL_MS) {
        val now = clockMs()
        synchronized(lock) {
            startedAtMs = now
            expiresAtMs = if (ttlMs > 0L) now + ttlMs else Long.MAX_VALUE
            droppedRevisions = 0
            revisions.clear()
            EvalTrace.listener = traceListener
            EvalTrace.enabled = true
            enabled = true
        }
    }

    fun stop() {
        synchronized(lock) {
            enabled = false
            EvalTrace.enabled = false
        }
    }

    fun clear() {
        synchronized(lock) {
            droppedRevisions = 0
            revisions.clear()
        }
    }

    fun resetAll() {
        stop()
        clear()
        stack.get()?.clear()
    }

    fun checkActive(): Boolean {
        if (!enabled) return false
        val now = clockMs()
        if (now >= expiresAtMs) {
            stop()
            return false
        }
        return true
    }

    fun <T> measure(
        widgetName: String,
        sourceDigest: String,
        kind: SampleKind,
        defSite: SourceSite?,
        callSite: SourceSite?,
        block: () -> T,
    ): T {
        if (!checkActive()) return block()
        val s = stack.get() ?: FrameStack().also { stack.set(it) }
        val frame = s.push(widgetName, sourceDigest, kind, defSite, callSite, clockNanos())
        try {
            return block()
        } finally {
            s.pop()
            val inclusive = max(0L, clockNanos() - frame.startNanos)
            val self = max(0L, inclusive - frame.childNanos)
            if (kind != SampleKind.EXTERNAL_IO) {
                s.peek()?.let { parent -> parent.childNanos += inclusive }
            }
            record(widgetName, sourceDigest, kind, defSite, callSite, inclusive, self)
        }
    }

    fun recordDuration(
        widgetName: String,
        sourceDigest: String,
        kind: SampleKind,
        defSite: SourceSite?,
        callSite: SourceSite?,
        nanos: Long,
    ) {
        if (!checkActive()) return
        val clamped = max(0L, nanos)
        if (kind != SampleKind.EXTERNAL_IO) {
            stack.get()?.peek()?.let { parent -> parent.childNanos += clamped }
        }
        record(widgetName, sourceDigest, kind, defSite, callSite, clamped, clamped)
    }

    fun recordExternalIo(
        widgetName: String,
        sourceDigest: String,
        sourceName: String,
        nanos: Long,
    ) {
        if (!checkActive()) return
        val site = SourceSite(null, 0, 0, sourceName)
        record(widgetName, sourceDigest, SampleKind.EXTERNAL_IO, site, null, max(0L, nanos), max(0L, nanos))
    }

    private fun record(
        widgetName: String,
        sourceDigest: String,
        kind: SampleKind,
        defSite: SourceSite?,
        callSite: SourceSite?,
        inclusiveNanos: Long,
        selfNanos: Long,
    ) {
        val id = RevisionId(widgetName, sourceDigest)
        val sameCaller =
            callSite == null ||
                (
                    defSite != null &&
                        defSite.file == callSite.file &&
                        defSite.line == callSite.line &&
                        defSite.col == callSite.col
                )
        val key =
            ProfileSampleKey(
                kind = kind,
                file = defSite?.file,
                line = defSite?.line ?: 0,
                col = defSite?.col ?: 0,
                symbol = defSite?.symbol,
                callFile = if (sameCaller) null else callSite.file,
                callLine = if (sameCaller) 0 else callSite.line,
                callCol = if (sameCaller) 0 else callSite.col,
                callSymbol = if (sameCaller) null else callSite.symbol,
            )
        synchronized(lock) {
            if (!enabled) return
            var rev = revisions[id]
            if (rev == null) {
                if (revisions.size >= MAX_REVISIONS) {
                    droppedRevisions++
                    return
                }
                rev = RevisionBucket(id)
                revisions[id] = rev
            }
            when (kind) {
                SampleKind.EVAL -> {
                    rev.evalCount++
                    rev.evalNanos += selfNanos
                }
                SampleKind.LAYOUT -> {
                    rev.layoutCount++
                    rev.layoutNanos += selfNanos
                }
                SampleKind.DRAW -> {
                    rev.drawCount++
                    rev.drawNanos += selfNanos
                }
                SampleKind.EXTERNAL_IO -> {
                    rev.ioWaitCount++
                    rev.ioWaitNanos += selfNanos
                }
            }
            var sample = rev.entries[key]
            if (sample == null) {
                if (rev.entries.size >= MAX_ENTRIES_PER_REVISION) {
                    rev.droppedKeys++
                    return
                }
                sample = SampleBucket()
                rev.entries[key] = sample
            }
            sample.count++
            sample.inclusiveNanos += inclusiveNanos
            sample.selfNanos += selfNanos
        }
    }

    fun snapshot(): ProfileSnapshot {
        val active = checkActive()
        synchronized(lock) {
            val revs =
                revisions.values.map { rev ->
                    val entries =
                        rev.entries.entries
                            .map { (k, v) -> ProfileEntry(k, v.count, v.inclusiveNanos, v.selfNanos) }
                            .sortedWith(
                                compareByDescending<ProfileEntry> { it.selfNanos }
                                    .thenByDescending { it.inclusiveNanos }
                                    .thenByDescending { it.count }
                                    .thenBy { it.key.file ?: "" }
                                    .thenBy { it.key.line }
                                    .thenBy { it.key.col },
                            )
                    RevisionProfile(
                        widgetName = rev.id.widgetName,
                        sourceDigest = rev.id.sourceDigest,
                        evalCount = rev.evalCount,
                        evalNanos = rev.evalNanos,
                        layoutCount = rev.layoutCount,
                        layoutNanos = rev.layoutNanos,
                        drawCount = rev.drawCount,
                        drawNanos = rev.drawNanos,
                        ioWaitCount = rev.ioWaitCount,
                        ioWaitNanos = rev.ioWaitNanos,
                        droppedKeys = rev.droppedKeys,
                        entries = entries,
                    )
                }.sortedWith(
                    compareByDescending<RevisionProfile> { it.evalNanos + it.layoutNanos + it.drawNanos }
                        .thenByDescending { it.evalCount }
                        .thenBy { it.widgetName },
                )
            return ProfileSnapshot(
                active = active,
                startedAtMs = startedAtMs,
                expiresAtMs = expiresAtMs,
                droppedRevisions = droppedRevisions,
                revisions = revs,
            )
        }
    }

    fun formatReport(
        snapshot: ProfileSnapshot = snapshot(),
        currentDigests: Map<String, String> = emptyMap(),
        limitPerRevision: Int = 10,
    ): String {
        val sb = StringBuilder()
        sb.append("owl-profile active=").append(snapshot.active)
        sb.append(" revisions=").append(snapshot.revisions.size)
        if (snapshot.droppedRevisions > 0) sb.append(" droppedRevisions=").append(snapshot.droppedRevisions)
        sb.append('\n')
        for (rev in snapshot.revisions) {
            val current = currentDigests[rev.widgetName]
            val stale = current != null && current != rev.sourceDigest
            sb.append("widget=").append(rev.widgetName)
            sb.append(" rev=").append(rev.sourceDigest.take(8))
            if (stale) sb.append(" STALE")
            sb.append(" evals=").append(rev.evalCount)
            sb.append(" evalUs=").append(rev.evalNanos / 1_000L)
            sb.append(" layoutUs=").append(rev.layoutNanos / 1_000L)
            sb.append(" drawUs=").append(rev.drawNanos / 1_000L)
            sb.append(" ioWaitUs=").append(rev.ioWaitNanos / 1_000L)
            if (rev.droppedKeys > 0) sb.append(" droppedKeys=").append(rev.droppedKeys)
            sb.append('\n')
            for (entry in rev.entries.take(limitPerRevision)) {
                val k = entry.key
                sb.append("  ")
                    .append(k.kind.label)
                    .append(' ')
                    .append(k.file ?: rev.widgetName)
                    .append(':')
                    .append(k.line)
                if (k.col > 0) sb.append(':').append(k.col)
                k.symbol?.let { sb.append(" [").append(it).append(']') }
                if (k.callLine > 0) {
                    sb.append(" <- ")
                        .append(k.callFile ?: rev.widgetName)
                        .append(':')
                        .append(k.callLine)
                    k.callSymbol?.let { sb.append(" [").append(it).append(']') }
                }
                sb.append(" count=").append(entry.count)
                sb.append(" selfUs=").append(entry.selfNanos / 1_000L)
                sb.append(" inclUs=").append(entry.inclusiveNanos / 1_000L)
                sb.append('\n')
            }
        }
        return sb.toString()
    }
}
