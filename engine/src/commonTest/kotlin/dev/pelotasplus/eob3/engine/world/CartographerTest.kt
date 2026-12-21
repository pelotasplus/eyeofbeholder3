package dev.pelotasplus.eob3.engine.world

import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ObjectSpec
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.syntheticGame
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CartographerTest {
    private val kernel = ObjectSpec(
        10, "kernel", staticSize = 4,
        exports = listOf("B:party_lvl" to "0", "B:party_x" to "1", "B:party_y" to "2", "B:party_fdir" to "3"),
    )
    private val dungeon = ObjectSpec(11, "dungeon", staticSize = 1024, exports = listOf("B:lvlmap" to "0,1024"))

    private suspend fun game(withDungeon: Boolean = true): Vm {
        val vm = Vm(syntheticGame(listOf(kernel, dungeon)), Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(kernel.code))
        if (withDungeon) vm.createProgram(ObjectIndex(2001), ResourceId(dungeon.code))
        return vm
    }

    private fun Vm.stand(level: Int, x: Int, y: Int, facing: Int = 0) {
        val inst = objects[0]!!
        val at = inst.memory + inst.cls.slots.single().staticBase
        listOf(level, x, y, facing).forEachIndexed { i, v -> memory.setU8(at + i, v) }
    }

    @Test fun `remembers every square stood on, level by level`() = runTest {
        val vm = game()
        val cartographer = Cartographer()
        vm.stand(1, 5, 5); cartographer.follow(vm)
        vm.stand(1, 5, 4); cartographer.follow(vm)
        vm.stand(2, 9, 9, facing = 3); cartographer.follow(vm)

        val map = cartographer.map(vm)!!
        assertEquals(PartyState(2, 9, 9, 3), map.party)
        assertEquals(setOf(Square(9, 9)), map.visited)
        vm.stand(1, 5, 4)
        assertEquals(setOf(Square(5, 5), Square(5, 4)), cartographer.map(vm)!!.visited)
    }

    @Test fun `what was walked survives being written out and read back`() = runTest {
        val vm = game()
        val walked = Cartographer()
        vm.stand(1, 0, 0); walked.follow(vm)
        vm.stand(1, 31, 31); walked.follow(vm)
        vm.stand(14, 7, 3); walked.follow(vm)

        val read = Cartographer().apply { readBack(walked.written()) }
        assertEquals(setOf(Square(0, 0), Square(31, 31)), read.visited(1))
        assertEquals(setOf(Square(7, 3)), read.visited(14))
    }

    @Test fun `reading back nothing, or something unreadable, forgets what was walked`() = runTest {
        val vm = game()
        val cartographer = Cartographer()
        vm.stand(1, 5, 5); cartographer.follow(vm)
        cartographer.readBack(null)
        assertEquals(emptySet(), cartographer.visited(1))

        cartographer.follow(vm)
        cartographer.readBack(byteArrayOf(9, 9, 9))
        assertEquals(emptySet(), cartographer.visited(1))
    }

    @Test fun `the square stood on is remembered again after reading back`() = runTest {
        val vm = game()
        val cartographer = Cartographer()
        vm.stand(1, 5, 5); cartographer.follow(vm)
        cartographer.readBack(null)
        cartographer.follow(vm)
        assertEquals(setOf(Square(5, 5)), cartographer.visited(1))
    }

    @Test fun `remembers nothing and draws nothing until there is a dungeon`() = runTest {
        val vm = game(withDungeon = false)
        val cartographer = Cartographer()
        vm.stand(1, 5, 5); cartographer.follow(vm)
        assertNull(cartographer.map(vm))

        vm.createProgram(ObjectIndex(2001), ResourceId(dungeon.code))
        cartographer.follow(vm)
        assertEquals(setOf(Square(5, 5)), cartographer.map(vm)!!.visited)
    }
}
