package dev.brahmkshatriya.echo.extension

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InnertubeFindTest {

    @Test
    fun findsNestedValue() {
        val root = Json.parseToJsonElement("""{"a":{"b":[{"c":{"timedLyricsData":["x"]}}]}}""")
        assertEquals("\"x\"", findValue(root, "timedLyricsData").toString().trim('[', ']'))
        assertNull(findValue(root, "missing"))
        assertNull(findValue(Json.parseToJsonElement("[]"), "x"))
    }
}
