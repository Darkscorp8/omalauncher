package dev.omalauncher.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import java.util.concurrent.atomic.AtomicLong

data class SearchSnapshot(
    val query: String,
    val generation: Long,
    val sections: List<SearchSection>,
) {
    val hitsById: Map<String, SearchHit> =
        sections.flatMap { it.hits }.associateBy { it.id }

    companion object {
        val EMPTY = SearchSnapshot("", 0L, emptyList())
    }
}

class SearchEngine(
    private val sources: List<SearchSource>,
    private val label: (Int) -> String,
) {
    private val generation = AtomicLong(0L)

    @Volatile
    var snapshot: SearchSnapshot = SearchSnapshot.EMPTY
        private set

    fun results(
        query: String,
        enabledIds: Set<String>,
    ): Flow<SearchSnapshot> =
        flow {
            val gen = generation.incrementAndGet()
            val q = query.trim()
            if (q.isEmpty()) {
                emit(publish(SearchSnapshot.EMPTY, gen))
                return@flow
            }
            val active = sources.filter { it.id in enabledIds && it.available() }
            val (deferred, ready) = active.partition { it.deferred }
            val found = HashMap<String, SearchSection>()

            fun snapshotNow() = publish(SearchSnapshot(q, gen, active.mapNotNull { found[it.id] }), gen)

            coroutineScope { ready.map { async { section(it, q) } }.awaitAll() }.filterNotNull().forEach { found[it.id] = it }
            emit(snapshotNow())
            if (deferred.isEmpty()) return@flow
            delay(TYPING_PAUSE_MS)
            deferred.map { source -> flow { section(source, q)?.let { emit(it) } } }.merge().collect { section ->
                found[section.id] = section
                emit(snapshotNow())
            }
        }

    fun open(hitId: String): Boolean {
        val hit = snapshot.hitsById[hitId] ?: return false
        hit.onOpen()
        return true
    }

    private fun publish(
        result: SearchSnapshot,
        gen: Long,
    ): SearchSnapshot {
        if (generation.get() == gen) snapshot = result
        return result
    }

    private suspend fun section(
        source: SearchSource,
        query: String,
    ): SearchSection? =
        try {
            source.query(query).takeIf { it.isNotEmpty() }?.let { SearchSection(source.id, label(source.labelRes), it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    companion object {
        const val TYPING_PAUSE_MS = 275L
    }
}
