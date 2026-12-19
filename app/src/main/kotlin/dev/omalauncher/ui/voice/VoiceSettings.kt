package dev.omalauncher.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.content.Intent
import android.net.ConnectivityManager
import android.provider.Settings
import android.text.format.Formatter
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ScreenAgent
import dev.omalauncher.SettingsPage
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ChoicePopup
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.ScreenAccessRow
import dev.omalauncher.ui.TextSize
import dev.omalauncher.voice.InstalledSpeechModels
import dev.omalauncher.voice.ModelFiles
import dev.omalauncher.voice.Speaker
import dev.omalauncher.voice.SpeechModel
import dev.omalauncher.voice.SpeechModelProposals
import dev.omalauncher.voice.SpeechModelSearch
import dev.omalauncher.voice.SpeechModels
import dev.omalauncher.voice.SupertonicModel
import dev.omalauncher.voice.VoiceSession
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
    val supertonicOn = SupertonicModel.files.changes.let { SupertonicModel.files.used(context) }
    val bySupertonic = supertonicOn && speaker.supertonic(shown)
    val engineLanguages by produceState(emptyList<String>(), ready, returns, supertonicOn) { value = speaker.languages() }
    val languages =
        remember(engineLanguages) {
            (engineLanguages + AppLanguage.supported.map { Locale.forLanguageTag(it).language })
                .distinct()
                .sortedBy { AppLanguage.name(it).lowercase(launcher) }
        }
    val voices by key(shown) { produceState(emptyList<android.speech.tts.Voice>(), ready, returns) { value = speaker.voices(shown) } }
    val locale = speaker.locale
    val reads by key(locale) { produceState(true, ready, returns, supertonicOn) { value = speaker.reads(locale) } }

    fun sample() {
        val locale = speaker.locale
        val text = AppLanguage.stringIn(context, locale, R.string.voice_sample) ?: AppLanguage.name(locale.toLanguageTag())
        speaker.stop()
        speaker.speak(text)
    }

    fun use(
        language: String? = session.language,
        voice: String? = session.voice,
        rate: Float = session.rate,
    ) {
        session.useVoice(language, voice, rate)
        sample()
    }

    DialogFrame(onDismiss) {
        BasicText(stringResource(R.string.voice_voice), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Title))

        var pickLanguage by remember { mutableStateOf(false) }
        Setting(stringResource(R.string.voice_language)) {
            Box {
                Pick(if (language == null) stringResource(R.string.voice_language_launcher, AppLanguage.name(launcher.language)) else AppLanguage.name(language)) { pickLanguage = true }
                if (pickLanguage) {
                    ChoicePopup(
                        options = listOf<String?>(null) + languages,
                        selected = language,
                        position = BelowAnchorStart,
                        onDismiss = { pickLanguage = false },
                        onPick = { use(language = it, voice = null) },
                        label = { it?.let(AppLanguage::name) ?: resources.getString(R.string.voice_language_launcher, AppLanguage.name(launcher.language)) },
                    )
                }
            }
        }

        Recognition(runtime, speaker.locale)

        Setting(stringResource(R.string.voice_send_after)) {
            Row {
                for (ms in VoiceSession.SEND_AFTER) {
                    val label = if (ms == 0L) stringResource(R.string.voice_send_after_off) else stringResource(R.string.voice_seconds, (ms / 1000).toInt())
                    Chip(label, if (ms == session.sendAfter) Palette.accent else Palette.muted) { session.useSendAfter(ms) }
                }
            }
        }

        Setting(stringResource(R.string.voice_home_bubble)) {
            Row {
                Chip(stringResource(R.string.style_on), if (session.homeBubble) Palette.accent else Palette.muted) { session.showHomeBubble(true) }
                Chip(stringResource(R.string.style_off), if (session.homeBubble) Palette.muted else Palette.accent) { session.showHomeBubble(false) }
            }
        }

        if (ScreenAgent.declared(context)) {
            Setting(stringResource(R.string.voice_screen)) {
                ScreenAccessRow(stringResource(R.string.voice_screen_on), stringResource(R.string.voice_screen_off), stringResource(R.string.voice_screen_why))
            }
        }

        Reading(shown)

        if (bySupertonic) {
            SupertonicVoice(session.voice) { use(voice = it) }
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
                    Pick(current?.let { labels[it.name] } ?: default) { pickVoice = true }
                    if (pickVoice) {
                        ChoicePopup(
                            options = listOf<android.speech.tts.Voice?>(null) + voices,
                            selected = current,
                            position = BelowAnchorStart,
                            onDismiss = { pickVoice = false },
                            onPick = { use(voice = it?.name) },
                            label = { v -> v?.let { labels[it.name] } ?: default },
                            sublabel = { v -> v?.name.orEmpty() },
                        )
                    }
                }
            }
        }

        Setting(stringResource(R.string.voice_speed)) {
            Row {
                for (r in RATES) {
                    Chip("${r.toString().removeSuffix(".0")}×", if (r == session.rate) Palette.accent else Palette.muted) { use(rate = r) }
                }
            }
        }

        if (!reads) {
            BasicText(stringResource(R.string.voice_no_voice, AppLanguage.name(speaker.locale.language)), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
        }
        BracketAction(stringResource(R.string.voice_tts_settings), Palette.accent) {
            val settings = Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(settings) }.onFailure { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}

@Composable
private fun Recognition(
    runtime: Runtime,
    locale: Locale,
) {
    val context = LocalContext.current
    val installedVersion = InstalledSpeechModels.changes
    val models = remember(installedVersion) { SpeechModels.all(context) }
    val changes = models.map { it.files.changes }
    var selectionVersion by remember { mutableIntStateOf(0) }
    val downloaded = remember(changes, models) { models.filter { it.files.downloaded(context) } }
    val eligible = remember(downloaded, locale) { downloaded.filter { it.speaks(locale) } }
    val active = remember(changes, selectionVersion, locale, models) { SpeechModels.activeFor(context, locale, models) }
    val phone = stringResource(R.string.voice_recognition_phone)
    Setting(stringResource(R.string.voice_recognition)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (eligible.isNotEmpty()) {
                var picking by remember { mutableStateOf(false) }
                Box {
                    Pick(active?.label?.invoke(context) ?: phone) { picking = true }
                    if (picking) {
                        ChoicePopup(
                            options = listOf<SpeechModel?>(null) + eligible,
                            selected = active,
                            position = BelowAnchorStart,
                            onDismiss = { picking = false },
                            onPick = { picked ->
                                SpeechModels.setPreferred(context, locale, picked?.id ?: SpeechModels.PHONE_RECOGNIZER, models)
                                selectionVersion++
                            },
                            label = { it?.label?.invoke(context) ?: phone },
                        )
                    }
                }
            } else {
                BasicText(phone, Modifier.padding(vertical = 6.dp), style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item))
            }
            for (model in models) {
                SpeechModelRow(model = model, locale = locale, installed = model !in SpeechModels.BUILTIN)
            }
            ModelProposals(runtime, locale, models)
        }
    }
}

