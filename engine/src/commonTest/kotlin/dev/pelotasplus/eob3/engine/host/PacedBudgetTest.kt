package dev.pelotasplus.eob3.engine.host

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PacedBudgetTest {
    @Test fun `a script with no natives gives way every slice`() = runTest {
        var pauses = 0
        val budget = PacedBudget(stepsPerSlice = 5) { pauses++ }
        repeat(12) { budget.step() }
        assertEquals(2, pauses)
    }
}
