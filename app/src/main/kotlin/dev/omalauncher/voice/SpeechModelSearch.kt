package dev.omalauncher.voice

import dev.omalauncher.Runtime
import dev.omalauncher.SettingsPage
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.RunSource

internal object SpeechModelSearch {
    fun prompt(
        language: String,
        languageName: String,
        inList: List<String>,
    ): String =
        """
        Find speech recognition models for the user of this phone, who speaks $languageName ($language), and propose the best ones.

        The launcher recognizes speech on the phone itself with sherpa-onnx, offline. It can run these kinds of model: ${RecognizerKind.entries.joinToString { it.wire }}.
        Already in the user's list: ${inList.joinToString("; ")}. Propose only models that are clearly better for $languageName than those, and none if there are none.

        1. Look for ready-made sherpa-onnx offline models for $languageName: Hugging Face (https://huggingface.co/api/models?search=sherpa-onnx&sort=downloads, then narrow by language) and the sherpa-onnx pretrained model lists (https://k2-fsa.github.io/sherpa/onnx/pretrained_models/index.html). Prefer the lowest word error rate on real $languageName speech, then the smaller size: a model of more than about 1 GB is too big for a phone, and an int8 file beats a float one of the same model.
        """.trimIndent() + "\n" + proposing(languageName, RecognizerKind.entries)

    fun voicePrompt(
        language: String,
        languageName: String,
        inList: List<String>,
    ): String =
        """
        Find text-to-speech voices for the user of this phone, who speaks $languageName ($language), and propose the best ones.

        The launcher reads replies aloud on the phone itself with sherpa-onnx 2, offline. It can run these kinds of model: ${VoiceKind.entries.joinToString { it.wire }}.
        Already in the user's list: ${inList.joinToString("; ")}. Propose only voices that are likely to sound better in $languageName than those or offer a clearly different voice, and none if there are none.

        1. Look for ready-made sherpa-onnx text-to-speech models for $languageName: the samples page (https://k2-fsa.github.io/sherpa/onnx/tts/all/index.html), Hugging Face (https://huggingface.co/api/models?search=sherpa-onnx-tts&sort=downloads, also vits-piper, vits-mms, kokoro, matcha and kitten) and https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models. Prefer the most natural voice, then the smaller size: a model of more than about 400 MB is too big, and it must speak faster than real time on a phone's CPU.
           The launcher gives the model plain text. sherpa-onnx 2 has no eSpeak and ignores espeak-ng-data, so a model that needs phonemes (Piper, Kokoro, Matcha, Kitten) works only with a lexicon file for $languageName made for it: put that file in the lexicon role, and leave the model out if there is none. A vits model whose metadata says frontend=characters (MMS voices) needs no lexicon. A model that needs a recording of a voice to imitate does not work.
           If you are not sure a model reads plain $languageName text, try it: in a temporary folder, `pip install sherpa-onnx` in a venv, have it say a sentence, and leave it out if the audio is empty. Delete the folder afterwards.
           When the voice has a short recording at an address the rules below allow, put it in `sample`, so the user can listen before downloading. Name the voices of a model that has several in `speakers`.
        """.trimIndent() + "\n" + proposing(languageName, VoiceKind.entries)

    private fun proposing(
        languageName: String,
        kinds: List<SpeechModelKind>,
    ): String =
        """
        2. For each model you pick (at most three, the best first) get the exact files it needs. `curl -s "https://huggingface.co/api/models/OWNER/REPO/tree/main?recursive=1"` lists every file's `size` and, for a large file, `lfs.oid`, which is its SHA-256. A file without `lfs` is small: download it and run sha256sum. Take only the files its kind reads (one encoder, not two).
        3. For each, make a folder ~/.config/omalauncher/${SpeechModelProposals.GUEST_DIR}/<id>/ holding one file, model.toml, in the format below. Do not put the model's files there: the launcher downloads them once the user accepts. The files must be on ${SpeechModelManifest.HOSTS.joinToString(" or ")} and a model.toml that breaks a rule is left out.
        4. Put in `description` why the model suits $languageName, and in `licence` the licence exactly as the model's page states it; never hide a non-commercial one.
        Leave nothing else behind outside those folders. When you are done, print one line for each proposal.

        model.toml:
        """.trimIndent() + "\n" + SpeechModelManifest.format(kinds)

    enum class Outcome { STARTED, NO_AGENT }

    fun start(
        runtime: Runtime,
        prompt: String,
        title: String,
        started: (Outcome) -> Unit,
    ) {
        runtime.whenLinux({
            val agent = runtime.agents.default
            if (agent == null) {
                runtime.openSettings(SettingsPage.Agents)
                return@whenLinux started(Outcome.NO_AGENT)
            }
            runtime.jobRunner.startRun(
                source = RunSource.MANUAL,
                agent = agent.bin,
                projectId = null,
                prompt = prompt,
                mode = JobMode.ASK,
                title = title,
            )
            started(Outcome.STARTED)
        })
    }
}
