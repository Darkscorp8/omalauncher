package dev.omalauncher.system

internal data class PublishedShortcut(
    val id: String,
    val label: String,
    val rank: Int,
)

internal class ShortcutPublishMemo<Desired : Any> {
    private data class Accepted<Desired>(
        val desired: Desired,
        val observed: Set<PublishedShortcut>,
    )

    private var accepted: Accepted<Desired>? = null

    fun unchanged(desired: Desired, observe: () -> List<PublishedShortcut>?): Boolean {
        val prior = accepted?.takeIf { it.desired == desired } ?: return false
        val observed = observe() ?: return false
        return observed.size == prior.observed.size && observed.toSet() == prior.observed
    }

    fun remember(
        desired: Desired,
        expected: List<Pair<String, String>>,
        succeeded: Boolean,
        observe: () -> List<PublishedShortcut>?,
    ) {
        accepted = null
        if (!succeeded || expected.map { it.first }.toSet().size != expected.size) return
        val observed = observe() ?: return
        if (observed.size != expected.size || observed.map { it.id to it.label }.toSet() != expected.toSet()) return
        accepted = Accepted(desired, observed.toSet())
    }

    fun invalidate() {
        accepted = null
    }
}
