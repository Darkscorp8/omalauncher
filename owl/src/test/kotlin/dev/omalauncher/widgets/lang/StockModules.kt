package dev.omalauncher.widgets.lang

import java.io.File

val stockModules =
    LauncherModules(
        ModuleResolver { name ->
            File("../app/src/main/assets/widget-modules", name.removePrefix("${LauncherModules.STOCK_FOLDER}/") + ".owl")
                .takeIf { name.startsWith("${LauncherModules.STOCK_FOLDER}/") && it.isFile }
                ?.let { ResolvedModule(name, "components/$name.owl", it.readText()) }
        },
    )
