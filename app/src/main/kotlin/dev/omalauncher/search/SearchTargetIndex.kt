package dev.omalauncher.search

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.structuralEqualityPolicy

internal class SearchTargetIndex<T : Any>(
    visibleApps: () -> List<T>,
    primaryPackageOf: (T) -> String?,
    appUsageKey: (T) -> String,
    targets: () -> List<SearchTarget>,
    disabled: () -> List<String>,
    score: (String, Long) -> Double,
    clock: () -> Long = System::currentTimeMillis,
) {
    val primaryApps: Map<String, T> by derivedStateOf(structuralEqualityPolicy()) {
        buildMap {
            for (app in visibleApps()) {
                val pkg = primaryPackageOf(app) ?: continue
                if (pkg !in this) put(pkg, app)
            }
        }
    }

    val suggested: Map<TargetKind, List<SearchTarget>> by derivedStateOf(structuralEqualityPolicy()) {
        val apps = primaryApps
        val now = clock()
        val appScores = HashMap<String, Double>()
        SearchTargets.suggested(targets(), disabled(), apps::containsKey) { target ->
            score(targetUsageKey(target), now) * OWN_USE +
                (target.pkg?.let(apps::get)?.let { app ->
                    val key = appUsageKey(app)
                    appScores.getOrPut(key) { score(key, now) }
                } ?: 0.0)
        }
    }

    private companion object {
        const val OWN_USE = 10
    }
}

internal fun targetUsageKey(target: SearchTarget) = "search-target:${target.id}"
