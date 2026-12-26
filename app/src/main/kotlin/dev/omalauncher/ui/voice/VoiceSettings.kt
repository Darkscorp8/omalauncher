package dev.omalauncher.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.content.Intent
import android.net.ConnectivityManager
import android.provider.Settings
import android.text.format.Formatter
import dev.omalauncher.AssistActivity
import dev.omalauncher.system.declares
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ScreenAgent
import dev.omalauncher.SettingsPage
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.ScreenAccessRow
import dev.omalauncher.ui.TextSize
import dev.omalauncher.voice.InstalledSpeechModels
import dev.omalauncher.voice.SamplePlayer
import dev.omalauncher.voice.Speaker
import dev.omalauncher.voice.SpeechEngine
import dev.omalauncher.voice.SpeechModel
import dev.omalauncher.voice.SpeechModelChoice
import dev.omalauncher.voice.SpeechModelKind
import dev.omalauncher.voice.SpeechModelProposals
import dev.omalauncher.voice.SpeechModelSearch
import dev.omalauncher.voice.SpeechModels
import dev.omalauncher.voice.VoiceKind
import dev.omalauncher.voice.VoiceModel
import dev.omalauncher.voice.VoiceModels
import dev.omalauncher.voice.VoiceSession
import dev.omalauncher.voice.speaker
import dev.omalauncher.voice.voiceName
import dev.omalauncher.ui.kit.DialogWindow
import dev.omalauncher.ui.kit.Menu
import dev.omalauncher.ui.kit.MenuEntry
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.PlainButton
import dev.omalauncher.ui.kit.ProgressBar
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp

