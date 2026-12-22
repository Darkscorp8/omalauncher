package dev.omalauncher.theme

import android.content.Context
import android.os.FileObserver
import androidx.annotation.StringRes
import dev.omalauncher.R
import dev.omalauncher.storage.DirectoryWatcher
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.storage.changes
import dev.omalauncher.system.assetText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.io.File

class LookSource(
    val where: String,
    val text: String,
)

class LookPreset(
    val style: Style,
    val problems: List<String>,
)

enum class LookFrom(
    @StringRes val label: Int,
) {
    THEME(R.string.style_look_source_theme),
    BUILT_IN(R.string.style_look_source_builtin),
    USER(R.string.style_look_source_user),
}

class LookChoice(
    val choice: String,
    val name: String,
    val from: LookFrom,
)

object LookPresets {
    const val DIR = "looks"
    const val BUILT_IN_DIR = "builtin"
    const val THEME_FILE = "omalauncher-look.toml"
    const val THEME = "theme"
    const val OMARCHY = "omarchy"
    const val SHARE_SUFFIX = ".omalook.toml"
    private const val SHARE_FALLBACK = "look"

    private const val PROBLEM_PREFIX = "looks"
    private const val NAME_KEY = "name"
    private const val DESCRIPTION_KEY = "description"
    private val NAME = Regex("^[a-z0-9][a-z0-9._-]*$")
    private val KEYS = Style.LOOK.associateBy { it.key }
    private const val LIST_CHANGES =
        FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE or FileObserver.CREATE

    fun isProblem(problem: String) = problem.startsWith(PROBLEM_PREFIX)

    fun load(
        context: Context,
        choice: String,
        theme: String,
    ): LookPreset =
        resolve(
            choice,
            theme,
            user = { name -> userFile(context, name)?.let { file -> read("$DIR/$name.toml", file) } },
            builtIn = { name -> runCatching { context.assetText("$DIR/$name.toml") }.getOrNull()?.let { LookSource("$DIR/$name.toml", it) } },
            themed = { name -> themeFile(context, name)?.let { file -> read("$DIR/$name/$THEME_FILE", file) } },
        )

    suspend fun list(
        context: Context,
        theme: String,
    ): List<LookChoice> =
        withContext(Dispatchers.IO) {
            listed(
                user = userFiles(context),
                builtIn = builtInFiles(context),
                themed = themeFile(context, theme)?.let { file -> runCatching { file.readText() }.getOrNull() },
                theme = theme,
            )
        }

    fun listing(
        context: Context,
        theme: String,
    ): Flow<List<LookChoice>> = userLookChanges(context).map { list(context, theme) }

    fun checking(context: Context): Flow<List<String>> =
        userLookChanges(context).map {
            withContext(Dispatchers.IO) {
                val files = File(LauncherData.styleDir(context), DIR).listFiles().orEmpty().filter { it.isFile && it.extension == "toml" && !it.name.startsWith(".") }
                check(files.sortedBy { it.name }.mapNotNull { file -> runCatching { file.readText() }.getOrNull()?.let { file.nameWithoutExtension to it } })
            }
        }

    fun check(files: List<Pair<String, String>>): List<String> =
        files.flatMap { (name, text) ->
            if (!NAME.matches(name)) return@flatMap listOf("$DIR/$name.toml: a look's file name takes lower case letters, digits, dots and dashes; it isn't in the list")
            resolve(name, name, user = { LookSource("$DIR/$name.toml", text) }, builtIn = { null }, themed = { null }).problems
        }

    private fun userLookChanges(context: Context): Flow<Unit> =
        DirectoryWatcher.shared
            .changes(File(LauncherData.styleDir(context), DIR), LIST_CHANGES)
            .onStart { emit(Unit) }
            .conflate()

    fun listed(
        user: List<Pair<String, String>>,
        builtIn: List<Pair<String, String>>,
        themed: String?,
        theme: String,
    ): List<LookChoice> {
        val userNames = user.mapTo(HashSet()) { it.first }
        return listOfNotNull(themed?.let { LookChoice(THEME, nameOf(it, theme), LookFrom.THEME) }) +
            builtIn.filter { it.first !in userNames }.map { (file, text) -> LookChoice(file, nameOf(text, file), LookFrom.BUILT_IN) } +
            user.map { (file, text) -> LookChoice(file, nameOf(text, file), LookFrom.USER) }
    }

    fun selectedChoice(
        choice: String,
        listed: List<LookChoice>,
    ): String = if (listed.any { it.choice == choice }) choice else OMARCHY

