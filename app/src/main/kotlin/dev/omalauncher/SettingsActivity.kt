package dev.omalauncher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.ui.settings.SettingsPages

class SettingsActivity : LauncherActivity() {
    private val stack = mutableStateListOf<SettingsPage>()

    private var homePage by mutableIntStateOf(1)

    private var pageArgs by mutableStateOf<Map<String, String>>(emptyMap())

    override fun create(savedInstanceState: Bundle?) {
        // Android brings this back on its own after it ended the process.
        runtime.start()
        // Android ends the process when a permission is turned off on its page: back from it, the same screens show.
        val saved = savedInstanceState?.getStringArrayList(STATE_STACK)?.mapNotNull { name -> SettingsPage.entries.firstOrNull { it.name == name } }
        if (saved.isNullOrEmpty()) {
            open(intent)
        } else {
            homePage = savedInstanceState.getInt(EXTRA_HOME_PAGE, homePage)
            pageArgs = savedInstanceState.getBundle(STATE_ARGS).toArgs()
            stack += saved
        }
        setInstantContent {
            SettingsPages(runtime, stack, homePage, pageArgs, onClose = ::closeInstantly)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_STACK, ArrayList(stack.map { it.name }))
        outState.putInt(EXTRA_HOME_PAGE, homePage)
        outState.putBundle(STATE_ARGS, pageArgs.toBundle())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent) {
        homePage = intent.getIntExtra(EXTRA_HOME_PAGE, homePage)
        val page = intent.getStringExtra(EXTRA_PAGE)?.let { name -> SettingsPage.entries.firstOrNull { it.name == name } } ?: SettingsPage.Settings
        if (page == SettingsPage.Settings && stack.firstOrNull() == SettingsPage.Settings) return
        stack.clear()
        stack += page
        pageArgs = intent.getBundleExtra(EXTRA_ARGS).toArgs()
    }

    companion object {
        private const val EXTRA_PAGE = "page"
        private const val EXTRA_HOME_PAGE = "home_page"
        private const val EXTRA_ARGS = "args"
        private const val STATE_STACK = "stack"
        private const val STATE_ARGS = "page_args"

        fun intent(
            context: Context,
            page: SettingsPage,
            homePage: Int?,
            args: Map<String, String> = emptyMap(),
        ): Intent =
            Intent(context, SettingsActivity::class.java)
                .putExtra(EXTRA_PAGE, page.name)
                .putExtra(EXTRA_ARGS, args.toBundle())
                .apply { if (homePage != null) putExtra(EXTRA_HOME_PAGE, homePage) }

        private fun Map<String, String>.toBundle(): Bundle = Bundle().also { bundle -> forEach { (key, value) -> bundle.putString(key, value) } }

        private fun Bundle?.toArgs(): Map<String, String> {
            val bundle = this ?: return emptyMap()
            return bundle.keySet().associateWith { bundle.getString(it).orEmpty() }
        }
    }
}

object SettingsArg {
    const val JOB = "job"
    const val RUN = "run"
    const val NODE = "node"
    const val AGENTS_SECTION = "agents-section"
}

enum class SettingsPage {
    Settings,
    Style,
    StyleLook,
    StyleLookEditor,
    StyleHome,
    StyleTiles,
    StyleIcons,
    StyleText,
    StyleAnimation,
    StyleSearch,
    StyleTerminal,
    StyleBars,

    Pages,

    Workspaces,

    Themes,
    Agents,
    Store,

    FaceStore,

    AppStore,
    Packages,

    Icons,

    Linux,
    Licenses,
    Gestures,

    Permissions,

    Backup,

    Computers,

    Bridge,

    HallOfFame,

    PanelStore,

    Diagnostics,

    Activity,

    Run,

    Task,

    Traffic,

    Processes,

    Crashes,

    Privacy,

    WallpaperStore,
}
