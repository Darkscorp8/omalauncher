package dev.omalauncher.widgets

import dev.omalauncher.widgets.market.CatalogEntry

internal class MarketFileIndex(
    installed: Map<String, Market.Installed>,
    entries: List<CatalogEntry>,
) {
    private val ownerByFile = HashMap<String, Market.Installed>()
    private val entryByFile by lazy(LazyThreadSafetyMode.NONE) {
        val byFile = HashMap<String, CatalogEntry>()
        if (ownerByFile.isNotEmpty()) {
            for (entry in entries) {
                val record = installed[entry.key] ?: continue
                byFile.putIfAbsent(record.file, entry)
                for (page in record.pages) byFile.putIfAbsent(page.file, entry)
                if (byFile.size == ownerByFile.size) break
            }
        }
        byFile
    }

    init {
        for (record in installed.values) {
            ownerByFile.putIfAbsent(record.file, record)
            for (page in record.pages) ownerByFile.putIfAbsent(page.file, record)
        }
    }

    fun installedFrom(file: String): Boolean = file in ownerByFile

    fun sourceOf(file: String): String? = ownerByFile[file]?.source

    fun entryFor(file: String): CatalogEntry? = entryByFile[file]
}
