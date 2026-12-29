package dev.omalauncher.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge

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
    private var generation = 0L

    @Volatile
    var snapshot: SearchSnapshot = SearchSnapshot.EMPTY
        private set

    fun results(
        query: String,
        enabledIds: Set<String>,
    ): Flow<SearchSnapshot> =
        flow {
            val q = query.trim()
            val gen = begin(q)
            if (q.isEmpty()) {
                emit(publish(SearchSnapshot.EMPTY, gen))
                return@flow
            }
            val active = sources.filter { it.id in enabledIds && it.available() }
            val found = HashMap<String, SearchSection>()
            var readyRemaining = active.count { !it.deferred }
            var emitted = false

            suspend fun emitSnapshot() {
                emitted = true
                emit(publish(SearchSnapshot(q, gen, active.mapNotNull { found[it.id] }), gen))
            }

            if (readyRemaining == 0) emitSnapshot()
            active.map { source ->
                flow {
                    if (source.deferred) delay(TYPING_PAUSE_MS)
                    emit(source.deferred to section(source, q))
                }
            }.merge().collect { (deferred, section) ->
                if (!deferred) readyRemaining--
                if (section != null) {
                    found[section.id] = section
                    emitSnapshot()
                } else if (readyRemaining == 0 && !emitted) {
                    emitSnapshot()
                }
            }
        }

    fun open(hitId: String): Boolean {
        val hit = snapshot.hitsById[hitId] ?: return false
        hit.onOpen()
        return true
    }

    @Synchronized
    private fun begin(query: String): Long {
        generation++
        snapshot = if (query.isEmpty()) SearchSnapshot.EMPTY else SearchSnapshot(query, generation, emptyList())
        return generation
    }

    @Synchronized
    private fun publish(
        result: SearchSnapshot,
        gen: Long,
    ): SearchSnapshot {
        if (generation == gen) snapshot = result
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