    private fun nameOf(
        text: String,
        fallback: String,
    ): String = runCatching { Toml.parse(text)[NAME_KEY] as? String }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback

    private fun userFiles(context: Context): List<Pair<String, String>> =
        File(LauncherData.styleDir(context), DIR)
            .listFiles().orEmpty()
            .filter { it.isFile && it.extension == "toml" && NAME.matches(it.nameWithoutExtension) }
            .sortedBy { it.name }
            .mapNotNull { file -> runCatching { file.readText() }.getOrNull()?.let { file.nameWithoutExtension to it } }

    private fun builtInFiles(context: Context): List<Pair<String, String>> =
        builtInLooks(context.assets.list(DIR).orEmpty().toList()) { name -> runCatching { context.assetText("$DIR/$name") }.getOrNull() }

    fun builtInLooks(
        fileNames: List<String>,
        read: (fileName: String) -> String?,
    ): List<Pair<String, String>> =
        fileNames
            .filter { it.endsWith(".toml") }
            .sorted()
            .mapNotNull { name -> read(name)?.let { name.removeSuffix(".toml") to it } }

    fun watchedFile(
        context: Context,
        choice: String,
        theme: String,
    ): File? =
        when {
            choice == THEME -> themeFile(context, theme) ?: ThemeStore.themeDirs(context).dirsOf(theme).lastOrNull()?.let { File(it, THEME_FILE) }
            NAME.matches(choice) -> userFile(context, choice) ?: File(LauncherData.styleDir(context), "$DIR/$choice.toml")
            else -> null
        }

    private fun userFile(
        context: Context,
        name: String,
    ): File? = File(LauncherData.styleDir(context), "$DIR/$name.toml").takeIf { it.isFile }

    private fun themeFile(
        context: Context,
        theme: String,
    ): File? = ThemeStore.themeDirs(context).dirsOf(theme).asReversed().map { File(it, THEME_FILE) }.firstOrNull { it.isFile }

    private fun read(
        where: String,
        file: File,
    ): LookSource? = runCatching { file.readText() }.getOrNull()?.let { LookSource(where, it) }

    fun resolve(
        choice: String,
        theme: String,
        user: (String) -> LookSource?,
        builtIn: (String) -> LookSource?,
        themed: (String) -> LookSource?,
    ): LookPreset {
        val problems = ArrayList<String>()
        val source =
            when {
                choice == THEME -> themed(theme) ?: builtIn(OMARCHY)
                !NAME.matches(choice) -> {
                    problems += "$PROBLEM_PREFIX: \"$choice\" isn't a look's name (lower case letters, digits, dots and dashes); using \"$OMARCHY\""
                    builtIn(OMARCHY)
                }
                else ->
                    user(choice) ?: builtIn(choice) ?: run {
                        problems += "$PROBLEM_PREFIX: no look named \"$choice\" in $DIR/ or $DIR/$BUILT_IN_DIR/; using \"$OMARCHY\""
                        builtIn(OMARCHY)
                    }
            }
        val found = source ?: return LookPreset(Style(), problems)
        val table =
            try {
                Toml.parse(found.text)
            } catch (e: Toml.Error) {
                problems += "${found.where}: ${e.message}; nothing in it was applied"
                return LookPreset(Style(), problems)
            }
        return LookPreset(decode(table, found.where, problems), problems)
    }

    fun fileName(typed: String): String? {
        val name = typed.trim().lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-', '.', '_')
        return name.takeIf { it.isNotEmpty() && it != THEME && NAME.matches(it) }
    }

    fun shareFileName(name: String): String = (fileName(name) ?: SHARE_FALLBACK) + SHARE_SUFFIX

    fun encode(
        name: String,
        description: String,
        style: Style,
        onlySet: Boolean = false,
    ): String {
        val table = LinkedHashMap<String, Any>()
        table[NAME_KEY] = name
        table[DESCRIPTION_KEY] = description
        for (setting in Style.LOOK) if (!onlySet || style.has(setting)) style[setting]?.let { table[setting.key] = it }
        return Toml.write(table)
    }

    fun decode(
        table: Map<String, Any>,
        where: String,
        problems: MutableList<String>,
    ): Style {
        val values = HashMap<String, Any?>()
        for ((key, value) in table) {
            if (key == NAME_KEY || key == DESCRIPTION_KEY) continue
            val setting = KEYS[key]
            if (setting == null) {
                problems += "$where: $key isn't a look key; see defaults.toml"
                continue
            }
            try {
                values[key] = setting.decode(value)
            } catch (e: IllegalArgumentException) {
                problems += "$where: $key ${e.message}; not applied"
            }
        }
        return Style(values)
    }
}