@Composable
private fun ModelProposals(
    runtime: Runtime,
    locale: Locale,
    models: List<SpeechModel>,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val language = AppLanguage.name(locale.language)
    var round by remember { mutableIntStateOf(0) }
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(PROPOSALS_POLL_MS)
            round++
        }
    }
    val taken = models.map { it.id }.toSet()
    val scan by produceState<SpeechModelProposals.Scan?>(null, round, taken) {
        value = withContext(Dispatchers.IO) { SpeechModelProposals.scan(SpeechModelProposals.dir(context), taken) }
    }
    val proposals = scan?.proposals.orEmpty()
    if (proposals.isNotEmpty()) {
        Note(stringResource(R.string.voice_proposals, proposals.size), Palette.muted)
        for (proposal in proposals) {
            ProposalRow(
                proposal = proposal,
                onAdd = {
                    SpeechModelProposals.accept(context, proposal)
                    round++
                },
                onDismiss = {
                    SpeechModelProposals.discard(proposal)
                    round++
                },
            )
        }
    }
    scan?.refused.orEmpty().forEach { Note(stringResource(R.string.voice_proposal_refused, it), Palette.muted) }
    if (started && proposals.isEmpty()) {
        Note(stringResource(R.string.voice_find_started), Palette.muted)
        BracketAction(stringResource(R.string.voice_find_agents), Palette.muted) { runtime.openSettings(SettingsPage.Agents) }
    }
    BracketAction(stringResource(R.string.voice_find_models, language), Palette.accent) {
        SpeechModelSearch.start(runtime, locale, language, resources.getString(R.string.voice_find_models_job, language), models.map { it.label(context) }) { started = it == SpeechModelSearch.Outcome.STARTED }
    }
}

