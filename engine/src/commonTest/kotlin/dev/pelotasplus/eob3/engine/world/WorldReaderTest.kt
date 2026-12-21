package dev.pelotasplus.eob3.engine.world

import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ObjectSpec
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.VmPointer
import dev.pelotasplus.eob3.engine.vm.syntheticGame
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class WorldReaderTest {
    private val kernel = ObjectSpec(
        10, "kernel", staticSize = 4,
        exports = listOf("B:party_lvl" to "0", "B:party_x" to "1", "B:party_y" to "2", "B:party_fdir" to "3"),
    )

    private fun dungeon(mapAt: Int = 2, staticSize: Int = 1026) =
        ObjectSpec(11, "dungeon", staticSize = staticSize, exports = listOf("B:lvlmap" to "$mapAt,1024"))

    private suspend fun vmWith(vararg specs: Pair<Int, ObjectSpec>): Vm {
        val vm = Vm(syntheticGame(specs.map { it.second }), Natives { _, _, _ -> 0 })
        for ((index, spec) in specs) vm.createProgram(ObjectIndex(index), ResourceId(spec.code))
        return vm
    }

    private fun Vm.statics(index: Int): VmPointer {
        val inst = objects[index]!!
        return inst.memory + inst.cls.slots.single().staticBase
    }

    @Test fun `party reads level, square and facing from the kernel`() = runTest {
        val vm = vmWith(0 to kernel)
        val at = vm.statics(0)
        listOf(3, 7, 9, 2).forEachIndexed { i, v -> vm.memory.setU8(at + i, v) }
        assertEquals(PartyState(level = 3, x = 7, y = 9, facing = 2), WorldReader().party(vm))
    }

    @Test fun `party is null before the kernel runs`() = runTest {
        assertNull(WorldReader().party(vmWith()))
    }

    @Test fun `levelGrid reads the dungeon's lvlmap bytes at their export offset`() = runTest {
        val vm = vmWith(2001 to dungeon())
        val map = vm.statics(2001) + 2
        for (i in 0 until 1024) vm.memory.setU8(map + i, 0xFF)
        vm.memory.setU8(map + 33, 0x01)
        val grid = WorldReader().levelGrid(vm)!!
        assertEquals(listOf(true, false, true), (0..2).map { grid.isFloor(it, 1) })
        assertEquals(false, grid.isFloor(-1, 0))
        assertEquals(false, grid.isFloor(0, 32))
    }

    @Test fun `levelGrid is null without a dungeon, without lvlmap, or when lvlmap runs past the instance`() = runTest {
        assertNull(WorldReader().levelGrid(vmWith()))
        val noMap = ObjectSpec(11, "dungeon", staticSize = 1026)
        assertNull(WorldReader().levelGrid(vmWith(2001 to noMap)))
        assertNull(WorldReader().levelGrid(vmWith(2001 to dungeon(mapAt = 3))))
    }

    @Test fun `LevelGrid needs 32 by 32 squares`() {
        assertFailsWith<IllegalArgumentException> { LevelGrid(IntArray(10)) }
    }
}
