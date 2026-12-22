package dev.omalauncher.ui.home

import dev.omalauncher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TileActionsTest {
    private fun facts(
        kind: TileKind,
        spec: Boolean = false,
        temporary: Boolean = false,
        canBeTemporary: Boolean = false,
        screen: Boolean = false,
        quickView: Boolean = false,
        agent: Boolean = false,
        voice: Boolean = false,
        configurable: Boolean = false,
        look: Boolean = false,
        paused: Boolean = false,
        pair: Boolean = false,
        together: Boolean = false,
    ) = TileFacts(
        kind = kind,
        title = "clock",
        size = 6 to 2,
        file = "clock.owl",
        spec = spec,
        agent = agent,
        voice = voice,
        temporary = temporary,
        canBeTemporary = canBeTemporary,
        screen = screen,
        quickView = quickView,
        configurable = configurable,
        look = look,
        paused = paused,
        pair = pair,
        together = together,
    )

    private fun TileSheet.everything() = quick + rows + maintenance + remove

    @Test fun onlyAFolderOfTwoAppsOffersToOpenThemTogether() {
        assertTrue(TileAction.Together !in tileSheet(facts(TileKind.App)).everything())
        assertTrue(TileAction.Together in tileSheet(facts(TileKind.App, pair = true)).rows)
        assertEquals(R.string.home_folder_together, TileAction.Together.label(facts(TileKind.App, pair = true)))
        assertEquals(R.string.home_folder_apart, TileAction.Together.label(facts(TileKind.App, pair = true, together = true)))
    }

    @Test fun aWidgetOffersEveryActionItsConditionsAllow() {
        val sheet =
            tileSheet(
                facts(TileKind.Widget, spec = true, canBeTemporary = true, screen = true, quickView = true, voice = true, look = true),
            )
        assertEquals(listOf(TileAction.Edit, TileAction.EditByVoice, TileAction.Rename, TileAction.Look), sheet.quick)
        assertEquals(listOf(TileAction.Stack, TileAction.MakeTemporary, TileAction.QuickView, TileAction.Share), sheet.rows)
        assertEquals(
            listOf(TileAction.TogglePause, TileAction.Usage, TileAction.Permissions, TileAction.ColdReload),
            sheet.maintenance,
        )
        assertEquals(listOf(TileAction.Remove), sheet.remove)
    }

    @Test fun aWidgetWithoutVoiceOrAScreenOrTheTemporaryOptionLeavesThoseOut() {
        val sheet = tileSheet(facts(TileKind.Widget, spec = true, look = true))
        assertEquals(listOf(TileAction.Edit, TileAction.Rename, TileAction.Look), sheet.quick)
        assertEquals(listOf(TileAction.Stack, TileAction.Share), sheet.rows)
    }

    @Test fun aWidgetShownByTheAgentHasNoShare() {
        val sheet = tileSheet(facts(TileKind.Widget, spec = true, agent = true))
        assertTrue(TileAction.Share !in sheet.everything())
        assertTrue(TileAction.Edit in sheet.everything())
    }

    @Test fun aScreenWithoutQuickViewOpensFullScreen() {
        val sheet = tileSheet(facts(TileKind.Widget, spec = true, screen = true, quickView = false))
        assertTrue(TileAction.QuickViewFull in sheet.rows)
        assertTrue(TileAction.QuickView !in sheet.rows)
    }

    @Test fun aWidgetWithoutAScreenHasNoQuickView() {
        val sheet = tileSheet(facts(TileKind.Widget, spec = true, screen = false, quickView = true))
        assertTrue(TileAction.QuickView !in sheet.everything())
        assertTrue(TileAction.QuickViewFull !in sheet.everything())
    }

    @Test fun aTemporaryWidgetPinsAndDismissesInsteadOfMakingTemporary() {
        val sheet = tileSheet(facts(TileKind.Widget, spec = true, temporary = true, canBeTemporary = true, look = true))
        assertEquals(listOf(TileAction.Stack, TileAction.PinTemporary, TileAction.DismissTemporary, TileAction.Share), sheet.rows)
        assertTrue(TileAction.MakeTemporary !in sheet.everything())
        assertEquals(listOf(TileAction.Edit, TileAction.Rename, TileAction.Look), sheet.quick)
        assertEquals(4, sheet.maintenance.size)
        assertEquals(listOf(TileAction.Remove), sheet.remove)
    }

    @Test fun aTemporaryWidgetIsNamedAsOne() {
        assertEquals(R.string.tile_kind_temporary, facts(TileKind.Widget, temporary = true).kindLabel())
        assertEquals(R.string.tile_kind_widget, facts(TileKind.Widget).kindLabel())
    }

    @Test fun anAndroidWidgetOffersOnlyStackConfigureLookAndRemove() {
        val sheet = tileSheet(facts(TileKind.AndroidWidget, configurable = true, look = true))
        assertEquals(listOf(TileAction.Look), sheet.quick)
        assertEquals(listOf(TileAction.Stack, TileAction.Configure), sheet.rows)
        assertEquals(emptyList<TileAction>(), sheet.maintenance)
        assertEquals(listOf(TileAction.Remove), sheet.remove)
    }

    @Test fun anAndroidWidgetThatCannotBeConfiguredHasNoConfigure() {
        val sheet = tileSheet(facts(TileKind.AndroidWidget))
        assertEquals(listOf(TileAction.Stack), sheet.rows)
        assertEquals(listOf(TileAction.Stack, TileAction.Remove), sheet.everything())
    }

    @Test fun aStackOffersLookAndRemove() {
        val sheet = tileSheet(facts(TileKind.Stack, look = true))
        assertEquals(listOf(TileAction.Look), sheet.quick)
        assertEquals(emptyList<TileAction>(), sheet.rows)
        assertEquals(listOf(TileAction.Look, TileAction.Remove), sheet.everything())
        assertEquals(emptyList<TileAction>(), sheet.maintenance)
    }

    @Test fun anAppWithAWidgetSpecOffersWidgetActionsButNoStack() {
        val sheet = tileSheet(facts(TileKind.App, spec = true, voice = true, screen = true, quickView = true))
        assertEquals(listOf(TileAction.Edit, TileAction.EditByVoice, TileAction.Rename), sheet.quick)
        assertEquals(listOf(TileAction.QuickView, TileAction.Share), sheet.rows)
        assertEquals(4, sheet.maintenance.size)
        assertTrue(TileAction.Stack !in sheet.everything())
        assertTrue(TileAction.Look !in sheet.everything())
    }

    @Test fun aPlainAppOffersOnlyRemove() {
        val sheet = tileSheet(facts(TileKind.App, canBeTemporary = true, screen = true, quickView = true, voice = true, agent = true))
        assertEquals(listOf(TileAction.Remove), sheet.everything())
    }

    @Test fun removeIsAlwaysTheLastActionAndTheOnlyOneApart() {
        for (kind in TileKind.entries) {
            for (spec in listOf(false, true)) {
                val sheet = tileSheet(facts(kind, spec = spec, look = true, configurable = true, screen = true, quickView = true))
                assertEquals(listOf(TileAction.Remove), sheet.remove)
                assertEquals(TileAction.Remove, sheet.everything().last())
            }
        }
    }

    @Test fun theMaintenanceGroupHoldsTheFourRefreshAndReloadActionsOnlyWhenThereIsASpec() {
        val withSpec = tileSheet(facts(TileKind.Widget, spec = true))
        assertEquals(4, withSpec.maintenance.size)
        assertEquals(0, tileSheet(facts(TileKind.Widget, spec = false)).maintenance.size)
        assertEquals(0, tileSheet(facts(TileKind.Stack)).maintenance.size)
    }

    @Test fun thePauseActionReadsResumeWhenTheRefreshesArePaused() {
        assertEquals(R.string.home_widget_pause, TileAction.TogglePause.label(facts(TileKind.Widget)))
        assertEquals(R.string.home_widget_resume, TileAction.TogglePause.label(facts(TileKind.Widget, paused = true)))
    }

    @Test fun everyActionOfEveryKindIsOfferedAtMostOnce() {
        val sheet = tileSheet(facts(TileKind.Widget, spec = true, canBeTemporary = true, screen = true, quickView = true, voice = true, look = true))
        assertEquals(sheet.everything().size, sheet.everything().toSet().size)
    }
}
