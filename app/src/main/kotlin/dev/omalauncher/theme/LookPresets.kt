package dev.omalauncher.theme

import android.content.Context
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.system.assetText
import java.io.File

class LookSource(
    val where: String,
    val text: String,
)

class LookPreset(
    val style: Style,
    val problems: List<String>,
)

object LookPresets {
    const val DIR = "looks"
    const val BUILT_IN_DIR = "builtin"
    const val THEME_FILE = "omalauncher-look.toml"
    const val THEME = "theme"
    const val OMARCHY = "omarchy"

    private const val PROBLEM_PREFIX = "looks"
    private const val NAME_KEY = "name"
    private const val DESCRIPTION_KEY = "description"
    private val NAME = Regex("^[a-z0-9][a-z0-9._-]*$")
    private val KEYS = Style.LOOK.associateBy { it.key }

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
