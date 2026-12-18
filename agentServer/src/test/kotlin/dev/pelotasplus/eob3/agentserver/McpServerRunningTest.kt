package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.events.EventType
import java.io.ByteArrayInputStream
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class McpServerRunningTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun call(server: McpServer, name: String, args: String): JsonObject =
        json.parseToJsonElement(
            server.handle(
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$args}}""",
            )!!,
        ).jsonObject["result"]!!.jsonObject

    private fun text(reply: JsonObject): String =
        reply["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

    @Test fun `mcp look combines synthetic state party and entities`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val body = json.parseToJsonElement(text(call(McpServer(driver), "look", """{"radius":6}"""))).jsonObject
            assertEquals("running", body["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            val party = body["state"]!!.jsonObject["party"]!!.jsonObject
            assertEquals(0, party["x"]!!.jsonPrimitive.int)
            assertEquals(0, party["y"]!!.jsonPrimitive.int)
            assertEquals(emptyList(), body["members"]!!.jsonArray)
            assertEquals(
                listOf(1001, 1002),
                body["entities"]!!.jsonArray.map { it.jsonObject["index"]!!.jsonPrimitive.int },
            )
        }
    }

    @Test fun `mcp inspect_object rejects a negative index`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val reply = call(McpServer(driver), "inspect_object", """{"index":-1}""")
            assertEquals(JsonPrimitive(true), reply["isError"])
            assertEquals("no live object at index -1", text(reply))
        }
    }

    @Test fun `mcp start tool boots the synthetic game`() {
        withGame(eventGame()) { driver ->
            val body = json.parseToJsonElement(text(call(McpServer(driver), "start", "{}"))).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            val pointer = body["pointer"]!!.jsonObject
            assertEquals(160, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(99, pointer["y"]!!.jsonPrimitive.int)
            assertEquals("0", body["screenVersion"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `mcp click uses the right button only when asked`() {
        withGame(eventGame(EventType.RIGHT_CLICK.value)) { driver ->
            val before = driver.start().screenVersion
            val server = McpServer(driver)
            fun version(args: String): Long =
                json.parseToJsonElement(text(call(server, "click", args))).jsonObject["screenVersion"]!!.jsonPrimitive.long
            val left = version("""{"x":10,"y":10}""")
            assertEquals(before, left)
            val right = version("""{"x":10,"y":10,"button":"RIGHT"}""")
            assertEquals(before + 64_000L, right)
        }
    }

    @Test fun `mcp step delivers a key event`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val before = driver.start().screenVersion
            val server = McpServer(driver)
            val body = json.parseToJsonElement(
                text(call(server, "step", """{"direction":"turn_right"}""")),
            ).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            assertEquals(before + 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp keys tool delivers every key`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val before = driver.start().screenVersion
            val server = McpServer(driver)
            val body = json.parseToJsonElement(
                text(call(server, "keys", """{"keys":["Up","Down"]}""")),
            ).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            assertEquals(before + 2L * 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp move tool updates the pointer and delivers a move event`() {
        withGame(eventGame(EventType.MOUSEMOVE.value)) { driver ->
            val before = driver.start().screenVersion
            val body = json.parseToJsonElement(
                text(call(McpServer(driver), "move", """{"x":12,"y":34}""")),
            ).jsonObject
            val pointer = body["pointer"]!!.jsonObject
            assertEquals(12, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(34, pointer["y"]!!.jsonPrimitive.int)
            assertEquals(before + 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp tick tool delivers the requested timer steps`() {
        withGame(eventGame()) { driver ->
            val before = driver.start().screenVersion
            val body = json.parseToJsonElement(
                text(call(McpServer(driver), "tick", """{"count":3}""")),
            ).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            assertEquals(before + 3L * 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp load_save tool clicks the button and slot`() {
        withGame(eventGame(EventType.CLICK.value)) { driver ->
            val before = driver.start().screenVersion
            val body = json.parseToJsonElement(
                text(call(McpServer(driver), "load_save", """{"slot":2}""")),
            ).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            val pointer = body["pointer"]!!.jsonObject
            assertEquals(70, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(35, pointer["y"]!!.jsonPrimitive.int)
            assertEquals(before + 2L * 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp click defaults to the left button`() {
        withGame(eventGame(EventType.LEFT_CLICK.value)) { driver ->
            val before = driver.start().screenVersion
            val server = McpServer(driver)
            fun version(args: String): Long =
                json.parseToJsonElement(text(call(server, "click", args))).jsonObject["screenVersion"]!!.jsonPrimitive.long
            assertEquals(before + 64_000L, version("""{"x":10,"y":10}"""))
            assertEquals(before + 2L * 64_000L, version("""{"x":11,"y":10,"button":"left"}"""))
            assertEquals(before + 2L * 64_000L, version("""{"x":12,"y":10,"button":"right"}"""))
        }
    }

    @Test fun `mcp screenshot and frame hash answer while running`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val shot = call(server, "screenshot", "{}")["content"]!!.jsonArray[0].jsonObject
            assertEquals("image/png", shot["mimeType"]!!.jsonPrimitive.content)
            val png = Base64.getDecoder().decode(shot["data"]!!.jsonPrimitive.content)
            val image = ImageIO.read(ByteArrayInputStream(png))
            assertEquals(320, image.width)
            assertEquals(200, image.height)
            val hash = json.parseToJsonElement(text(call(server, "frame_hash", "{}"))).jsonObject["sha256"]!!
                .jsonPrimitive.content
            assertTrue(Regex("[0-9a-f]{64}").matches(hash))
        }
    }

    @Test fun `mcp world tools answer with no active party`() {
        withGame(eventGame()) { driver ->
            driver.start()
            val server = McpServer(driver)
            assertEquals("[]", text(call(server, "party", "{}")))
            assertEquals("[]", text(call(server, "entities", "{}")))
            assertEquals("[]", text(call(server, "inventory", "{}")))
            assertEquals("no active party", text(call(server, "ascii_map", "{}")))
        }
    }

    @Test fun `mcp save_list lists blank slots without a save directory`() {
        withGame(eventGame()) { driver ->
            driver.start()
            val slots = json.parseToJsonElement(
                text(call(McpServer(driver), "save_list", "{}")),
            ).jsonObject["slots"]!!.jsonArray
            assertEquals((1..12).toList(), slots.map { it.jsonObject["slot"]!!.jsonPrimitive.int })
            assertEquals(List(12) { "" }, slots.map { it.jsonObject["title"]!!.jsonPrimitive.content })
        }
    }

    @Test fun `mcp entities and ascii_map report synthetic party and entities`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val entities = json.parseToJsonElement(text(call(server, "entities", """{"radius":6}"""))).jsonArray
            assertEquals(listOf(1001, 1002), entities.map { it.jsonObject["index"]!!.jsonPrimitive.int })
            val map = text(call(server, "ascii_map", """{"radius":1}""")).lines()
            assertEquals("Level 0 party=(0,0) facing=^ radius=1", map[0])
            assertEquals(" 0 .^N", map[2])
        }
    }
}
