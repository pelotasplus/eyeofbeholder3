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

    @Test fun `the default slice pauses on the twenty-thousandth step`() = runTest {
        var pauses = 0
        val budget = PacedBudget { pauses++ }
        repeat(19_999) { budget.step() }
        assertEquals(0, pauses)
        budget.step()
        assertEquals(1, pauses)
    }

    @Test fun `a slice of one step pauses on every step`() = runTest {
        var pauses = 0
        val budget = PacedBudget(stepsPerSlice = 1) { pauses++ }
        repeat(4) { budget.step() }
        assertEquals(4, pauses)
    }

    @Test fun `a non-positive slice size is refused`() {
        val zero = assertFailsWith<IllegalArgumentException> { PacedBudget(stepsPerSlice = 0) {} }
        assertEquals("stepsPerSlice must be positive", zero.message)
        val negative = assertFailsWith<IllegalArgumentException> { PacedBudget(stepsPerSlice = -4) {} }
        assertEquals("stepsPerSlice must be positive", negative.message)
    }
}
