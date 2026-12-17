package dev.omalauncher.voice

import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobSpec
import dev.omalauncher.jobs.RunSource
import java.util.Locale

internal object SpeechModelSearch {
    fun prompt(
        language: String,
        languageName: String,
        inList: List<String>,
    ): String =
        """
        Find speech recognition models for the user of this phone, who speaks $languageName ($language), and propose the best ones.

        The launcher recognizes speech on the phone itself with sherpa-onnx, offline. It can run these kinds of model: ${SpeechModelManifest.Kind.entries.joinToString { it.wire }}.
        Already in the user's list: ${inList.joinToString("; ")}. Propose only models that are clearly better for $languageName than those, and none if there are none.

        1. Look for ready-made sherpa-onnx offline models for $languageName: Hugging Face (https://huggingface.co/api/models?search=sherpa-onnx&sort=downloads, then narrow by language) and the sherpa-onnx pretrained model lists (https://k2-fsa.github.io/sherpa/onnx/pretrained_models/index.html). Prefer the lowest word error rate on real $languageName speech, then the smaller size: a model of more than about 1 GB is too big for a phone, and an int8 file beats a float one of the same model.
        2. For each model you pick (at most three, the best first) get the exact files it needs. `curl -s "https://huggingface.co/api/models/OWNER/REPO/tree/main?recursive=1"` lists every file's `size` and, for a large file, `lfs.oid`, which is its SHA-256. A file without `lfs` is small: download it and run sha256sum. Take only the files its kind reads (one encoder, not two).
        3. For each, make a folder ~/.config/omalauncher/${SpeechModelProposals.GUEST_DIR}/<id>/ holding one file, model.toml, in the format below. Do not download the model's files: the launcher does that once the user accepts. The files must be on ${SpeechModelManifest.HOSTS.joinToString(" or ")} and a model.toml that breaks a rule is left out.
        4. Put in `description` why the model suits $languageName, and in `licence` the licence exactly as the model's page states it; never hide a non-commercial one.
        Write nothing outside those folders. When you are done, print one line for each proposal.

        model.toml:
        ${SpeechModelManifest.format()}
        """.trimIndent()

    enum class Outcome { STARTED, NO_AGENT }

    fun start(
        runtime: Runtime,
        locale: Locale,
        languageName: String,
        inList: List<String>,
        started: (Outcome) -> Unit,
    ) {
        val language = SpeechModels.normalizeLanguage(locale.language)
        runtime.whenLinux({
            val agent = runtime.agents.default
            if (agent == null) {
                runtime.openSettings(SettingsPage.Agents)
                return@whenLinux started(Outcome.NO_AGENT)
            }
            val spec =
                JobSpec(
                    id = JobSpec.sanitizeId("speech-models-$language-${System.currentTimeMillis()}"),
                    title = "Speech models for $languageName",
                    agent = agent.bin,
                    prompt = prompt(language, languageName, inList),
                    mode = JobMode.ASK,
                )
            runtime.jobStore.saveFromUi(spec, agent.bin, spec.mode)
            runtime.jobRunner.startJob(spec = spec, source = RunSource.MANUAL)
            started(Outcome.STARTED)
        })
    }
}
