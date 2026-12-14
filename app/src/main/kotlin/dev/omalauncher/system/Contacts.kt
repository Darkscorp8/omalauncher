package dev.omalauncher.system

import android.content.Context
import android.provider.ContactsContract

data class ContactPerson(
    val id: Long,
    val name: String,
    val numbers: List<String>,
    val starred: Boolean,
)

object Contacts {
    const val MAX_CONTACTS = 5000

    fun numberKey(number: String): String = number.filter(Char::isDigit).takeLast(8)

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
        val byId = LinkedHashMap<Long, Triple<String, Boolean, LinkedHashMap<String, String>>>()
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
                    val (_, _, numbers) = byId.getOrPut(cursor.getLong(0)) { Triple(cursor.getString(1).orEmpty(), cursor.getInt(3) != 0, LinkedHashMap()) }
                    numbers.putIfAbsent(numberKey(number), number)
                }
            }
        return byId
            .map { (id, t) -> ContactPerson(id, t.first, t.third.values.toList(), t.second) }
            .filter { it.name.isNotBlank() }
            .groupBy { it.name.lowercase() to it.numbers.map(::numberKey).toSet() }
            .map { (_, same) -> same.firstOrNull { it.starred } ?: same.first() }
            .sortedBy { !it.name.first().isLetter() }
            .take(MAX_CONTACTS)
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