@Composable
internal fun VoiceSettings(
    runtime: Runtime,
    session: VoiceSession,
    speaker: Speaker,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val resources = LocalResources.current
    var returns by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        speaker.warmUp()
        returns++
        onPauseOrDispose {}
    }
    // The engine can't say what it has before it's up.
    val ready = speaker.ready
    val language = session.language
    val launcher = configuration.locales[0]
    val shown = language ?: launcher.language
    val readers = rememberModels(VoiceModels)
    val readersUsed = readers.models.filter { model -> model.files.changes.let { model.files.used(context) } }.map { it.id }
    val engineLanguages by produceState(emptyList<String>(), ready, returns, readersUsed) { value = speaker.languages() }
    val languages =
        remember(engineLanguages) {
            (engineLanguages + AppLanguage.supported.map { Locale.forLanguageTag(it).language })
                .distinct()
                .sortedBy { AppLanguage.name(it).lowercase(launcher) }
        }
    val voices by key(shown) { produceState(emptyList<android.speech.tts.Voice>(), ready, returns) { value = speaker.voices(shown) } }
    val locale = speaker.locale
    val reader = readers.active(locale)
    val reads by key(locale) { produceState(true, ready, returns, reader) { value = speaker.reads(locale) } }
    val proposals = rememberProposals()
    val recordings = remember { SamplePlayer() }
    DisposableEffect(recordings) { onDispose { recordings.stop() } }

    fun sampleText(locale: Locale) = AppLanguage.stringIn(context, locale, R.string.voice_sample) ?: AppLanguage.name(locale.toLanguageTag())

    fun sample() {
        recordings.stop()
        speaker.stop()
        speaker.speak(sampleText(speaker.locale))
    }

    fun sampleOf(model: VoiceModel) {
        recordings.stop()
        val spoken = speaker.locale.takeIf(model::speaks) ?: Locale(model.languages.first())
        speaker.sample(sampleText(spoken), model, spoken)
    }

    fun use(
        language: String? = session.language,
        voice: String? = session.voice,
        rate: Float = session.rate,
    ) {
        session.useVoice(language, voice, rate)
        sample()
    }

    DialogWindow(onDismiss) {
        Text(stringResource(R.string.voice_voice), tone = TextTone.Accent, size = TextSize.Title)

        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            var pickLanguage by remember { mutableStateOf(false) }
            Setting(stringResource(R.string.voice_assistant)) { AssistantRow() }
            Setting(stringResource(R.string.voice_language)) {
                Box {
                    Pick(if (language == null) stringResource(R.string.voice_language_launcher, AppLanguage.name(launcher.language)) else AppLanguage.name(language), verbatim = true) { pickLanguage = true }
                    if (pickLanguage) {
                        Menu(
                            entries =
                                (listOf<String?>(null) + languages).map { option ->
                                    MenuEntry.Item(
                                        label = option?.let(AppLanguage::name) ?: resources.getString(R.string.voice_language_launcher, AppLanguage.name(launcher.language)),
                                        onClick = { use(language = option, voice = null) },
                                        current = option == language,
                                        verbatim = true,
                                    )
                                },
                            onDismiss = { pickLanguage = false },
                            position = BelowAnchorStart,
                            markerColumn = true,
                        )
                    }
                }
            }

            OnDevice(
                name = stringResource(R.string.voice_recognition),
                phone = stringResource(R.string.voice_recognition_phone),
                unknown = R.string.voice_model_language,
                installed = rememberModels(SpeechModels),
                locale = locale,
            )
            ModelProposals(
                proposals = proposals,
                shows = { it !is VoiceKind },
                find = stringResource(R.string.voice_find_models, AppLanguage.name(locale.language)),
                openAgents = { runtime.openSettings(SettingsPage.Agents) },
                onFind = { started ->
                    val name = AppLanguage.name(locale.language)
                    val prompt = SpeechModelSearch.prompt(SpeechModelChoice.normalizeLanguage(locale.language), name, SpeechModels.all(context).map { it.label(context) })
                    SpeechModelSearch.start(runtime, prompt, resources.getString(R.string.voice_find_models_job, name), started)
                },
            )

            Setting(stringResource(R.string.voice_send_after)) {
                Row {
                    for (ms in VoiceSession.SEND_AFTER) {
                        val label = if (ms == 0L) stringResource(R.string.voice_send_after_off) else stringResource(R.string.voice_seconds, (ms / 1000).toInt())
                        PlainButton(label, { session.useSendAfter(ms) }, tone = if (ms == session.sendAfter) TextTone.Accent else TextTone.Muted, small = true)
                    }
                }
            }

            Setting(stringResource(R.string.voice_home_bubble)) {
                Row {
                    PlainButton(stringResource(R.string.style_on), { session.showHomeBubble(true) }, tone = if (session.homeBubble) TextTone.Accent else TextTone.Muted, small = true)
                    PlainButton(stringResource(R.string.style_off), { session.showHomeBubble(false) }, tone = if (session.homeBubble) TextTone.Muted else TextTone.Accent, small = true)
                }
            }

            if (ScreenAgent.declared(context)) {
                Setting(stringResource(R.string.voice_screen)) {
                    ScreenAccessRow(stringResource(R.string.voice_screen_on), stringResource(R.string.voice_screen_off), stringResource(R.string.voice_screen_why))
                }
            }

            OnDevice(
                name = stringResource(R.string.voice_reading),
                phone = stringResource(R.string.voice_reading_phone),
                unknown = R.string.voice_reader_language,
                installed = readers,
                locale = locale,
                onPicked = ::sample,
            ) { model -> Button(stringResource(R.string.voice_sample_play), { sampleOf(model) }, variant = ButtonVariant.Text) }
            if (reader == null) Button(stringResource(R.string.voice_sample_play), ::sample, variant = ButtonVariant.Text)
            speaker.problem?.let { Text(it, tone = TextTone.Danger, size = TextSize.Small, verbatim = true) }
            ModelProposals(
                proposals = proposals,
                shows = { it is VoiceKind },
                find = stringResource(R.string.voice_find_voices, AppLanguage.name(locale.language)),
                openAgents = { runtime.openSettings(SettingsPage.Agents) },
                onFind = { started ->
                    val name = AppLanguage.name(locale.language)
                    val prompt = SpeechModelSearch.voicePrompt(SpeechModelChoice.normalizeLanguage(locale.language), name, VoiceModels.all(context).map { it.label(context) })
                    SpeechModelSearch.start(runtime, prompt, resources.getString(R.string.voice_find_voices_job, name), started)
                },
            ) { recording ->
                val playing = recordings.playing == recording
                Button(stringResource(if (playing) R.string.voice_sample_stop else R.string.voice_sample_play), {
                    speaker.stop()
                    if (playing) recordings.stop() else recordings.play(recording)
                }, variant = ButtonVariant.Text)
                if (recordings.failed == recording) Text(stringResource(R.string.voice_sample_failed), tone = TextTone.Danger, size = TextSize.Small)
            }

            if (reader != null) {
                if (reader.engine.speakers > 1) ReaderVoice(reader, session.voice) { use(voice = it) }
            } else if (voices.isNotEmpty()) {
                var pickVoice by remember { mutableStateOf(false) }
                // The engine's names (de-de-x-deb-local) say nothing to most. A voice and its online twin
                // (de-de-x-deb-network) share the number.
                val labels =
                    remember(voices) {
                        val numbers = HashMap<String, Int>()
                        val count = HashMap<String, Int>()
                        voices.associate { v ->
                            val region = v.locale.getDisplayCountry(launcher).ifEmpty { AppLanguage.name(v.locale.language) }
                            val twin = region + "|" + v.name.substringAfter("-x-", v.name).substringBeforeLast('-')
                            val n = numbers.getOrPut(twin) { (count[region] ?: 0).plus(1).also { count[region] = it } }
                            v.name to (if (v.isNetworkConnectionRequired) "$region $n · ${resources.getString(R.string.voice_online)}" else "$region $n")
                        }
                    }
                val current = voices.firstOrNull { it.name == session.voice }
                // A stand-in like Google's "de-DE-language" is left out of the engine's list.
                val chosen by produceState<String?>(null, voices, current, session.language) {
                    value = if (current != null) null else speaker.current()?.let { v -> labels[v.name] ?: v.locale.getDisplayCountry(launcher).ifEmpty { null } }
                }
                val default = chosen?.let { stringResource(R.string.voice_default_named, it) } ?: stringResource(R.string.voice_default)
                Setting(stringResource(R.string.voice_voice)) {
                    Box {
                        Pick(current?.let { labels[it.name] } ?: default, verbatim = true) { pickVoice = true }
                        if (pickVoice) {
                            Menu(
                                entries =
                                    (listOf<android.speech.tts.Voice?>(null) + voices).map { option ->
                                        MenuEntry.Item(
                                            label = option?.let { labels[it.name] } ?: default,
                                            onClick = { use(voice = option?.name) },
                                            sublabel = option?.name.orEmpty(),
                                            current = option == current,
                                            verbatim = true,
                                        )
                                    },
                                onDismiss = { pickVoice = false },
                                position = BelowAnchorStart,
                                markerColumn = true,
                            )
                        }
                    }
                }
            }

            Setting(stringResource(R.string.voice_speed)) {
                Row {
                    for (r in RATES) {
                        PlainButton("${r.toString().removeSuffix(".0")}×", { use(rate = r) }, tone = if (r == session.rate) TextTone.Accent else TextTone.Muted, small = true)
                    }
                }
            }

            if (!reads) {
                Text(stringResource(R.string.voice_no_voice, AppLanguage.name(speaker.locale.language)), tone = TextTone.Danger, size = TextSize.Small, verbatim = true)
            }
            Button(stringResource(R.string.voice_tts_settings), onClick = {
                val settings = Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(settings) }.onFailure { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, variant = ButtonVariant.Primary)
        }
    }
}

