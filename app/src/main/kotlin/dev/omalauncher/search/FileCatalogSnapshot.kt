package dev.omalauncher.search

import dev.omalauncher.widgets.lang.SearchCatalog

data class IndexedFile(
    val tree: String,
    val docId: String,
    val name: String,
    val path: String,
    val isDir: Boolean,
)

internal class FileCatalogSnapshot private constructor(
    val generation: Int,
    private val files: List<IndexedFile>,
    val catalog: SearchCatalog<IndexedFile>,
) {
    companion object {
        fun build(
            generation: Int,
            files: List<IndexedFile>,
            previous: FileCatalogSnapshot?,
            checkCanceled: () -> Unit,
        ): FileCatalogSnapshot {
            checkCanceled()
            if (previous != null && previous.catalog.hasCurrentRules && previous.files.size == files.size &&
                files.indices.all { checkCanceled(); previous.files[it] == files[it] } &&
                previous.catalog.hasCurrentRules
            ) {
                checkCanceled()
                return FileCatalogSnapshot(generation, previous.files, previous.catalog)
            }
            val snapshot = files.toList()
            val name = { file: IndexedFile -> checkCanceled(); file.name }
            val aliases: (IndexedFile) -> List<String> = { emptyList() }
            val catalog = previous?.catalog?.refresh(snapshot, name, aliases) ?: SearchCatalog.reusable(snapshot, name, aliases)
            checkCanceled()
            return FileCatalogSnapshot(generation, snapshot, catalog)
        }
    }
}