@Composable
private fun ProposalRow(
    proposal: SpeechModelProposals.Proposal,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val manifest = proposal.manifest
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(manifest.name, style = Mono.copy(fontSize = TextSize.Item))
        Note(stringResource(R.string.voice_proposal_meta, manifest.languages.sorted().joinToString(" "), Formatter.formatShortFileSize(context, manifest.size), manifest.host), Palette.muted)
        if (manifest.description.isNotEmpty()) Note(manifest.description, Palette.muted)
        Note(stringResource(R.string.voice_model_licence, manifest.licence), Palette.muted)
        BracketAction(stringResource(R.string.voice_proposal_add, Formatter.formatShortFileSize(context, manifest.size)), Palette.accent, onClick = onAdd)
        BracketAction(stringResource(R.string.voice_proposal_dismiss), Palette.muted, onClick = onDismiss)
    }
}

@Composable
private fun SpeechModelRow(
    model: SpeechModel,
    locale: Locale,
    installed: Boolean,
) {
    val context = LocalContext.current
    val files = model.files
    val downloaded = remember(files.changes) { files.downloaded(context) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (downloaded) {
            if (!model.speaks(locale)) {
                Note(stringResource(R.string.voice_model_language, model.label(context), AppLanguage.name(locale.language)), Palette.muted)
            }
            model.licence?.let { Note(it(context), Palette.muted) }
            BracketAction(model.delete(context), Palette.muted) { files.delete(context) }
        } else {
            Note(model.about(context), Palette.muted)
            model.licence?.let { Note(it(context), Palette.muted) }
            if (files.downloading) {
                val fraction = (files.done.toFloat() / files.size).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(4.dp).clip(LauncherStyle.shape(2.dp)).background(Palette.muted.copy(alpha = 0.25f))) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Palette.accent))
                }
                Note(
                    if (files.checking) stringResource(R.string.voice_parakeet_checking) else stringResource(R.string.voice_parakeet_progress, files.size(context, files.done), files.size(context, files.size)),
                    Palette.muted,
                )
                BracketAction(stringResource(R.string.voice_parakeet_cancel), Palette.muted) { files.cancel() }
            } else {
                files.error?.let { Note(stringResource(R.string.voice_parakeet_failed, it), Palette.red) }
                val metered = remember { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true }
                if (metered) Note(stringResource(R.string.voice_parakeet_mobile_data), Palette.named("yellow") ?: Palette.accent)
                BracketAction(stringResource(R.string.voice_parakeet_download), Palette.accent) { files.download(context) }
                if (installed) BracketAction(stringResource(R.string.voice_model_remove), Palette.muted) { InstalledSpeechModels.remove(context, model.id) }
            }
        }
    }
}

@Composable
private fun Reading(language: String) {
    val context = LocalContext.current
    val model = SupertonicModel
    val size = model.files.size(context, model.files.size)
    OnDevice(
        name = stringResource(R.string.voice_reading),
        files = model.files,
        phone = stringResource(R.string.voice_reading_phone),
        own = stringResource(R.string.voice_reading_supertonic),
        about = stringResource(R.string.voice_supertonic_about, size),
        delete = stringResource(R.string.voice_supertonic_delete, size),
        unknown = if (!model.speaks(AppLanguage.short(language))) stringResource(R.string.voice_supertonic_language, AppLanguage.name(language)) else null,
    )
}

