package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageLangTest {
    @Test
    fun storageSourcesAndActionsCompileAtMix1() {
        val src =
            """
            widget "StorageTest" {
                meta { owl: 32; mix: 1 }
                size: 2x2
                state last = null
                source note = storage("note") status
                source cached = storage("tmp", "cache") json
                source keys = storageList("items/", "durable")
                source quota = storageQuota()
                onTap: {
                    last = storage("put", "note", { text: "hello" })
                    storage("putCache", "tmp", { ok: true }, 0)
                    storage("deleteCache", "tmp")
                }
                Text { text: "${'$'}{note.status}" }
            }
            """.trimIndent()
        val program = Compiler.compile(src, "en")
        assertEquals(1, program.mix)
        assertTrue(program.commands.any { it.contains("private widget storage") })
    }

    @Test
    fun storageRequiresMix1() {
        val src =
            """
            widget "OldStorage" {
                meta { owl: 30 }
                size: 2x2
                source note = storage("note")
                Text { text: "${'$'}{note}" }
            }
            """.trimIndent()
        val err = runCatching { Compiler.compile(src, "en") }.exceptionOrNull()
        assertTrue(err is CompileError)
    }

    @Test
    fun storageIsRejectedInsideAtomicAndComponents() {
        val inAtomic =
            """
            widget "AtomicStorage" {
                meta { owl: 32; mix: 1 }
                size: 2x2
                state x = 0
                onTap: atomic {
                    x = 1
                    storage("put", "k", "v")
                }
                Text { text: "${'$'}{x}" }
            }
            """.trimIndent()
        assertTrue(runCatching { Compiler.compile(inAtomic, "en") }.exceptionOrNull() is CompileError)

        val modSrc =
            """
            meta { owl: 32; mix: 1 }
            export component Saver() {
                Text {
                    text: "save"
                    onTap: storage("put", "k", "v")
                }
            }
            """.trimIndent()
        val hostSrc =
            """
            widget "Host" {
                meta { owl: 32; mix: 1 }
                size: 2x2
                import Saver from "saver"
                Saver()
            }
            """.trimIndent()
        val resolver = ModuleResolver { name -> if (name == "saver") ResolvedModule("saver", "components/saver.owl", modSrc) else null }
        assertTrue(runCatching { Compiler.compile(hostSrc, "en", resolver) }.exceptionOrNull() is CompileError)
    }

    @Test
    fun storageActionRejectsUnknownOpOrBadArity() {
        val badOp =
            """
            widget "BadOp" {
                meta { owl: 32; mix: 1 }
                size: 2x2
                onTap: storage("truncate", "k")
                Text { text: "hi" }
            }
            """.trimIndent()
        assertTrue(runCatching { Compiler.compile(badOp, "en") }.exceptionOrNull() is CompileError)

        val badArity =
            """
            widget "BadArity" {
                meta { owl: 32; mix: 1 }
                size: 2x2
                onTap: storage("put", "k")
                Text { text: "hi" }
            }
            """.trimIndent()
        assertTrue(runCatching { Compiler.compile(badArity, "en") }.exceptionOrNull() is CompileError)
    }
}
