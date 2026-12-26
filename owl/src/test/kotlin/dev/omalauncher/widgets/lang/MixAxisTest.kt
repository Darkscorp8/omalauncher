package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixAxisTest {
    private fun error(src: String): String = (runCatching { Compiler.compile(src) }.exceptionOrNull() as? CompileError)?.message.orEmpty()

    private val calc = "Text { text: calc(\"1+1\") }"

    @Test
    fun aFeatureOfTheMixAxisNeedsMixNotOwl() {
        val msg = error("widget {\n meta { owl: ${Compiler.LEVEL} }\n $calc\n}")
        assertTrue(msg, msg.contains("calc needs mix 1: add meta { mix: 1 }"))
    }

    @Test
    fun declaringMixUnlocksTheFeatureAndIsRecordedOnTheProgram() {
        val p = Compiler.compile("widget {\n meta { owl: ${Compiler.LEVEL}; mix: 1 }\n $calc\n}")
        assertEquals(1, p.mix)
        assertEquals(Compiler.LEVEL, p.level)
    }

    @Test
    fun aWidgetWithoutMixIsMixZero() {
        assertEquals(0, Compiler.compile("widget {\n Text { text: \"hi\" }\n}").mix)
    }

    @Test
    fun aMixTheLauncherDoesNotKnowIsRefusedWithAnUpdateHint() {
        val next = Compiler.MIX_LEVEL + 1
        val msg = error("widget {\n meta { mix: $next }\n Text { text: \"hi\" }\n}")
        assertTrue(msg, msg.contains("this widget needs mix $next; the launcher supports up to ${Compiler.MIX_LEVEL}"))
    }

    @Test
    fun anUpstreamFeatureStillNeedsOnlyItsOwlLevelAndNoMix() {
        val src = "widget {\n meta { owl: ${Compiler.LEVEL} }\n Text { text: \"hi\"; onTap: launcher(\"lock\") }\n}"
        assertEquals(0, Compiler.compile(src).mix)
    }

    @Test
    fun aTilesOwnColorsNeedMix2() {
        val box = "Box { background: alpha(tileBackground, tileOpacity); border: borderWidth; borderColor: tileBorder }"
        val msg = error("widget {\n meta { owl: ${Compiler.LEVEL}; mix: 1 }\n $box\n}")
        assertTrue(msg, msg.contains("tileBackground needs mix 2"))
        assertEquals(2, Compiler.compile("widget {\n meta { owl: ${Compiler.LEVEL}; mix: 2 }\n $box\n}").mix)
    }

    @Test
    fun theLaunchersOwnLookNeedsMix3() {
        val name = "Text { text: buttonStyle }"
        val msg = error("widget {\n meta { mix: 2 }\n $name\n}")
        assertTrue(msg, msg.contains("buttonStyle needs mix 3: add meta { mix: 3 }"))
        assertEquals(3, Compiler.compile("widget {\n meta { mix: 3 }\n $name\n}").mix)
    }

    @Test
    fun aChipAndAButtonVariantNeedMix3() {
        val chip = error("widget {\n meta { owl: ${Compiler.LEVEL} }\n Chip { text: \"a\" }\n}")
        assertTrue(chip, chip.contains("Chip needs mix 3: add meta { mix: 3 }"))
        val variant = error("widget {\n meta { mix: 2 }\n Button { text: \"a\"; variant: outline }\n}")
        assertTrue(variant, variant.contains("Button.variant needs mix 3: add meta { mix: 3 }"))
        assertEquals(3, Compiler.compile("widget {\n meta { mix: 3 }\n Chip { text: \"a\"; variant: tonal }\n}").mix)
    }

    @Test
    fun aGridThatCountsItsColumnsNeedsMix5() {
        val grid = "Grid { cell: 90; Text { text: \"a\" } }"
        val old = error("widget {\n meta { mix: 4 }\n $grid\n}")
        assertTrue(old, old.contains("Grid.cell needs mix 5: add meta { mix: 5 }"))
        assertEquals(5, Compiler.compile("widget {\n meta { mix: 5 }\n $grid\n}").mix)
    }

    @Test
    fun aProgramReportsTheLevelsOnBothAxesItNeeds() {
        val p = Compiler.compile("widget {\n meta { owl: ${Compiler.LEVEL}; mix: 3 }\n Text { text: buttonStyle }\n}")
        assertEquals(LevelNeeds(owl = 1, mix = 3), p.needs)
        assertEquals(LevelNeeds(owl = 1, mix = 0), Compiler.compile("widget {\n Text { text: \"hi\" }\n}").needs)
    }

    @Test
    fun everyLookNameIsOnMix3() {
        assertEquals(LOOK.associateWith { 3 }, LOOK.associateWith { SINCE_MIX[it] })
    }

    @Test
    fun noFeatureIsOnBothAxes() {
        assertTrue(SINCE.keys.intersect(SINCE_MIX.keys).toString(), SINCE.keys.intersect(SINCE_MIX.keys).isEmpty())
        assertTrue(SINCE_MIX.values.all { it in 1..Compiler.MIX_LEVEL })
        assertTrue(SINCE.values.all { it <= Compiler.LEVEL })
    }

    @Test
    fun theCompatibilityCheckNamesTheAxisToDeclare() {
        val src = "widget {\n meta { owl: ${Compiler.LEVEL} }\n $calc\n}".toByteArray()
        val entry = CompatibilityChecker.check(listOf(CompatibilityTarget("w.owl", src))).entries.single()
        assertEquals(CompatibilityStatus.UNSUPPORTED_LEVEL, entry.status)
        assertTrue(entry.repair.orEmpty(), entry.repair.orEmpty().contains("meta { mix: 1 }"))
        assertFalse(entry.repair.orEmpty().contains("owl:"))
    }

    @Test
    fun aFeedTakesAnyNameAndNeedsMixSix() {
        val feed = "source t = feed(\"home/temperature\")\n Text { text: t ?? \"no data\" }"
        val old = error("widget {\n meta { mix: 5 }\n $feed\n}")
        assertTrue(old, old.contains("feed needs mix 6: add meta { mix: 6 }"))
        assertEquals(6, Compiler.compile("widget {\n meta { mix: 6 }\n $feed\n}").mix)
        val timed = error("widget {\n meta { mix: 6 }\n source t = feed(\"a\") every 5s\n Text { text: \"\" }\n}")
        assertTrue(timed, timed.contains("takes no every or timeout"))
    }

    @Test
    fun theCompilerIdentityNamesBothAxes() {
        assertTrue(Compiler.IDENTITY, Compiler.IDENTITY.contains("mix ${Compiler.MIX_LEVEL}"))
    }
}
