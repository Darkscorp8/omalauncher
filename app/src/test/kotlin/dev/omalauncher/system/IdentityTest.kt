package dev.omalauncher.system

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityTest {
    private var saved: Set<String>? = null
    private var locked = true
    private var isUser = true
    private var asked = 0

    private fun identity(vararg guarded: Guard) =
        Identity(guarded.map { it.key }.toSet(), { saved = it }, { locked }) {
            asked++
            isUser
        }

    @Test fun nothingIsAskedUntilTheUserTurnsItOn() =
        runBlocking {
            val identity = identity()
            assertTrue(Guard.entries.all { identity.passes(it) })
            assertEquals(0, asked)
        }

    @Test fun onlyWhatIsGuardedAsksAndARefusalStops() =
        runBlocking {
            val identity = identity(Guard.AGENTS)
            isUser = false
            assertFalse(identity.passes(Guard.AGENTS))
            assertTrue(identity.passes(Guard.HIDDEN_APPS))
            assertEquals(1, asked)
        }

    @Test fun nobodyElseTurnsAGuardOff() =
        runBlocking {
            val identity = identity(Guard.AGENTS)
            isUser = false
            identity.setGuard(Guard.AGENTS, on = false)
            assertTrue(identity.guards(Guard.AGENTS))
            assertEquals(null, saved)
            isUser = true
            identity.setGuard(Guard.AGENTS, on = false)
            assertFalse(identity.guards(Guard.AGENTS))
            assertEquals(emptySet<String>(), saved)
        }

    @Test fun aPhoneWithoutAScreenLockCannotAskSoNothingIsShutAway() =
        runBlocking {
            val identity = identity(Guard.HIDDEN_APPS)
            locked = false
            assertFalse(identity.available)
            assertTrue(identity.passes(Guard.HIDDEN_APPS))
            identity.setGuard(Guard.AGENTS, on = true)
            locked = true
            assertFalse(identity.guards(Guard.AGENTS))
            assertTrue(identity.guards(Guard.HIDDEN_APPS))
            assertEquals(0, asked)
        }
}
