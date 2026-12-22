package dev.omalauncher.search

import dev.omalauncher.linux.AgentPrompt
import dev.omalauncher.linux.Proot
import dev.omalauncher.theme.StyleStore

fun newSearchTargetPrompt(): AgentPrompt = AgentPrompt(searchTargetPromptText(), workdir = "${Proot.GUEST_HOME}/${StyleStore.GUEST_DIR}")

internal fun searchTargetPromptText(styleDir: String = "~/${StyleStore.GUEST_DIR}"): String {
    val dir = "$styleDir/${SearchTargets.DIR}"
    return "I want the launcher's search to reach one more app or site: a button above the prompt bar that opens it with the text I typed. " +
        "Ask me which app or site, and whether it should search there, send the text or take it as an address. " +
        "$dir/${SearchTargets.BUILT_IN} explains every key at its top and holds the launcher's own targets: read it first, as mine may already be there. " +
        "`omalauncher apps` lists the apps on the phone with their packages, `omalauncher apps <package>` the links and text an app takes, " +
        "and `omalauncher apps '<link>'` the apps that open a link: check with it that the app takes the link you are about to write. " +
        "A link's search address is best found in the app's documentation or in the address of its site's search page. " +
        "Write it to $dir/<id>.toml as one [[${SearchTargets.KEY}]]; don't edit ${SearchTargets.BUILT_IN} or any other file, and don't install packages. " +
        "The launcher reads the file within a second and says in $styleDir/${StyleStore.ERRORS} what it left out and why: check it and fix the file. " +
        "An app that takes a link may still open without searching, which only I can see: when it's saved, tell me its name and code, and ask me to try it with a word."
}
