package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.vm.Opcode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

    @Test fun `mcp server exposes ended state and world tools for a stopped game`() {
        withStoppingGame { driver ->
            driver.start()
            val server = McpServer(driver)
            val json = Json { ignoreUnknownKeys = true }
            fun call(id: Int, name: String, args: String = "{}"): JsonObject =
                json.parseToJsonElement(
                    server.handle(
                        """{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":{"name":"$name","arguments":$args}}""",
                    )!!,
                ).jsonObject["result"]!!.jsonObject
            fun text(id: Int, name: String, args: String = "{}"): String =
                call(id, name, args)["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

            val state = json.parseToJsonElement(text(1, "state")).jsonObject
            assertEquals("stopped", state["status"]!!.jsonPrimitive.content)
            assertEquals("load_level", state["detail"]!!.jsonPrimitive.content)
            assertEquals("[]", text(2, "party"))
            assertEquals("no active party", text(3, "ascii_map"))
            assertEquals("[]", text(4, "list_objects"))
            val saveList = json.parseToJsonElement(text(5, "save_list")).jsonObject["slots"]!!.jsonArray
            assertEquals(12, saveList.size)
            val inspect = call(6, "inspect_object", """{"index":0}""")
            assertTrue(inspect["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "no live object at index 0",
                inspect["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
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
            assertEquals(stopped, driver.keys(listOf("Escape")))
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
