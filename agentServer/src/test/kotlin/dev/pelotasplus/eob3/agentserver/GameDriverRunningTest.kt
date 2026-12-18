package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.save.SaveSlot
import kotlin.test.Test
import kotlin.test.assertEquals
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
}
