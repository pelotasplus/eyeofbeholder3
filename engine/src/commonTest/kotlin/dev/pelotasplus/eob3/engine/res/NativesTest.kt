package dev.pelotasplus.eob3.engine.res

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class NativesTest {
    private fun resWithNames(vararg pairs: Pair<String, String>) =
        ResFile(SyntheticRes.build(mapOf(ResFile.ROED to dictionary(emptyList()), NATIVE_NAMES_ID to dictionary(pairs.toList()))))

    @Test fun `each name sits at its byte offset over four`() {
        val table = nativeTable(resWithNames("load_string" to "0", "copy_string" to "8", "beep" to "4"))
        assertEquals(mapOf(0 to "load_string", 1 to "beep", 2 to "copy_string"), table)
        assertEquals(listOf(0, 1, 2), table.keys.toList())
    }

    @Test fun `a name the interpreter handles itself has no slot`() {
        val table = nativeTable(resWithNames("send_message" to "ROED", "beep" to "0"))
        assertEquals(mapOf(0 to "beep"), table)
    }

    @Test fun `an offset between two slots fails loudly`() {
        val err = assertFailsWith<ResFormatException> { nativeTable(resWithNames("beep" to "6")) }
        assertEquals("native beep at byte 6 is not a slot", err.message)
    }

    @Test fun `a negative offset fails loudly`() {
        val err = assertFailsWith<ResFormatException> { nativeTable(resWithNames("beep" to "-4")) }
        assertEquals("native beep at byte -4 is not a slot", err.message)
    }

    @Test fun `two names in one slot fail loudly`() {
        val err = assertFailsWith<ResFormatException> { nativeTable(resWithNames("beep" to "4", "rnd" to "4")) }
        assertEquals("natives beep and rnd share byte 4", err.message)
    }
}
