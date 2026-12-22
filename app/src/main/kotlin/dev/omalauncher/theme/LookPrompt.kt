package dev.omalauncher.theme

import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.linux.Proot

fun newLookPrompt(): AgentPrompt = AgentPrompt(lookPromptText(), workdir = "${Proot.GUEST_HOME}/${StyleStore.GUEST_DIR}")

internal fun lookPromptText(
    styleDir: String = "~/${StyleStore.GUEST_DIR}",
    looksDir: String = "$styleDir/${LookPresets.DIR}",
    builtInDir: String = "$looksDir/${LookPresets.BUILT_IN_DIR}",
    defaults: String = "$styleDir/${StyleStore.DEFAULTS}",
    errors: String = "$styleDir/${StyleStore.ERRORS}",
): String =
    "I want a new look for the launcher: a preset of how its own interface is shaped (panels, buttons, chips, groups, menus, " +
        "corners, density, motion, the UI font). Ask me what look I want and how it should feel, then write it. " +
        "$defaults lists every setting with its default and range; the ones marked \"A look may set this\" are the look keys. " +
        "Read it first. The launcher's own looks are in $builtInDir (omarchy.toml, soft.toml, glass.toml, minimal.toml, " +
        "pixel.toml, metro.toml): read them as examples of what a look holds. " +
        "Write the look to $looksDir/<id>.toml, where <id> is a short name of lower-case latin letters, digits, dots and dashes. " +
        "Set only what I asked for; every other setting stays at its default. " +
        "Rules: the file sets only look keys from defaults.toml, written as section.key = value like style.toml; any other key is " +
        "ignored and reported. Colors are palette names (theme, background, foreground, accent, muted, red, green, yellow, blue, " +
        "magenta, cyan; none where a key allows it) or hex such as \"#7aa2f7\"; no other color names. " +
        "The file has a top-level name (the name I see in the look list) and description (one line about the look). " +
        "Don't touch style.toml, other looks or any other file, and don't install packages or run commands. " +
        "When it's saved, tell me the look's name and where the file is, and that it's in the look list on home's menu. " +
        "If the launcher can't read it, $errors says what was ignored and why: check it and fix the file."
