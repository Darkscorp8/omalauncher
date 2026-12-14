package dev.omalauncher.search

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    private val context: Context,
    private val sources: List<SearchSource>,
) {
    private val generation = AtomicLong(0L)

    @Volatile
    var snapshot: SearchSnapshot = SearchSnapshot.EMPTY
        private set

    fun nextGeneration(): Long = generation.incrementAndGet()

    suspend fun search(
        query: String,
        enabledIds: Set<String>,
        gen: Long = nextGeneration(),
    ): SearchSnapshot {
        val q = query.trim()
        if (q.isEmpty()) {
            if (generation.get() == gen) snapshot = SearchSnapshot.EMPTY
            return SearchSnapshot.EMPTY
        }
        val active = sources.filter { it.id in enabledIds && it.available() }
        val sections =
            coroutineScope {
                active
                    .map { source ->
                        async {
                            try {
                                val hits = source.query(q)
                                if (hits.isEmpty()) null else SearchSection(source.id, context.getString(source.labelRes), hits)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                null
                            }
                        }
                    }.awaitAll()
                    .filterNotNull()
            }
        val result = SearchSnapshot(q, gen, sections)
        if (generation.get() == gen) {
            snapshot = result
        }
        return result
    }

    fun open(hitId: String): Boolean {
        val hit = snapshot.hitsById[hitId] ?: return false
        hit.onOpen()
        return true
    }
}
