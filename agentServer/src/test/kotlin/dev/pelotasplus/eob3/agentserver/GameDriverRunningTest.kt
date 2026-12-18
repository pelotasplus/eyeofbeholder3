package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.events.EventType
import dev.pelotasplus.eob3.engine.save.SaveSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class GameDriverRunningTest {
    @Test fun `running world tools handle a game without a kernel`() {
        withGame(eventGame()) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            assertEquals(null, started.party)
            assertEquals(emptyList(), driver.party())
            assertEquals(emptyList(), driver.entities())
            assertEquals(emptyList(), driver.inventory())
            assertEquals("no active party", driver.asciiMap())
            assertNull(driver.inspectObject(0))
            assertEquals(emptyList(), driver.listObjects())
        }
    }

    @Test fun `running saveTitles tolerates a missing save directory`() {
        withGame(eventGame()) { driver ->
            assertEquals("running", driver.start().status)
            assertEquals(List(SaveSlot.NUM_SAVEGAMES) { "" }, driver.saveTitles())
        }
    }

    @Test fun `running driver accepts empty key and walk sequences`() {
        withGame(eventGame()) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val keys = driver.keys(emptyList())
            assertEquals(started, keys)
            val walk = driver.walkPath(emptyList())
            assertEquals(0, walk.completed)
            assertEquals(false, walk.blocked)
            assertEquals(started, walk.state)
        }
    }

    @Test fun `running clamped move still delivers a move event`() {
        withGame(eventGame(EventType.MOUSEMOVE.value)) { driver ->
            val started = driver.start()
            val moved = driver.move(-10, 999)
            assertEquals(0, moved.pointerX)
            assertEquals(199, moved.pointerY)
            assertEquals(64_000L, moved.screenVersion - started.screenVersion)
        }
    }

    @Test fun `running walkPath blocks without sending keys when the party state is unavailable`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val started = driver.start()
            for (direction in listOf("forward", "turn_left")) {
                val walk = driver.walkPath(listOf(direction))
                assertEquals(0, walk.completed, direction)
                assertEquals(true, walk.blocked, direction)
                assertEquals(started, walk.state, direction)
            }
        }
    }

    @Test fun `running loadSave rejects an invalid slot without clicking`() {
        withGame(eventGame(EventType.CLICK.value)) { driver ->
            val started = driver.start()
            for (slot in listOf(0, 13)) {
                val err = assertFailsWith<IllegalArgumentException> { driver.loadSave(slot) }
                assertEquals("slot must be in 1..12", err.message)
                assertEquals(started.screenVersion, driver.state().screenVersion)
            }
        }
    }

    @Test fun `running step rejects an invalid direction without a key event`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val started = driver.start()
            val err = assertFailsWith<IllegalArgumentException> { driver.step("diagonal") }
            assertEquals("unknown direction: diagonal", err.message)
            assertEquals(started.screenVersion, driver.state().screenVersion)
        }
    }

    @Test fun `running start tolerates a malformed save directory`() {
        // readDirectory rejects the embedded NUL, and start ignores that fault.
        val files = mapOf("SAVEGAME/SAVEGAME.DIR" to "Bad\u0000Title".encodeToByteArray())
        withGame(eventGame(), files) { driver ->
            assertEquals("running", driver.start().status)
            assertEquals(List(SaveSlot.NUM_SAVEGAMES) { "" }, driver.saveTitles())
        }
    }

    @Test fun `running right click both clamps the pointer and delivers its event`() {
        withGame(eventGame(EventType.RIGHT_CLICK.value)) { driver ->
            val started = driver.start()
            val clicked = driver.click(-5, 999, right = true)
            assertEquals(0, clicked.pointerX)
            assertEquals(199, clicked.pointerY)
            assertEquals(64_000L, clicked.screenVersion - started.screenVersion)
        }
    }
}
