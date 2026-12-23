package dev.omalauncher.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ScreenAgent
import dev.omalauncher.SettingsPage
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.ui.BelowAnchorStart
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

    DialogWindow(onDismiss) {
        Text(stringResource(R.string.voice_voice), tone = TextTone.Accent, size = TextSize.Title)

        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            var pickLanguage by remember { mutableStateOf(false) }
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

            Recognition(runtime, speaker.locale)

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
                    Pick(active?.label?.invoke(context) ?: phone, verbatim = true) { picking = true }
                    if (picking) {
                        Menu(
                            entries =
                                (listOf<SpeechModel?>(null) + eligible).map { option ->
                                    MenuEntry.Item(
                                        label = option?.label?.invoke(context) ?: phone,
                                        onClick = {
                                            SpeechModels.setPreferred(context, locale, option?.id ?: SpeechModels.PHONE_RECOGNIZER, models)
                                            selectionVersion++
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
        Text(stringResource(R.string.voice_proposals, proposals.size), tone = TextTone.Muted, size = TextSize.Small)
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
    scan?.refused.orEmpty().forEach { Text(stringResource(R.string.voice_proposal_refused, it), tone = TextTone.Muted, size = TextSize.Small, verbatim = true) }
    if (started && proposals.isEmpty()) {
        Text(stringResource(R.string.voice_find_started), tone = TextTone.Muted, size = TextSize.Small)
        Button(stringResource(R.string.voice_find_agents), { runtime.openSettings(SettingsPage.Agents) }, variant = ButtonVariant.Text)
    }
    Button(stringResource(R.string.voice_find_models, language), onClick = {
        SpeechModelSearch.start(runtime, locale, language, resources.getString(R.string.voice_find_models_job, language), models.map { it.label(context) }) { started = it == SpeechModelSearch.Outcome.STARTED }
    }, variant = ButtonVariant.Primary, verbatim = true)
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
        Text(manifest.name, size = TextSize.Item, verbatim = true)
        Text(stringResource(R.string.voice_proposal_meta, manifest.languages.sorted().joinToString(" "), Formatter.formatShortFileSize(context, manifest.size), manifest.host), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        if (manifest.description.isNotEmpty()) Text(manifest.description, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        Text(stringResource(R.string.voice_model_licence, manifest.licence), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        Button(stringResource(R.string.voice_proposal_add, Formatter.formatShortFileSize(context, manifest.size)), onAdd, variant = ButtonVariant.Primary)
        Button(stringResource(R.string.voice_proposal_dismiss), onDismiss, variant = ButtonVariant.Text)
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
                Text(stringResource(R.string.voice_model_language, model.label(context), AppLanguage.name(locale.language)), tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
            }
            model.licence?.let { Text(it(context), tone = TextTone.Muted, size = TextSize.Small, verbatim = true) }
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
                if (installed) Button(stringResource(R.string.voice_model_remove), { InstalledSpeechModels.remove(context, model.id) }, variant = ButtonVariant.Text)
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
                        Menu(
                            entries =
                                listOf(true, false).map { option ->
                                    MenuEntry.Item(
                                        label = if (option) own else phone,
                                        onClick = { files.setOn(context, option) },
                                        current = option == on,
                                    )
                                },
                            onDismiss = { picking = false },
                            position = BelowAnchorStart,
                            markerColumn = true,
                        )
                    }
                }
                if (on && unknown != null) Text(unknown, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                Button(delete, { files.delete(context) }, variant = ButtonVariant.Text)
            } else {
                Text(phone, Modifier.padding(vertical = 6.dp), tone = TextTone.Foreground, size = TextSize.Item)
                Text(about, tone = TextTone.Muted, size = TextSize.Small)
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
                Menu(
                    entries =
                        (listOf<Int?>(null) + (0 until SupertonicModel.VOICES)).map { option ->
                            MenuEntry.Item(
                                label = option?.let(::label) ?: default,
                                onClick = { onPick(option?.let(SupertonicModel::voiceName)) },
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

