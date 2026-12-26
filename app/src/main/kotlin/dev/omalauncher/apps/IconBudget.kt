package dev.omalauncher.apps

class IconBudget {
    private val sizes = LinkedHashMap<String, Long>(16, 0.75f, true)

    @Volatile
    var total: Long = 0
        private set

    @Synchronized
    fun accessed(key: String) {
        sizes[key]
    }

    @Synchronized
    fun touch(
        key: String,
        bytes: Long,
    ) {
        total += bytes - (sizes.put(key, bytes) ?: 0L)
    }

    @Synchronized
    fun remove(key: String) {
        total -= sizes.remove(key) ?: 0L
    }

    @Synchronized
    fun clear() {
        sizes.clear()
        total = 0L
    }

    @Synchronized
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
