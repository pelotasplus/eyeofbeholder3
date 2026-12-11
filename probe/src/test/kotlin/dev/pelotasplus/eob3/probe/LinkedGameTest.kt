package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.link
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals

/** Expected numbers are read off each object's own import and export dictionaries. */
class LinkedGameTest {
    private val res = GameData.res

    @Test fun `start links with its CREATE handler at 47`() {
        assumeTrue(res != null, "game data not staged")
        val start = link(res!!, ResourceId(res.nameToId().getValue("start")))
        assertEquals(listOf(47), start.handlers.getValue(MessageNumber.CREATE).map { it.offset })
        assertEquals("launch", start.slots.single().nativeFixups[24])
    }

    @Test fun `main menu (code 0x52A) links with a CREATE handler and a fixup naming dispatch_event`() {
        assumeTrue(res != null, "game data not staged")
        val menu = link(res!!, ResourceId(0x52A))
        assertEquals("main menu", menu.name)
        assertEquals(listOf(662), menu.handlers.getValue(MessageNumber.CREATE).map { it.offset })
        assertEquals("dispatch_event", menu.slots.single().nativeFixups[64])
    }

    @Test fun `a sling reaches a PC's inventory past the PC's parent's statics`() {
        assumeTrue(res != null, "game data not staged")
        val sling = link(res!!, ResourceId(1333))
        // PC exports W:inventory at 81; its parent holds 10 bytes of statics: 4 + 81 + 10.
        assertEquals(mapOf(0 to 95), sling.slots.last().externFixups)
        assertEquals(listOf(1370 to 4, 1371 to 14, 1373 to 16, 1333 to 17), sling.slots.map { it.code.value to it.staticBase })
        assertEquals(17, sling.instanceSize)
    }

    @Test fun `every one of the 376 objects links`() {
        assumeTrue(res != null, "game data not staged")
        val objects = census(res!!)
        assertEquals(376, objects.size)
        objects.forEach { link(res, ResourceId(it.codeId)) }
    }
}
