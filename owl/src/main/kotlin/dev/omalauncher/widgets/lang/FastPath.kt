package dev.omalauncher.widgets.lang

internal fun numberish(ev: Ev) = ev.const == null || ev.const is Num

internal fun fastOf(ev: Ev): Fast =
    ev.fast ?: Fast { env ->
        val v = ev(env)
        if (v is Num) v.v else Double.NaN
    }

internal fun numeric(
    slow: Ev,
    fast: Fast,
): Ev {
    if (slow.const != null) return slow
    return Ev(
        null,
        { env ->
            val d = fast.of(env)
            if (d.isNaN()) slow(env) else Num(d)
        },
        fast,
        slow,
    )
}

internal fun arithmetic(
    op: String,
    a: Ev,
    b: Ev,
    slow: Ev,
): Ev {
    if (slow.const != null || !numberish(a) || !numberish(b)) return slow
    val x = fastOf(a)
    val y = fastOf(b)
    // Same results as Builtins.operator for two numbers.
    when (op) {
        "+" -> return numeric(slow) { env -> x.of(env) + y.of(env) }
        "-" -> return numeric(slow) { env -> x.of(env) - y.of(env) }
        "*" -> return numeric(slow) { env -> x.of(env) * y.of(env) }
        "/" -> return numeric(slow) { env ->
            val p = x.of(env)
            val q = y.of(env)
            if (q == 0.0 && !p.isNaN()) 0.0 else p / q
        }
        "%" -> return numeric(slow) { env ->
            val p = x.of(env)
            val q = y.of(env)
            if (q == 0.0 && !p.isNaN()) 0.0 else ((p % q) + q) % q
        }
    }
    if (a.fast == null && b.fast == null) return slow
    val test: ((Int) -> Boolean)? =
        when (op) {
            "<" -> { c -> c < 0 }
            "<=" -> { c -> c <= 0 }
            ">" -> { c -> c > 0 }
            ">=" -> { c -> c >= 0 }
            else -> null
        }
    if (test == null) return slow
    return Ev(null) { env ->
        val p = x.of(env)
        val q = y.of(env)
        if (p.isNaN() || q.isNaN()) slow(env) else bool(test((p + 0.0).compareTo(q + 0.0)))
    }
}

internal fun numericCall(
    name: String,
    args: List<Ev>,
    slow: Ev,
): Ev {
    val fast: Fast =
        when {
            (name == "min" || name == "max") && args.size >= 2 -> {
                if (!args.all(::numberish)) return slow
                val f = args.map(::fastOf)
                val min = name == "min"
                Fast { env ->
                    env.host.budget.tick()
                    var acc = f[0].of(env)
                    for (i in 1 until f.size) acc = if (min) Math.min(acc, f[i].of(env)) else Math.max(acc, f[i].of(env))
                    acc
                }
            }
            args.size == 1 -> {
                val g = Builtins.numeric1[name] ?: return slow
                val a = args[0]
                if (!numberish(a)) return slow
                val x = fastOf(a)
                Fast { env ->
                    env.host.budget.tick()
                    g.of(x.of(env))
                }
            }
            args.size == 2 -> {
                val g = Builtins.numeric2[name] ?: return slow
                val a = args[0]
                val b = args[1]
                if (!numberish(a) || !numberish(b)) return slow
                val x = fastOf(a)
                val y = fastOf(b)
                Fast { env ->
                    env.host.budget.tick()
                    g.of(x.of(env), y.of(env))
                }
            }
            args.size == 3 -> {
                val g = Builtins.numeric3[name] ?: return slow
                val a = args[0]
                val b = args[1]
                val c = args[2]
                if (!numberish(a) || !numberish(b) || !numberish(c)) return slow
                val x = fastOf(a)
                val y = fastOf(b)
                val z = fastOf(c)
                Fast { env ->
                    env.host.budget.tick()
                    g.of(x.of(env), y.of(env), z.of(env))
                }
            }
            else -> return slow
        }
    return numeric(slow, fast)
}
