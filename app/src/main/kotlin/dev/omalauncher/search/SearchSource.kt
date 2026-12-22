package dev.omalauncher.search

import androidx.annotation.StringRes

enum class SearchScope {
    PUBLIC,
    CONTACTS,
    FILES,
}

data class SearchHit(
    val id: String,
    val sourceId: String,
    val title: String,
    val subtitle: String = "",
    val score: Int = 0,
    val exact: Boolean = false,
    val scope: SearchScope = SearchScope.PUBLIC,
    val onOpen: () -> Unit,
)

data class SearchSection(
    val id: String,
    val label: String,
    val hits: List<SearchHit>,
)

interface SearchSource {
    val id: String

    @get:StringRes
    val labelRes: Int

    val scope: SearchScope get() = SearchScope.PUBLIC

    val deferred: Boolean get() = false

    fun available(): Boolean = true

    suspend fun query(text: String): List<SearchHit>
}
