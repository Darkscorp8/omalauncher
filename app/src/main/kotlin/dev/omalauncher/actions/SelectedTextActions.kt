package dev.omalauncher.actions

import android.content.Intent
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SelectedTextInput(
    val text: String,
    val readOnly: Boolean,
    val truncated: Boolean = false,
) {
    companion object {
        const val MAX_CHARS = 32_768

        fun parse(intent: Intent?): SelectedTextInput? {
            if (intent == null) return null
            return parse(
                action = intent.action,
                mime = intent.type,
                text = runCatching { intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) }.getOrNull(),
                readOnly = runCatching { intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false) }.getOrDefault(false),
            )
        }

        fun parse(
            action: String?,
            mime: String?,
            text: CharSequence?,
            readOnly: Boolean,
        ): SelectedTextInput? {
            if (action != Intent.ACTION_PROCESS_TEXT) return null
            if (mime != null && !mime.equals("text/plain", ignoreCase = true)) return null
            val str = text?.toString() ?: return null
            if (str.isBlank()) return null
            val truncated = str.length > MAX_CHARS
            val bounded = if (truncated) str.substring(0, MAX_CHARS) else str
            return SelectedTextInput(bounded, readOnly, truncated)
        }

        fun resultIntent(replacement: String): Intent =
            Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, replacement)
    }
}

enum class SelectedTextTargetKind(
    val wire: String,
    val isExternal: Boolean,
    val needsLinux: Boolean,
) {
    COPY("copy", isExternal = false, needsLinux = false),
    FILE_APPEND("file", isExternal = false, needsLinux = false),
    LAUNCHER("launcher", isExternal = false, needsLinux = false),
    AGENT("agent", isExternal = true, needsLinux = true),
    LINUX_COMMAND("linux", isExternal = true, needsLinux = true),
    APP_ACTION("app_action", isExternal = true, needsLinux = false),
    ;

    companion object {
        fun of(wire: String): SelectedTextTargetKind? = entries.firstOrNull { it.wire == wire }
    }
}

data class SelectedTextBinding(
    val id: String,
    val label: String,
    val kind: SelectedTextTargetKind,
    val destination: String,
    val template: String = "",
    val requiresConfirm: Boolean = kind.isExternal,
) {
    val mustConfirm: Boolean get() = kind.isExternal || requiresConfirm
}

internal object SelectedTextFormat {
    const val VERSION = 1

    fun load(text: String?): List<SelectedTextBinding> {
        val json = Versioned.read(text, VERSION) as? JSONObject ?: return emptyList()
        val arr = json.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<SelectedTextBinding>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id").trim()
            val label = item.optString("label").trim()
            val kind = SelectedTextTargetKind.of(item.optString("kind").trim()) ?: continue
            val destination = item.optString("destination").trim()
            val template = item.optString("template", "")
            if (id.isEmpty() || label.isEmpty()) continue
            if (kind != SelectedTextTargetKind.COPY && destination.isEmpty()) continue
            val confirm = item.optBoolean("confirm", kind.isExternal) || kind.isExternal
            out += SelectedTextBinding(id, label, kind, destination, template, confirm)
        }
        return out
    }

    fun encode(items: List<SelectedTextBinding>): String {
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("label", item.label)
                    .put("kind", item.kind.wire)
                    .put("destination", item.destination)
                    .put("template", item.template)
                    .put("confirm", item.mustConfirm),
            )
        }
        return Versioned.write(VERSION, JSONObject().put("items", arr))
    }
}

class SelectedTextStore(
    private val file: File,
) {
    private val lock = Any()
    private var items: ArrayList<SelectedTextBinding> = ArrayList(loadFromDisk())

    private fun loadFromDisk(): List<SelectedTextBinding> {
        val raw = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        return SelectedTextFormat.load(raw)
    }

    fun list(): List<SelectedTextBinding> = synchronized(lock) { items.toList() }

    fun save(binding: SelectedTextBinding) {
        synchronized(lock) {
            val sanitized = binding.copy(requiresConfirm = binding.mustConfirm)
            val idx = items.indexOfFirst { it.id == sanitized.id }
            if (idx >= 0) items[idx] = sanitized else items.add(sanitized)
            persistLocked()
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            if (items.removeAll { it.id == id }) persistLocked()
        }
    }

    private fun persistLocked() {
        AtomicFiles.write(file, SelectedTextFormat.encode(items).toByteArray())
    }

    companion object {
        const val FILE_NAME = "selected-text-actions.json"
    }
}

