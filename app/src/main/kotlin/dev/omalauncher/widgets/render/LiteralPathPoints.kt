package dev.omalauncher.widgets.render

import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.Ev
import dev.omalauncher.widgets.lang.EvalTrace
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.widgets.runtime.OwlProfiler

internal fun pathCoordinate(v: Value): Float = if (v is Num) v.v.toFloat() else v.num()?.toFloat() ?: 0f

internal class LiteralPathPoints {
    private var values = emptyArray<Value?>()

    var size = 0
        private set

    fun read(pairs: List<Ev>, env: Env) {
        check(size == 0)
        val count = pairs.size * 2
        if (values.size < count) values = arrayOfNulls(count)
        size = count
        env.host.budget.run {
            for (i in pairs.indices) {
                val xy = pairs[i].items!!
                values[2 * i] = xy[0](env)
                values[2 * i + 1] = xy[1](env)
            }
        }
    }

    fun coordinates(out: FloatArray) {
        for (i in 0 until size) out[i] = pathCoordinate(checkNotNull(values[i]))
    }

    fun clear() {
        if (size != 0) {
            values.fill(null, 0, size)
            size = 0
        }
    }

    companion object {
        fun pairs(ev: Ev): List<Ev>? {
            if (OwlProfiler.enabled || EvalTrace.enabled || ev.const != null) return null
            val points = ev.items ?: return null
            if (points.size !in 2..64) return null
            for (i in points.indices) {
                val pair = points[i]
                if (pair.const != null || pair.items?.size != 2) return null
            }
            return points
        }
    }
}
