package dev.pelotasplus.eob3.probe

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class NativesTest {
    private fun resWithNames(vararg pairs: Pair<String, String>) =
        ResFile(SyntheticRes.build(mapOf(ResFile.ROED to dictionary(emptyList()), NATIVE_NAMES_ID to dictionary(pairs.toList()))))

    @Test fun `each name sits at its byte offset over four`() {
        val table = nativeTable(resWithNames("load_string" to "0", "copy_string" to "8", "beep" to "4"))
        assertEquals(mapOf(0 to "load_string", 1 to "beep", 2 to "copy_string"), table)
    }

    @Test fun `a name the interpreter handles itself has no slot`() {
        val table = nativeTable(resWithNames("send_message" to "ROED", "beep" to "0"))
        assertEquals(mapOf(0 to "beep"), table)
    }

    @Test fun `an offset between two slots fails loudly`() {
        assertFailsWith<ResFormatException> { nativeTable(resWithNames("beep" to "6")) }
    }

    @Test fun `two names in one slot fail loudly`() {
        assertFailsWith<ResFormatException> { nativeTable(resWithNames("beep" to "4", "rnd" to "4")) }
    }

    @Test fun `the game names one function for each of the 132 far pointers its runtime holds`() {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val table = nativeTable(res!!)
        assertEquals((0 until 132).toSet(), table.keys)
        assertFalse("send_message" in table.values)
    }
}
