package dev.omalauncher.system

import android.content.Context
import android.provider.ContactsContract

data class ContactPerson(
    val id: Long,
    val name: String,
    val numbers: List<String>,
    val starred: Boolean,
)

internal class ContactNumbers(
    val name: String,
    val starred: Boolean,
    val numbers: LinkedHashMap<String, String> = LinkedHashMap(),
)

object Contacts {
    const val MAX_CONTACTS = 5000

    fun numberKey(number: String): String {
        val digits = CharArray(8)
        var start = digits.size
        for (i in number.lastIndex downTo 0) {
            val c = number[i]
            if (c.isDigit()) {
                digits[--start] = c
                if (start == 0) break
            }
        }
        return digits.concatToString(start, digits.size)
    }

    fun dialable(number: String): String {
        val t = number.trim()
        val digits = t.filter { it.isDigit() || it == '*' || it == '#' }
        return when {
            t.startsWith("+") -> "+$digits"
            digits.startsWith("00") && digits.length > 6 -> "+" + digits.drop(2)
            else -> digits
        }
    }

    fun readPeople(context: Context): List<ContactPerson> {
        val byId = LinkedHashMap<Long, ContactNumbers>()
        val projection =
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.STARRED,
            )
        context.contentResolver
            .query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE LOCALIZED ASC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val number = cursor.getString(2)?.trim()?.takeIf { n -> n.any(Char::isDigit) } ?: continue
                    val row = byId.getOrPut(cursor.getLong(0)) { ContactNumbers(cursor.getString(1).orEmpty(), cursor.getInt(3) != 0) }
                    row.numbers.putIfAbsent(numberKey(number), number)
                }
            }
        return peopleOf(byId)
    }

    internal fun peopleOf(byId: Map<Long, ContactNumbers>): List<ContactPerson> {
        val unique = LinkedHashMap<Pair<String, Set<String>>, Map.Entry<Long, ContactNumbers>>()
        for (row in byId.entries) {
            val data = row.value
            if (data.name.isBlank()) continue
            val key = data.name.lowercase() to data.numbers.keys
            val first = unique[key]
            if (first == null || (!first.value.starred && data.starred)) unique[key] = row
        }
        val people = ArrayList<ContactPerson>(minOf(MAX_CONTACTS, unique.size))
        fun person(row: Map.Entry<Long, ContactNumbers>): ContactPerson {
            val data = row.value
            return ContactPerson(row.key, data.name, data.numbers.values.toList(), data.starred)
        }
        var skipped = false
        for (row in unique.values) {
            if (row.value.name.first().isLetter()) {
                people += person(row)
                if (people.size == MAX_CONTACTS) return people
            } else {
                skipped = true
            }
        }
        if (skipped) {
            for (row in unique.values) {
                if (!row.value.name.first().isLetter()) {
                    people += person(row)
                    if (people.size == MAX_CONTACTS) break
                }
            }
        }
        return people
    }

    fun namesByNumber(context: Context): Map<String, String> {
        val names = HashMap<String, String>()
        context.contentResolver
            .query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY),
                null,
                null,
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val key = numberKey(c.getString(0).orEmpty())
                    val name = c.getString(1).orEmpty()
                    if (key.isNotEmpty() && name.isNotBlank()) names.putIfAbsent(key, name)
                }
            }
        return names
    }
}
