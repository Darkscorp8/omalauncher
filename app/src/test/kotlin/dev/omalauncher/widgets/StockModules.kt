package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.LauncherModules
import dev.omalauncher.widgets.lang.ModuleResolver
import dev.omalauncher.widgets.lang.ResolvedModule
import java.io.File

val stockModules =
    LauncherModules(
        ModuleResolver { name ->
            File("src/main/assets/widget-modules", name.removePrefix("${LauncherModules.STOCK_FOLDER}/") + ".owl")
                .takeIf { name.startsWith("${LauncherModules.STOCK_FOLDER}/") && it.isFile }
                ?.let { ResolvedModule(name, "components/$name.owl", it.readText()) }
        },
    )