@Composable
private fun OnDevice(
    name: String,
    files: ModelFiles,
    phone: String,
    own: String,
    about: String,
    delete: String,
    unknown: String?,
) {
    val context = LocalContext.current
    val downloaded = remember(files.changes) { files.downloaded(context) }
    val on = files.on(context)
    Setting(name) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (downloaded) {
                var picking by remember { mutableStateOf(false) }
                Box {
                    Pick(if (on) own else phone) { picking = true }
                    if (picking) {
                        ChoicePopup(
                            options = listOf(true, false),
                            selected = on,
                            position = BelowAnchorStart,
                            onDismiss = { picking = false },
                            onPick = { files.setOn(context, it) },
                            label = { if (it) own else phone },
                        )
                    }
                }
                if (on && unknown != null) Note(unknown, Palette.muted)
                BracketAction(delete, Palette.muted) { files.delete(context) }
            } else {
                BasicText(phone, Modifier.padding(vertical = 6.dp), style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item))
                Note(about, Palette.muted)
                if (files.downloading) {
                    val fraction = (files.done.toFloat() / files.size).coerceIn(0f, 1f)
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(LauncherStyle.shape(2.dp)).background(Palette.muted.copy(alpha = 0.25f))) {
                        Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Palette.accent))
                    }
                    Note(
                        if (files.checking) stringResource(R.string.voice_parakeet_checking) else stringResource(R.string.voice_parakeet_progress, files.size(context, files.done), files.size(context, files.size)),
                        Palette.muted,
                    )
                    BracketAction(stringResource(R.string.voice_parakeet_cancel), Palette.muted) { files.cancel() }
                } else {
                    files.error?.let { Note(stringResource(R.string.voice_parakeet_failed, it), Palette.red) }
                    val metered = remember { context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true }
                    if (metered) Note(stringResource(R.string.voice_parakeet_mobile_data), Palette.named("yellow") ?: Palette.accent)
                    BracketAction(stringResource(R.string.voice_parakeet_download), Palette.accent) { files.download(context) }
                }
            }
        }
    }
}

@Composable
private fun SupertonicVoice(
    picked: String?,
    onPick: (String?) -> Unit,
) {
    val resources = LocalResources.current
    fun label(sid: Int) =
        if (sid < SupertonicModel.FEMALE) {
            resources.getString(R.string.voice_female, sid + 1)
        } else {
            resources.getString(R.string.voice_male, sid - SupertonicModel.FEMALE + 1)
        }
    val current = SupertonicModel.sid(picked)
    val default = stringResource(R.string.voice_default_named, label(0))
    var picking by remember { mutableStateOf(false) }
    Setting(stringResource(R.string.voice_voice)) {
        Box {
            Pick(current?.let(::label) ?: default) { picking = true }
            if (picking) {
                ChoicePopup(
                    options = listOf<Int?>(null) + (0 until SupertonicModel.VOICES),
                    selected = current,
                    position = BelowAnchorStart,
                    onDismiss = { picking = false },
                    onPick = { onPick(it?.let(SupertonicModel::voiceName)) },
                    label = { it?.let(::label) ?: default },
                )
            }
        }
    }
}

@Composable
private fun Note(
    text: String,
    color: Color,
) = BasicText(text, style = Mono.copy(color = color, fontSize = TextSize.Small))

/** 1 is the engine's normal speed. */
private val RATES = listOf(0.8f, 1f, 1.25f, 1.5f)

@Composable
private fun Setting(
    name: String,
    value: @Composable () -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    BasicText(name, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    value()
}

@Composable
private fun Pick(
    text: String,
    onClick: () -> Unit,
) = BasicText(
    "$text ▾",
    Modifier.clip(LauncherStyle.shape(8.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
    style = Mono.copy(color = Palette.foreground, fontSize = TextSize.Item),
)
private const val PROPOSALS_POLL_MS = 4_000L