private class InstalledModels<E : SpeechEngine>(
    val choice: SpeechModelChoice<E>,
    val models: List<SpeechModel<E>>,
) {
    @Composable
    fun active(locale: Locale): SpeechModel<E>? {
        val context = LocalContext.current
        val files = models.map { it.files.changes to it.files.on(context) }
        return remember(files, choice.changes, locale, models) { choice.activeFor(context, locale, models) }
    }
}

@Composable
private fun <E : SpeechEngine> rememberModels(choice: SpeechModelChoice<E>): InstalledModels<E> {
    val context = LocalContext.current
    return remember(choice, InstalledSpeechModels.changes) { InstalledModels(choice, choice.all(context)) }
}

@Composable
private fun <E : SpeechEngine> OnDevice(
    name: String,
    phone: String,
    unknown: Int,
    installed: InstalledModels<E>,
    locale: Locale,
    onPicked: () -> Unit = {},
    onDownloaded: @Composable (SpeechModel<E>) -> Unit = {},
) {
    val context = LocalContext.current
    val models = installed.models
    val changes = models.map { it.files.changes }
    val eligible = remember(changes, models, locale) { models.filter { it.speaks(locale) && it.files.downloaded(context) } }
    val active = installed.active(locale)
    Setting(name) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (eligible.isNotEmpty()) {
                var picking by remember { mutableStateOf(false) }
                Box {
                    Pick(active?.label?.invoke(context) ?: phone, verbatim = true) { picking = true }
                    if (picking) {
                        Menu(
                            entries =
                                (listOf<SpeechModel<E>?>(null) + eligible).map { option ->
                                    MenuEntry.Item(
                                        label = option?.label?.invoke(context) ?: phone,
                                        onClick = {
                                            installed.choice.setPreferred(context, locale, option)
                                            onPicked()
                                        },
                                        current = option == active,
                                        verbatim = true,
                                    )
                                },
                            onDismiss = { picking = false },
                            position = BelowAnchorStart,
                            markerColumn = true,
                        )
                    }
                }
            } else {
                Text(phone, Modifier.padding(vertical = 6.dp), tone = TextTone.Foreground, size = TextSize.Item)
            }
            for (model in models) {
                SpeechModelRow(model, locale, unknown, removable = model !in installed.choice.builtin) { onDownloaded(model) }
            }
        }
    }
}

