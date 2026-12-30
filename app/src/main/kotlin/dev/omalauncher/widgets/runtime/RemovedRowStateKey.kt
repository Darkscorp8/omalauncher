package dev.omalauncher.widgets.runtime

internal fun removedRowStateKey(
    k: String,
    forKeyPrefix: String,
    removedRowKeys: Set<String>,
): Boolean {
    if (!k.startsWith(forKeyPrefix)) return false
    val start = k.indexOf('[', forKeyPrefix.length)
    if (start < 0) return false
    val end = k.indexOf(']', start + 1)
    if (end < 0) return false
    val rowKey = k.substring(start + 1, end)
    if (rowKey in removedRowKeys) return true
    if (removedRowKeys.size >= 32 && rowKey.length <= 256) {
        var slash = rowKey.indexOf('/')
        if (slash < 0) return false
        var later = slash
        var probes = 0
        while (later >= 0 && probes++ < 8) later = rowKey.indexOf('/', later + 1)
        if (later < 0) {
            while (slash >= 0) {
                if (rowKey.substring(0, slash) in removedRowKeys) return true
                slash = rowKey.indexOf('/', slash + 1)
            }
            return false
        }
    }
    for (rk in removedRowKeys) {
        if (rk.length < rowKey.length && rowKey[rk.length] == '/' && rowKey.startsWith(rk)) return true
    }
    return false
}
