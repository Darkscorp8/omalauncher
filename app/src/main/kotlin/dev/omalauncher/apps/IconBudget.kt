package dev.omalauncher.apps

class IconBudget {
    private val sizes = LinkedHashMap<String, Long>()

    val total get() = sizes.values.sum()

    fun touch(
        key: String,
        bytes: Long,
    ) {
        sizes.remove(key)
        sizes[key] = bytes
    }

    fun remove(key: String) {
        sizes.remove(key)
    }

    fun clear() {
        sizes.clear()
    }

    fun evictions(
        limit: Long,
        keep: Set<String>,
    ): List<String> {
        var excess = total - limit
        val chosen = ArrayList<String>()
        for ((key, bytes) in sizes) {
            if (excess <= 0) break
            if (key in keep) continue
            chosen += key
            excess -= bytes
        }
        return chosen
    }
}