data class SelectedTextChoice(
    val binding: SelectedTextBinding,
    val available: Boolean,
    val needsConfirm: Boolean,
)

sealed interface SelectedTextOutcome {
    data class Done(
        val destination: String,
        val outputText: String? = null,
    ) : SelectedTextOutcome

    data class NeedsConfirmation(
        val choice: SelectedTextChoice,
        val preview: String,
    ) : SelectedTextOutcome

    data class Unavailable(
        val reason: String,
    ) : SelectedTextOutcome
}

internal class SelectedTextRouter(
    private val bindings: () -> List<SelectedTextBinding>,
    private val linuxAvailable: () -> Boolean,
    private val copyToClipboard: (String) -> Unit,
    private val appendToFile: (path: String, text: String) -> Boolean,
    private val runLauncher: (LauncherWord) -> Unit,
    private val runAgent: (destination: String, inertPrompt: String) -> Boolean,
    private val runLinuxCommand: (command: String, inertInput: String) -> Boolean,
    private val runAppAction: (opaqueId: String) -> Boolean,
    private val appActionAvailable: (opaqueId: String) -> Boolean = { true },
) {
    fun choices(): List<SelectedTextChoice> =
        bindings().map { b ->
            val available =
                when (b.kind) {
                    SelectedTextTargetKind.COPY -> true
                    SelectedTextTargetKind.FILE_APPEND -> b.destination.isNotBlank()
                    SelectedTextTargetKind.LAUNCHER -> LauncherWord.of(b.destination) != null
                    SelectedTextTargetKind.AGENT, SelectedTextTargetKind.LINUX_COMMAND -> linuxAvailable()
                    SelectedTextTargetKind.APP_ACTION -> appActionAvailable(b.destination)
                }
            SelectedTextChoice(b, available, b.mustConfirm)
        }

    fun formatInertPayload(
        binding: SelectedTextBinding,
        text: String,
    ): String {
        val tpl = binding.template.trim()
        if (tpl.isEmpty()) return text
        return if ("{text}" in tpl) {
            tpl.replace("{text}", text)
        } else {
            "$tpl\n\n$text"
        }
    }

    fun execute(
        bindingId: String,
        input: SelectedTextInput,
        confirmed: Boolean,
    ): SelectedTextOutcome {
        val choice = choices().firstOrNull { it.binding.id == bindingId } ?: return SelectedTextOutcome.Unavailable("missing")
        if (!choice.available) return SelectedTextOutcome.Unavailable(choice.binding.destination)
        if (choice.needsConfirm && !confirmed) {
            return SelectedTextOutcome.NeedsConfirmation(choice, formatInertPayload(choice.binding, input.text))
        }
        val b = choice.binding
        return when (b.kind) {
            SelectedTextTargetKind.COPY -> {
                copyToClipboard(input.text)
                SelectedTextOutcome.Done(b.label, input.text)
            }
            SelectedTextTargetKind.FILE_APPEND -> {
                val payload = formatInertPayload(b, input.text)
                if (appendToFile(b.destination, payload)) {
                    SelectedTextOutcome.Done(b.destination)
                } else {
                    SelectedTextOutcome.Unavailable(b.destination)
                }
            }
            SelectedTextTargetKind.LAUNCHER -> {
                val word = LauncherWord.of(b.destination) ?: return SelectedTextOutcome.Unavailable(b.destination)
                runLauncher(word)
                SelectedTextOutcome.Done(b.label)
            }
            SelectedTextTargetKind.AGENT -> {
                val payload = formatInertPayload(b, input.text)
                if (runAgent(b.destination, payload)) {
                    SelectedTextOutcome.Done(b.destination)
                } else {
                    SelectedTextOutcome.Unavailable(b.destination)
                }
            }
            SelectedTextTargetKind.LINUX_COMMAND -> {
                if (runLinuxCommand(b.destination, input.text)) {
                    SelectedTextOutcome.Done(b.destination)
                } else {
                    SelectedTextOutcome.Unavailable(b.destination)
                }
            }
            SelectedTextTargetKind.APP_ACTION -> {
                if (runAppAction(b.destination)) {
                    SelectedTextOutcome.Done(b.label)
                } else {
                    SelectedTextOutcome.Unavailable(b.destination)
                }
            }
        }
    }
}
