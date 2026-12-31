package dev.omalauncher.widgets

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class DrawerRowsSnapshotTest {
    private data class App(val key:String,val work:Boolean,val label:String)
    private data class Fields(val app:App,val icon:Int?,val dot:Boolean,val score:Int)

    @Test fun actualComposeFlowKeepsCatalogIdentityOnIconDotUsageInvalidations() = runBlocking {
        val apps=mutableStateListOf<App>().apply { addAll(List(400){App("app$it",it%15==0,"App $it")}) }
        val hidden=mutableStateOf(emptySet<String>())
        val icons=mutableStateMapOf<String,Int>()
        val dots=mutableStateMapOf<String,Boolean>()
        val usage=mutableStateMapOf<String,Int>()
        val shown=derivedStateOf { apps.filter { it.key !in hidden.value } }
        var catalogReads=0
        val drawerHits=derivedStateOf {
            catalogReads++
            shown.value.filter { !it.work } + shown.value.filter { it.work }
        }
        val cache=DrawerRows<Fields,Fields>()
        val refs=ArrayList<List<App>>()
        val values=ArrayList<List<Fields>>()
        val collect=launch(start=CoroutineStart.UNDISPATCHED) {
            snapshotFlow {
                val hits=drawerHits.value
                refs += hits
                cache.render(hits,App::key,{ Fields(it,icons[it.key],dots[it.key]==true,usage[it.key]?:0) }){it}
            }.collect { values += it }
        }
        try {
            assertEquals(1,values.size)
            val ref=refs.single()
            repeat(12){ n ->
                Snapshot.withMutableSnapshot {
                    when(n%3){0->icons["app${n}"]=n;1->dots["app${n}"]=true;2->usage["app${n}"]=n}
                }
                repeat(4){yield()}
                assertEquals(n+2,values.size)
                assertSame(ref,refs.last())
                assertEquals(n+2,refs.size)
            }
            assertEquals(1,catalogReads)
            assertEquals(400,values.last().size)
            Snapshot.withMutableSnapshot { hidden.value=setOf("app1") }
            repeat(4){yield()}
            assertEquals(14,values.size)
            assertNotSame(ref,refs.last())
            assertEquals(399,values.last().size)
            assertTrue(values.last().none{it.app.key=="app1"})
            assertTrue(catalogReads>=2)
        } finally { collect.cancel() }
    }
}
