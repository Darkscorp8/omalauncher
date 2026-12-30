package dev.omalauncher.system

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactsPeopleTest {
    private fun oldKey(number: String): String = number.filter(Char::isDigit).takeLast(8)

    private fun row(name: String, starred: Boolean, vararg numbers: String): ContactNumbers {
        val map = LinkedHashMap<String, String>()
        numbers.forEach { map.putIfAbsent(oldKey(it), it) }
        return ContactNumbers(name, starred, map)
    }

    private fun oldPeople(byId: Map<Long, ContactNumbers>): List<ContactPerson> =
        byId.map { (id, row) -> ContactPerson(id, row.name, row.numbers.values.toList(), row.starred) }
            .filter { it.name.isNotBlank() }
            .groupBy { it.name.lowercase() to it.numbers.map(::oldKey).toSet() }
            .map { (_, same) -> same.firstOrNull { it.starred } ?: same.first() }
            .sortedBy { !it.name.first().isLetter() }
            .take(Contacts.MAX_CONTACTS)

    @Test fun numberKeysExactlyMatchTailOfUnicodeDigits() {
        val rng = Random(117)
        val alphabet = " ٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹１２３４５６７８９０-+()#*abc0123456789\uD800\uDC00\u2003\n"
        for (number in listOf("", "12345678", "0123456789", "+1 (234) 567 8901", "abc", "\uD835\uDFD8") +
            List(10_000) { buildString { repeat(rng.nextInt(160)) { append(alphabet[rng.nextInt(alphabet.length)]) } } }) {
            assertEquals(oldKey(number), Contacts.numberKey(number))
        }
        for (c in Char.MIN_VALUE..Char.MAX_VALUE) assertEquals(oldKey("121-${c}-.٣٥６７-9"), Contacts.numberKey("121-${c}-.٣٥６７-9"))
    }

    @Test fun earliestStarredRepresentativeKeepsOriginalGroupOrderAndRawNumberOrder() {
        val rows = linkedMapOf(
            1L to row("#other", false, "440000001"),
            2L to row("Alice", false, "112345678", "42"),
            3L to row("Bob", false, "777"),
            4L to row("ALICE", true, "42", "9912345678"),
            5L to row("alice", true, "9912345678", "42"),
            6L to row(" ", true, "12"),
            7L to row("İ", false, "55"),
            8L to row("i\u0307", true, "55"),
            9L to row(" Alice", false, "112345678", "42"),
            10L to row("123", true, "19"),
            11L to row("Bob", false, "778"),
        )
        assertEquals(oldPeople(rows), Contacts.peopleOf(rows))
        assertEquals(listOf(4L, 3L, 8L, 11L, 1L, 9L, 10L), Contacts.peopleOf(rows).map { it.id })
        assertEquals(listOf("42", "9912345678"), Contacts.peopleOf(rows).first().numbers)
    }

    @Test fun randomizedRowsMatchUnoptimizedGroupingAndSelection() {
        val rng = Random(199)
        val names = listOf("", " ", "Alice", "ALICE", "bob", "BOB", "Ä", "ä", "#x", "123", "'the", "İ", "i\u0307", "\uD83D\uDE42")
        val numbers = listOf("1 2345", "+12-345", "112345678", "3212345678", "42", "٢٣", "７٨", "1234")
        repeat(500) {
            val rows = LinkedHashMap<Long, ContactNumbers>()
            repeat(rng.nextInt(500)) { i ->
                rows[i.toLong()] = row(names.random(rng), rng.nextBoolean(), *Array(rng.nextInt(1, 5)) { numbers.random(rng) })
            }
            assertEquals(oldPeople(rows), Contacts.peopleOf(rows))
        }
    }

    @Test fun capComesAfterDedupAndLetterPriorityWithLateStarredRows() {
        val rows = LinkedHashMap<Long, ContactNumbers>()
        for (i in 0L until 10_000L) rows[i] = row(if (i < 5000) "#$i" else "Name $i", false, "$i")
        rows[10_000L] = row("NAME 5000", true, "5000")
        val people = Contacts.peopleOf(rows)
        assertEquals(oldPeople(rows), people)
        assertEquals(5000, people.size)
        assertEquals(10_000L, people.first().id)
        rows.remove(9999L)
        assertEquals(oldPeople(rows), Contacts.peopleOf(rows))
        assertEquals(0L, Contacts.peopleOf(rows).last().id)
    }
}
