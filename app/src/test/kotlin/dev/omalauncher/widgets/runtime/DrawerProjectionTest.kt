package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.FALSE
import dev.omalauncher.widgets.lang.LauncherModules
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.ModuleResolver
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.ResolvedModule
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DrawerProjectionTest {
    @Test
    fun unchangedAppCatalogDoesNotRecomputeRowsWhenUpdateBadgeChanges() {
        val assets = File("src/main/assets").let { if (it.isDirectory) it else File("app/src/main/assets") }
        val modules = File(assets, "widget-modules").listFiles()!!.filter { it.extension == "owl" }.associate {
            val name = "launcher-stock/" + it.nameWithoutExtension
            name to ResolvedModule(name, "components/launcher-stock/${it.name}", it.readText())
        }
        val resolver = LauncherModules(ModuleResolver { modules[it.removeSuffix(".owl")] })
        val program = Compiler.compile(File(assets, "widgets/drawer.owl").readText(), "en", resolver)
        val source = program.globals.indexOfFirst { it.name == "d" }
        val rows = program.globals.indexOfFirst { it.name == "rows" }
        val errors = ArrayList<String>()
        val apps = Lst(List(1000) { i ->
            Obj(mapOf(
                "key" to Str("android:$i"),
                "name" to Str("App $i"),
                "kind" to Str("android"),
                "profile" to Str("personal"),
                "paused" to FALSE,
                "score" to Num(0.0),
            ))
        })
        fun catalog(list: Lst, updateCount: Int): Value = Obj(mapOf(
            "apps" to list,
            "work" to Null,
            "linux" to Str("ready"),
            "monochrome" to FALSE,
            "labels" to TRUE,
            "updates" to Num(updateCount.toDouble()),
        ))
        fun instance() = WidgetInstance(program, NoServices(), { errors += it }).also { it.setScreen(400.0, 800.0) }
        val previous = EvalCounts.enabled
        val inst = instance()
        try {
            EvalCounts.enabled = true
            inst.write(source, catalog(apps, 0))
            val original = inst.read(rows)
            assertTrue((original as Lst).items.isNotEmpty())
            val before = inst.evaluations
            repeat(50) {
                inst.write(source, catalog(apps, it + 1))
                assertEquals(original, inst.read(rows))
            }
            assertEquals(0L, inst.evaluations - before)

            val changedApps = Lst(apps.items.toMutableList().apply {
                val first = this[1] as Obj
                this[1] = Obj(first.fields + ("name" to Str("Renamed app")))
            })
            inst.write(source, catalog(changedApps, 50))
            val changedRows = inst.read(rows)
            assertNotEquals(original, changedRows)
            val fresh = instance()
            try {
                fresh.write(source, catalog(changedApps, 50))
                assertEquals(fresh.read(rows), changedRows)
            } finally {
                fresh.stop()()
            }
            assertTrue(errors.toString(), errors.isEmpty())
        } finally {
            inst.stop()()
            EvalCounts.enabled = previous
        }
    }
}
