package dev.omalauncher.recovery

import dev.omalauncher.BuildConfig
import dev.omalauncher.widgets.WidgetIdentity
import dev.omalauncher.widgets.lang.Compiler

class Recovery(
    val startup: StartupGuard,
    val revisions: SourceRevisions,
    val identity: WidgetIdentity,
)

val compilerIdentity: String get() = "${Compiler.IDENTITY}, launcher ${BuildConfig.VERSION_CODE}"
