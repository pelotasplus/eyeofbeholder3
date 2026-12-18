package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.vm.Opcode
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameDriverEndedTest {
    private fun stoppingGame(): ByteArray {
        val body = TestLe()
            .u16(2)
            .u8(Opcode.RCRS.ordinal).u16(0)
            .u8(Opcode.CALL.ordinal).u8(0)
            .u8(Opcode.END.ordinal)
            .toByteArray()
        val program = TestLe().u16(0).u32(11).u32(12).u32(0xFFFFFFFFL).bytes(body).toByteArray()
        return testBuildRes(
            mapOf(
                ResFile.ROED to testDictionary(listOf("start" to "10")),
                NATIVE_NAMES_ID to testDictionary(listOf("load_level" to "0")),
                10 to program,
                11 to testDictionary(listOf("C:load_level" to "0")),
                12 to testDictionary(listOf("N:OBJECT" to "start", "M:0" to "14")),
            ),
        )
    }

    private fun withStoppingGame(block: (GameDriver) -> Unit) {
        val dir = Files.createTempDirectory("eob3-agent-ended").toFile()
        try {
            File(dir, "EYE.RES").writeBytes(stoppingGame())
            GameDriver(dir).use(block)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `start stops on an unimplemented native and ended screenshot and hashes work`() {
        withStoppingGame { driver ->
            val started = driver.start()
            assertEquals("stopped", started.status)
            assertEquals("load_level", started.detail)
            assertEquals(started, driver.state())

            val png = driver.screenshotPng()
            assertEquals(0x89.toByte(), png[0])
            assertEquals('P'.code.toByte(), png[1])
            val image = ImageIO.read(png.inputStream())
            assertEquals(320, image.width)
            assertEquals(200, image.height)

            val hash = driver.frameHash()
            assertEquals(64, hash.length)
            assertEquals(hash, driver.frameHash())
            val titles = driver.saveTitles()
            assertEquals(12, titles.size)
            assertTrue(titles.all { it.isEmpty() })
        }
    }

    @Test fun `ended driver input and world calls return the stopped snapshot`() {
        withStoppingGame { driver ->
            driver.start()
            val stopped = driver.state()
            assertEquals(stopped, driver.move(10, 10))
            assertEquals(stopped, driver.click(10, 10, right = true))
            assertEquals(stopped, driver.key("Escape"))
            assertEquals(stopped, driver.tick())
            assertEquals(stopped, driver.step("forward"))
            assertEquals(stopped, driver.keys(listOf("NotAKey")))
            val walk = driver.walkPath(listOf("forward"))
            assertEquals(0, walk.completed)
            assertTrue(walk.blocked)
            assertEquals(stopped, walk.state)
            assertEquals(emptyList(), driver.party())
            assertEquals(emptyList(), driver.entities())
            assertEquals(emptyList(), driver.inventory())
            assertEquals("no active party", driver.asciiMap())
            assertNull(driver.inspectObject(0))
            assertEquals(emptyList(), driver.listObjects())
        }
    }
}
