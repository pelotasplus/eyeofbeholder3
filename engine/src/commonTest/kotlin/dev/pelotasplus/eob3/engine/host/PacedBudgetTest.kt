package dev.pelotasplus.eob3.engine.host

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PacedBudgetTest {
    @Test fun `a script with no natives gives way every slice`() = runTest {
        var pauses = 0
        val budget = PacedBudget(stepsPerSlice = 5) { pauses++ }
        repeat(12) { budget.step() }
        assertEquals(2, pauses)
    }

    @Test fun `the default slice pauses on the twentieth-thousandth step`() = runTest {
        var pauses = 0
        val budget = PacedBudget { pauses++ }
        repeat(19_999) { budget.step() }
        assertEquals(0, pauses)
        budget.step()
        assertEquals(1, pauses)
    }

    @Test fun `a non-positive slice size is refused`() {
        assertFailsWith<IllegalArgumentException> { PacedBudget(stepsPerSlice = 0) {} }
        assertFailsWith<IllegalArgumentException> { PacedBudget(stepsPerSlice = -4) {} }
    }
}
