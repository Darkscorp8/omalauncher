package dev.omalauncher.widgets.runtime

import android.app.Notification
import android.app.NotificationChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDotsTest {
    private val chat = DotKey("chat", null)
    private val workChat = DotKey("chat", 10L)

    @Test fun anAppHasADotWhileOneOfItsNotificationsIsThere() {
        val t = DotTable()
        t.post("a", chat, true)
        t.post("b", chat, true)
        assertEquals(setOf(chat), t.dots())
        t.remove("a")
        assertEquals(setOf(chat), t.dots())
        t.remove("b")
        assertEquals(emptySet<DotKey>(), t.dots())
    }

    @Test fun aWorkCopyGetsItsOwnDot() {
        val t = DotTable()
        t.post("a", workChat, true)
        assertEquals(setOf(workChat), t.dots())
    }

    @Test fun aConversationDotsTheAppAndThatShortcutOnly() {
        val t = DotTable()
        t.post("a", chat.copy(shortcut = "alice"), true)
        assertEquals(setOf(chat, chat.copy(shortcut = "alice")), t.dots())
    }

    @Test fun androidTakesADotAwayAndGivesItBack() {
        val t = DotTable()
        t.post("a", chat, true)
        t.rank { false }
        assertEquals(emptySet<DotKey>(), t.dots())
        t.rank { true }
        assertEquals(setOf(chat), t.dots())
    }

    @Test fun aChannelWithoutDotsShowsNone() {
        val t = DotTable()
        t.post("a", chat, false)
        assertEquals(emptySet<DotKey>(), t.dots())
    }

    @Test fun losingAccessClearsTheDots() {
        val t = DotTable()
        t.post("a", chat, true)
        t.clear()
        assertEquals(emptySet<DotKey>(), t.dots())
    }

    @Test fun groupHeadersAndEmptyNotificationsDontCount() {
        assertFalse(countsForDot(Notification.FLAG_GROUP_SUMMARY, "c", "title", "text"))
        assertFalse(countsForDot(0, "c", null, ""))
        assertTrue(countsForDot(0, "c", "title", null))
        assertTrue(countsForDot(0, "c", null, "text"))
    }

    @Test fun onlyOldAppsOngoingNotificationsAreLeftOut() {
        assertFalse(countsForDot(Notification.FLAG_ONGOING_EVENT, NotificationChannel.DEFAULT_CHANNEL_ID, "title", null))
        assertTrue(countsForDot(0, NotificationChannel.DEFAULT_CHANNEL_ID, "title", null))
        assertTrue(countsForDot(Notification.FLAG_ONGOING_EVENT, "c", "title", null))
    }

    @Test fun unchangedMembershipReusesThePublishedSetAndOldSnapshotsStayImmutable() {
        val t = DotTable()
        t.post("a", chat, true)
        val first = t.dots()
        t.post("b", chat, true)
        assertSame(first, t.dots())
        t.rank { true }
        assertSame(first, t.dots())
        t.remove("a")
        assertSame(first, t.dots())
        t.post("b", workChat, true)
        assertEquals(setOf(workChat), t.dots())
        t.clear()
        assertEquals(emptySet<DotKey>(), t.dots())
        assertEquals(setOf(chat), first)
    }

    @Test fun replacementAndRankingPreserveOnlyCurrentOwnersAndShortcutCounts() {
        val t = DotTable()
        val alice = chat.copy(shortcut = "alice")
        val bob = chat.copy(shortcut = "bob")
        t.post("one", alice, true)
        t.post("two", alice, true)
        t.post("three", bob, true)
        t.post("one", workChat, true)
        assertEquals(setOf(chat, alice, bob, workChat), t.dots())
        t.rank { it != "two" }
        assertEquals(setOf(chat, bob, workChat), t.dots())
        t.remove("one")
        t.post("three", bob, false)
        assertEquals(emptySet<DotKey>(), t.dots())
        t.rank { true }
        assertEquals(setOf(chat, alice, bob), t.dots())
    }

    @Test fun incrementalMembershipMatchesCompleteRecomputationAcrossMixedEvents() {
        val t = DotTable()
        val expected = HashMap<String, Pair<DotKey, Boolean>>()
        val random = Random(9172)
        val owners = listOf(chat, workChat, chat.copy(shortcut = "alice"), chat.copy(shortcut = "bob"), workChat.copy(shortcut = "alice"), DotKey("other", null))
        repeat(5000) {
            val key = "n${random.nextInt(60)}"
            when (random.nextInt(12)) {
                0 -> {
                    t.clear()
                    expected.clear()
                }
                in 1..3 -> {
                    t.remove(key)
                    expected.remove(key)
                }
                in 4..5 -> {
                    val visible = expected.keys.filter { random.nextBoolean() }.toSet()
                    t.rank { it in visible }
                    expected.replaceAll { k, old -> old.first to (k in visible) }
                }
                else -> {
                    val owner = owners.random(random)
                    val shows = random.nextBoolean()
                    t.post(key, owner, shows)
                    expected[key] = owner to shows
                }
            }
            val oracle = buildSet {
                for ((owner, shows) in expected.values) if (shows) {
                    add(owner.copy(shortcut = null))
                    add(owner)
                }
            }
            assertEquals(oracle, t.dots())
        }
    }
}
