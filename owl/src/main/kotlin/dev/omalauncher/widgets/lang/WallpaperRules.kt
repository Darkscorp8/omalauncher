package dev.omalauncher.widgets.lang

internal val WALLPAPER_PROPS = setOf("background", "padding", "fps")

internal val WALLPAPER_SOURCES = setOf("battery", "power", "modes", "motion", "media")

private val TOUCH_NODES = setOf("Button", "Chip", "Switch", "Slider", "Input", "Popup", "Terminal", "Browser")

private val INTO_STATE = setOf("run", "post", "shortcuts", "paste", "pickImage", "pickImages")

internal fun checkWallpaper(body: Body, mix: Int) {
    body.props.firstOrNull { it.name !in WALLPAPER_PROPS }?.let { fail("a wallpaper only takes ${WALLPAPER_PROPS.joinToString()}: it fills the whole screen, behind Android's clock or home", it.pos) }
    body.decls.forEach { checkDeclaration(it, mix) }
    checkNodes(body, mix)
}

private fun checkDeclaration(
    d: Decl,
    mix: Int,
) {
    when (d) {
        is Decl.Source -> if (!allowed(d.expr)) fail("a wallpaper shows before the phone is unlocked, so it reads only clock and ${WALLPAPER_SOURCES.joinToString { "android.$it" }}: no commands, web or personal data", d.expr.pos)
        is Decl.State -> if (d.persist || d.secret) fail("a wallpaper keeps nothing: its states start over whenever Android starts it, so drop ${if (d.secret) "secret" else "persist"}", d.pos)
        is Decl.Let -> if (d.persist) fail("a wallpaper keeps nothing: drop persist", d.pos)
        is Decl.Trigger -> d.stmts.forEach(::checkStatement)
        is Decl.Component -> checkNodes(d.body, mix)
        is Decl.Requires -> fail("a wallpaper runs no commands, so it requires no packages", d.pos)
        is Decl.Asset, is Decl.Meta, is Decl.Strings, is Decl.Fn, is Decl.Import -> {}
        is Decl.InputPort, is Decl.OutputPort -> fail("a wallpaper has no event ports", d.pos)
    }
}

private fun allowed(e: Expr) =
    when (e) {
        is Expr.Name -> e.name == "clock"
        is Expr.Member -> (e.e as? Expr.Name)?.name == "android" && e.name in WALLPAPER_SOURCES
        else -> false
    }

private fun checkStatement(s: Stmt) {
    when (s) {
        is Stmt.If -> (s.then + s.orElse).forEach(::checkStatement)
        is Stmt.Assign -> (s.value as? Expr.Call)?.takeIf { it.name in INTO_STATE }?.let { noAction(it) }
        is Stmt.Do -> noAction(s.call as Expr.Call)
        is Stmt.Atomic -> s.body.forEach(::checkStatement)
        is Stmt.Let -> {}
    }
}

private fun noAction(call: Expr.Call): Nothing = fail("a wallpaper only draws, so its triggers set states and run no actions like ${call.name}(...)", call.pos)

private fun checkNodes(
    body: Body,
    mix: Int,
) {
    body.handlers.firstOrNull()?.let { fail("Android keeps the touches on the lock screen and home, so a wallpaper takes no ${it.name}: move it with time, every frame { } or source tilt = android.motion", it.pos) }
    for (item in body.items) {
        when (item) {
            is Item.Node -> {
                if (item.type in TOUCH_NODES && builtInNode(item.type, mix)) fail("a wallpaper can't be touched, so it has no ${item.type}", item.pos)
                if (item.type == "screen") fail("a wallpaper has no screen { }: its nodes are the whole screen already", item.pos)
                checkNodes(item.body, mix)
            }
            is Item.If -> {
                checkNodes(item.then, mix)
                item.orElse?.let { checkNodes(it, mix) }
            }
            is Item.For -> checkNodes(item.body, mix)
            is Item.Call -> item.body?.let { checkNodes(it, mix) }
            is Item.Let -> {}
        }
    }
}

private fun fail(
    message: String,
    pos: Int,
): Nothing = throw CompileError(message, pos)
