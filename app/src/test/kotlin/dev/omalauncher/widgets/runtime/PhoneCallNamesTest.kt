package dev.omalauncher.widgets.runtime

import dev.omalauncher.system.ContactPerson
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PhoneCallNamesTest {
    @Test fun ambiguityNeverBecomesUniqueAgain() {
        val unique = ContactPerson(1, "Яна", listOf("123"), true)
        val dup1 = ContactPerson(2, "Sam", listOf("456"), false)
        val dup2 = ContactPerson(3, "SAM", emptyList(), true)
        val dup3 = ContactPerson(2, "sam", listOf("456"), false)
        val repeated = ContactPerson(4, "A", listOf("789"), false)
        val people = listOf(unique, dup1, dup2, dup3, repeated, repeated)
        val names = PhoneCalls.uniqueContactNames(people)
        assertSame(unique, names["яна"])
        assertEquals(null, names["sam"])
        assertEquals(null, names["a"])
    }

    @Test fun lookupMatchesOriginalGroupingAcrossUnicodeAndDuplicates() {
        val random = Random(24816)
        val names = listOf("", "A", "a", "İ", "i", "i\u0307", "Яна", "ЯНА", "Σ", "σ", "ς", "Straße", "STRASSE", "  ", "🙃")
        repeat(800) { iteration ->
            val people = List(random.nextInt(500)) { i ->
                ContactPerson(
                    random.nextLong(10),
                    if (random.nextBoolean()) names[random.nextInt(names.size)] else "person_${random.nextInt(500)}",
                    listOf(random.nextInt().toString()),
                    random.nextBoolean(),
                )
            }
            val expected = HashMap<String, ContactPerson>()
            for ((name, same) in people.groupBy { it.name.lowercase() }) same.singleOrNull()?.let { expected[name] = it }
            val actual = PhoneCalls.uniqueContactNames(people)
            for (name in people.map { it.name } + names + listOf("missing", "other")) {
                assertSame("iteration $iteration key $name", expected[name.lowercase()], actual[name.lowercase()])
            }
        }
    }
}
