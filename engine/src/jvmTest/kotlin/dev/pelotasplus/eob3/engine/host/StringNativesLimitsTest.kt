package dev.pelotasplus.eob3.engine.host

import dev.pelotasplus.eob3.engine.vm.RuntimeNatives
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.VmPointer
import dev.pelotasplus.eob3.engine.vm.syntheticGame
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals

class StringNativesLimitsTest {
    @Test fun `case forcing a long string is linear`() {
        val res = syntheticGame(emptyList(), listOf("string_force_lower", "string_force_upper"))
        val host = Host(res, Clock {}, {})
        val vm = Vm(res, RuntimeNatives(HostNatives(host)), onDestroyed = host::objectDestroyed)
        val length = 60_000
        for (i in 0 until length) vm.memory.setU8(VmPointer(i), 'A'.code)
        vm.memory.setU8(VmPointer(length), 0)
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }
        try {
            val future = executor.submit {
                runBlocking { vm.callNative("string_force_lower", listOf(0), Vm.STACK_SIZE) }
            }
            future.get(5, TimeUnit.SECONDS)
            assertEquals('a'.code, vm.memory.u8(VmPointer(0)))
            assertEquals('a'.code, vm.memory.u8(VmPointer(length - 1)))
            assertEquals(0, vm.memory.u8(VmPointer(length)))
        } finally {
            executor.shutdownNow()
        }
    }
}
