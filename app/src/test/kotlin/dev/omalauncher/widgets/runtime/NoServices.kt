package dev.omalauncher.widgets.runtime

import dev.omalauncher.linux.ShellResult
import dev.omalauncher.system.Owner
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.lang.Value
import kotlinx.coroutines.flow.Flow
import java.io.File

internal class NoServices : Services {
    override fun browser(
        url: String?,
        js: Boolean,
        zoom: Double,
    ): EmbeddedBrowser = error("no browser")

    override suspend fun cmd(
        command: String,
        timeoutSeconds: Int,
    ): ShellResult = error("no shell")

    override suspend fun http(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray?,
        method: String,
        pin: String?,
    ): ShellResult = error("no http")

    override fun run(
        command: String,
        done: (ShellResult?) -> Unit,
    ) = error("no run")

    override suspend fun stream(
        widgetId: String,
        command: String,
        onLine: suspend (String) -> Unit,
    ) = error("no stream")

    override suspend fun android(name: String): Value = error("no android")

    override fun act(
        name: String,
        args: List<Value>,
        done: () -> Unit,
    ) = error("no act")

    override fun guestFile(path: String): File = error("no guest")

    override fun fileUpdates(path: String): Flow<String> = error("no files")

    override fun terminal(
        command: String?,
        fontSize: Double?,
        owner: Owner,
    ): EmbeddedTerminal = error("no terminal")
}
