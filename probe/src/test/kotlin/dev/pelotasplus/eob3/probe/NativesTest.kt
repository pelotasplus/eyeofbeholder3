package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.nativeTable
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class NativesTest {
    @Test fun `the game names one function for each of the 132 far pointers its runtime holds`() {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")
        val table = nativeTable(res!!)
        assertEquals((0 until 132).toSet(), table.keys)
        assertFalse("send_message" in table.values)
    }
}