private class Proposals(
    val scan: SpeechModelProposals.Scan?,
    val refresh: () -> Unit,
)

@Composable
private fun rememberProposals(): Proposals {
    val context = LocalContext.current
    var round by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(PROPOSALS_POLL_MS)
            round++
        }
    }
    val scan by produceState<SpeechModelProposals.Scan?>(null, round, InstalledSpeechModels.changes) {
        value = withContext(Dispatchers.IO) { SpeechModelProposals.scan(SpeechModelProposals.dir(context), InstalledSpeechModels.ids(context)) }
    }
    return Proposals(scan) { round++ }
}

@Composable
private fun ModelProposals(
    proposals: Proposals,
    shows: (SpeechModelKind?) -> Boolean,
    find: String,
    openAgents: () -> Unit,
    onFind: ((SpeechModelSearch.Outcome) -> Unit) -> Unit,
    sample: @Composable (String) -> Unit = {},
) {
    val context = LocalContext.current
    var started by remember { mutableStateOf(false) }
    val shown = proposals.scan?.proposals.orEmpty().filter { shows(it.manifest.kind) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (shown.isNotEmpty()) {
            Text(stringResource(R.string.voice_proposals, shown.size), tone = TextTone.Muted, size = TextSize.Small)
            for (proposal in shown) {
                ProposalRow(
                    proposal = proposal,
                    onAdd = {
                        SpeechModelProposals.accept(context, proposal)
                        proposals.refresh()
                    },
                    onDismiss = {
                        SpeechModelProposals.discard(proposal)
                        proposals.refresh()
                    },
                    sample = sample,
                )
            }
        }
        proposals.scan?.refused.orEmpty().filter { shows(it.kind) }.forEach {
            Text(stringResource(R.string.voice_proposal_refused, it.message), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        }
        if (started && shown.isEmpty()) {
            Text(stringResource(R.string.voice_find_started), tone = TextTone.Muted, size = TextSize.Small)
            Button(stringResource(R.string.voice_find_agents), openAgents, variant = ButtonVariant.Text)
        }
        Button(find, { onFind { started = it == SpeechModelSearch.Outcome.STARTED } }, variant = ButtonVariant.Primary, verbatim = true)
    }
}

@Composable
private fun ProposalRow(
    proposal: SpeechModelProposals.Proposal,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
    sample: @Composable (String) -> Unit,
) {
    val context = LocalContext.current
    val manifest = proposal.manifest
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(manifest.name, size = TextSize.Item, verbatim = true)
        Text(stringResource(R.string.voice_proposal_meta, manifest.languages.sorted().joinToString(" "), Formatter.formatShortFileSize(context, manifest.size), manifest.host), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        if (manifest.description.isNotEmpty()) Text(manifest.description, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        Text(stringResource(R.string.voice_model_licence, manifest.licence), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        manifest.sample?.let { sample(it) }
        Button(stringResource(R.string.voice_proposal_add, Formatter.formatShortFileSize(context, manifest.size)), onAdd, variant = ButtonVariant.Primary)
        Button(stringResource(R.string.voice_proposal_dismiss), onDismiss, variant = ButtonVariant.Text)
    }
}

@Composable
private fun SpeechModelRow(
    model: SpeechModel<*>,
    locale: Locale,
    unknown: Int,
    removable: Boolean,
    onDownloaded: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val files = model.files
    val downloaded = remember(files.changes) { files.downloaded(context) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (downloaded) {
            if (!model.speaks(locale)) {
                Text(stringResource(unknown, model.label(context), AppLanguage.name(locale.language)), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
            }
            model.licence?.let { Text(it(context), tone = TextTone.Muted, size = TextSize.Small, verbatim = true) }
            onDownloaded()
            Button(model.delete(context), { files.delete(context) }, variant = ButtonVariant.Text, verbatim = true)
        } else {
            Text(model.about(context), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
            model.licence?.let { Text(it(context), tone = TextTone.Muted, size = TextSize.Small, verbatim = true) }
            if (files.downloading) {
                val fraction = (files.done.toFloat() / files.size).coerceIn(0f, 1f)
                ProgressBar(fraction)
                Text(
                    if (files.checking) stringResource(R.string.voice_parakeet_checking) else stringResource(R.string.voice_parakeet_progress, files.size(context, files.done), files.size(context, files.size)),
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                )
                Button(stringResource(R.string.voice_parakeet_cancel), { files.cancel() }, variant = ButtonVariant.Text)
            } else {
                files.error?.let { Text(stringResource(R.string.voice_parakeet_failed, it), tone = TextTone.Danger, size = TextSize.Small, verbatim = true) }
                val metered = remember { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true }
                if (metered) Text(stringResource(R.string.voice_parakeet_mobile_data), tone = TextTone.Warning, size = TextSize.Small)
                Button(stringResource(R.string.voice_parakeet_download), { files.download(context) }, variant = ButtonVariant.Primary)
                if (removable) Button(stringResource(R.string.voice_model_remove), { InstalledSpeechModels.remove(context, model.id) }, variant = ButtonVariant.Text)
            }
        }
    }
}

@Composable
private fun ReaderVoice(
    model: VoiceModel,
    picked: String?,
    onPick: (String?) -> Unit,
) {
    val resources = LocalResources.current
    fun label(speaker: Int) = model.engine.speakerName(resources, speaker)
    val current = model.speaker(picked)
    val default = stringResource(R.string.voice_default_named, label(0))
    var picking by remember { mutableStateOf(false) }
    Setting(stringResource(R.string.voice_voice)) {
        Box {
            Pick(current?.let(::label) ?: default, verbatim = true) { picking = true }
            if (picking) {
                Menu(
                    entries =
                        (listOf<Int?>(null) + (0 until model.engine.speakers)).map { option ->
                            MenuEntry.Item(
                                label = option?.let(::label) ?: default,
                                onClick = { onPick(option?.let(model::voiceName)) },
                                current = option == current,
                                verbatim = true,
                            )
                        },
                    onDismiss = { picking = false },
                    position = BelowAnchorStart,
                    markerColumn = true,
                )
            }
        }
    }
}

/** 1 is the engine's normal speed. */
private val RATES = listOf(0.8f, 1f, 1.25f, 1.5f)

@Composable
private fun Setting(
    name: String,
    value: @Composable () -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(name, tone = TextTone.Muted, size = TextSize.Small)
    value()
}

@Composable
private fun Pick(
    text: String,
    verbatim: Boolean = false,
    onClick: () -> Unit,
) = Text(
    "$text ▾",
    Modifier.clickable(onClick = onClick).padding(vertical = 6.dp),
    size = TextSize.Item,
    verbatim = verbatim,
)
private const val PROPOSALS_POLL_MS = 4_000L


@Composable
private fun AssistantRow() {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf(AssistActivity.chosen(context)) }
    LifecycleResumeEffect(Unit) {
        chosen = AssistActivity.chosen(context)
        onPauseOrDispose {}
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(stringResource(if (chosen) R.string.gestures_lock_settings else R.string.gestures_lock_allow), onClick = { AssistActivity.choose(context) })
        if (chosen) Text(stringResource(R.string.voice_assistant_on), tone = TextTone.Accent)
        else Text(stringResource(R.string.voice_assistant_off, stringResource(R.string.app_name)), tone = TextTone.Muted)
        if (context.declares(android.Manifest.permission.READ_SMS)) Text(stringResource(R.string.voice_assistant_texts), tone = TextTone.Muted)
    }
}
