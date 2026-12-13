package dev.omalauncher.backup

import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

object PreferenceJson {
    const val VERSION = 1

    fun encode(values: Map<String, Any?>): ByteArray {
        val data = JSONObject()
        for ((key, value) in values.toSortedMap()) data.put(key, typed(key, value))
        return Versioned.write(VERSION, data).toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): Map<String, Any?>? {
        val data = Versioned.read(String(bytes, Charsets.UTF_8), VERSION) as? JSONObject ?: return null
        return try {
            data.keys().asSequence().associateWith { key -> untyped(data.getJSONObject(key)) }
        } catch (e: JSONException) {
            null
        } catch (e: IllegalStateException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun typed(
        key: String,
        value: Any?,
    ): JSONObject {
        val entry = JSONObject()
        when (value) {
            is Boolean -> entry.put(TYPE, "boolean").put(VALUE, value)
            is Int -> entry.put(TYPE, "int").put(VALUE, value)
            is Long -> entry.put(TYPE, "long").put(VALUE, value)
            is Float -> entry.put(TYPE, "float").put(VALUE, value.toString())
            is String -> entry.put(TYPE, "string").put(VALUE, value)
            is Set<*> -> entry.put(TYPE, "stringSet").put(VALUE, JSONArray(value.map { it as? String ?: error("$key holds a non-text set member") }.sorted()))
            else -> error("$key has a type preferences cannot store: ${value?.javaClass?.name}")
        }
        return entry
    }

    private fun untyped(entry: JSONObject): Any? =
        when (entry.getString(TYPE)) {
            "boolean" -> entry.getBoolean(VALUE)
            "int" -> entry.getInt(VALUE)
            "long" -> entry.getLong(VALUE)
            "float" -> entry.getString(VALUE).toFloat()
            "string" -> entry.getString(VALUE)
            "stringSet" -> entry.getJSONArray(VALUE).let { array -> (0 until array.length()).map { array.getString(it) }.toSet() }
            else -> error("unknown preference type ${entry.getString(TYPE)}")
        }

    private const val TYPE = "type"
    private const val VALUE = "value"
}
