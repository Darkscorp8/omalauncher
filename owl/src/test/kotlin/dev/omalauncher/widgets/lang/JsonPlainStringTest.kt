package dev.omalauncher.widgets.lang

import org.junit.Assert.*
import org.junit.Test

class JsonPlainStringTest {
    @Test fun plainTextPreservesEveryCodeUnitAndMapKey() {
        val text = "ASCII Ж文カ 😺\uD800\uDC00\u0000\n"
        assertEquals(Str(text), Json.parse("\"$text\""))
        assertEquals(Str("\uD800text\uDC00"), Json.parse("\"\uD800text\uDC00\""))
        assertEquals(Str(""), Json.parse("\"\""))
        val map = Json.parse("""{"key":"item","キー":"文","key":"replacement","😺":"😊"}""") as Obj
        assertEquals(listOf("key","キー","😺"), map.fields.keys.toList())
        assertEquals(Str("replacement"), map.fields["key"])
        assertEquals(Str("文"), map.fields["キー"])
        assertEquals(Str("😊"), map.fields["😺"])
        for (size in listOf(1, 15, 16, 17, 127, 128, 129, 4096, 65536)) {
            val plain = "a".repeat(size)
            assertEquals(Str(plain), Json.parse("\"$plain\""))
            assertEquals(Str(plain + "\n\r\t\b\u000c\"\\/q"), Json.parse("\"$plain\\n\\r\\t\\b\\f\\\"\\\\\\/\\q\""))
        }
    }

    @Test fun malformedErrorsAndFallbackStayExact() {
        fun errorText(s: String) = runCatching { Json.parse(s) }.exceptionOrNull()?.message
        assertEquals("json: unterminated string at 4", errorText("\"abc"))
        assertEquals("json: unterminated string at 6", errorText("\"abc\\"))
        assertEquals("json: bad escape at 6", errorText("\"abc\\uXYZ\""))
        assertEquals(Str(" \"abc "), Json.parseOrText(" \"abc "))
        assertEquals(Str("plain\u0000value"), Json.parse("\"plain\u0000value\""))
        assertEquals(Str("abécd"), Json.parse("\"ab\\u00e9cd\""))
    }
}
