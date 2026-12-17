package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.vm.StepBudget

class PacedBudget(
    private val stepsPerSlice: Int = DEFAULT_STEPS,
    private val pause: suspend () -> Unit,
) : StepBudget {
    private var steps = 0

    init {
        require(stepsPerSlice > 0) { "stepsPerSlice must be positive" }
    }

    override suspend fun step() {
        if (++steps >= stepsPerSlice) {
            steps = 0
            pause()
        }
    }

    companion object {
        const val DEFAULT_STEPS = 20_000
    }
}
