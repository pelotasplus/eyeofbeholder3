package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.events.EventType
import java.io.ByteArrayInputStream
import java.util.Base64
import kotlinx.serialization.json.Json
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


    @Test fun `mcp look combines synthetic state party and entities`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val body = json.parseToJsonElement(mcpText(mcpCall(McpServer(driver), "look", """{"radius":6}"""))).jsonObject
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

    @Test fun `mcp look with no active party returns state and empty lists`() {
        withGame(eventGame()) { driver ->
            assertEquals("running", driver.start().status)
            val body = json.parseToJsonElement(mcpText(mcpCall(McpServer(driver), "look", "{}"))).jsonObject
            assertEquals("running", body["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            assertEquals(emptyList(), body["members"]!!.jsonArray)
            assertEquals(emptyList(), body["entities"]!!.jsonArray)
        }
    }

    @Test fun `mcp inspect_object rejects a negative index`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val reply = mcpCall(McpServer(driver), "inspect_object", """{"index":-1}""")
            assertEquals(JsonPrimitive(true), reply["isError"])
            assertEquals("no live object at index -1", mcpText(reply))
        }
    }

    @Test fun `mcp cell_objects reports a game without a dungeon`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val reply = mcpCall(McpServer(driver), "cell_objects", """{"x":1,"y":2}""")
            assertEquals(JsonPrimitive(true), reply["isError"])
            assertEquals("no dungeon square at (1,2)", mcpText(reply))
        }
    }

    @Test fun `mcp start tool boots the synthetic game`() {
        withGame(eventGame()) { driver ->
            val body = json.parseToJsonElement(mcpText(mcpCall(McpServer(driver), "start", "{}"))).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            val pointer = body["pointer"]!!.jsonObject
            assertEquals(160, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(99, pointer["y"]!!.jsonPrimitive.int)
            assertEquals(0L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp click uses the right button only when asked`() {
        withGame(eventGame(EventType.RIGHT_CLICK.value)) { driver ->
            val before = driver.start().screenVersion
            val server = McpServer(driver)
            fun version(args: String): Long =
                json.parseToJsonElement(mcpText(mcpCall(server, "click", args))).jsonObject["screenVersion"]!!.jsonPrimitive.long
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
                mcpText(mcpCall(server, "step", """{"direction":"turn_right"}""")),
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
                mcpText(mcpCall(server, "keys", """{"keys":["Up","Down"]}""")),
            ).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            assertEquals(before + 2L * 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp move tool updates the pointer and delivers a move event`() {
        withGame(eventGame(EventType.MOUSEMOVE.value)) { driver ->
            val before = driver.start().screenVersion
            val body = json.parseToJsonElement(
                mcpText(mcpCall(McpServer(driver), "move", """{"x":12,"y":34}""")),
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
                mcpText(mcpCall(McpServer(driver), "tick", """{"count":3}""")),
            ).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            assertEquals(before + 3L * 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp load_save tool clicks the button and slot`() {
        withGame(eventGame(EventType.CLICK.value)) { driver ->
            val before = driver.start().screenVersion
            val body = json.parseToJsonElement(
                mcpText(mcpCall(McpServer(driver), "load_save", """{"slot":2}""")),
            ).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            val pointer = body["pointer"]!!.jsonObject
            assertEquals(70, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(28, pointer["y"]!!.jsonPrimitive.int)
            assertEquals(before + 2L * 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp click defaults to the left button`() {
        withGame(eventGame(EventType.LEFT_CLICK.value)) { driver ->
            val before = driver.start().screenVersion
            val server = McpServer(driver)
            fun version(args: String): Long =
                json.parseToJsonElement(mcpText(mcpCall(server, "click", args))).jsonObject["screenVersion"]!!.jsonPrimitive.long
            assertEquals(before + 64_000L, version("""{"x":10,"y":10}"""))
            assertEquals(before + 2L * 64_000L, version("""{"x":11,"y":10,"button":"left"}"""))
            assertEquals(before + 2L * 64_000L, version("""{"x":12,"y":10,"button":"right"}"""))
        }
    }

    @Test fun `mcp screenshot and frame hash answer while running`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val shot = mcpCall(server, "screenshot", "{}")["content"]!!.jsonArray[0].jsonObject
            assertEquals("image/png", shot["mimeType"]!!.jsonPrimitive.content)
            val png = Base64.getDecoder().decode(shot["data"]!!.jsonPrimitive.content)
            val image = ImageIO.read(ByteArrayInputStream(png))
            assertEquals(320, image.width)
            assertEquals(200, image.height)
            val hash = json.parseToJsonElement(mcpText(mcpCall(server, "frame_hash", "{}"))).jsonObject["sha256"]!!
                .jsonPrimitive.content
            assertTrue(Regex("[0-9a-f]{64}").matches(hash))
        }
    }

    @Test fun `mcp world tools answer with no active party`() {
        withGame(eventGame()) { driver ->
            driver.start()
            val server = McpServer(driver)
            assertEquals("[]", mcpText(mcpCall(server, "party", "{}")))
            assertEquals("[]", mcpText(mcpCall(server, "entities", "{}")))
            assertEquals("[]", mcpText(mcpCall(server, "inventory", "{}")))
            assertEquals("no active party", mcpText(mcpCall(server, "ascii_map", "{}")))
        }
    }

    @Test fun `mcp save_list lists blank slots without a save directory`() {
        withGame(eventGame()) { driver ->
            driver.start()
            val slots = json.parseToJsonElement(
                mcpText(mcpCall(McpServer(driver), "save_list", "{}")),
            ).jsonObject["slots"]!!.jsonArray
            assertEquals((1..12).toList(), slots.map { it.jsonObject["slot"]!!.jsonPrimitive.int })
            assertEquals(List(12) { "" }, slots.map { it.jsonObject["title"]!!.jsonPrimitive.content })
        }
    }

    @Test fun `mcp entities and ascii_map report synthetic party and entities`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val entities = json.parseToJsonElement(mcpText(mcpCall(server, "entities", """{"radius":6}"""))).jsonArray
            assertEquals(listOf(1001, 1002), entities.map { it.jsonObject["index"]!!.jsonPrimitive.int })
            val map = mcpText(mcpCall(server, "ascii_map", """{"radius":1}"""))
            assertEquals(
                "Level 0 party=(0,0) facing=^ radius=1\n-1 ...\n 0 .^N\n 1 ...\n",
                map,
            )
        }
    }

    @Test fun `mcp key tool delivers its key event`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val before = driver.start().screenVersion
            val body = json.parseToJsonElement(
                mcpText(mcpCall(McpServer(driver), "key", """{"key":"F1"}""")),
            ).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            assertEquals(before + 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp state tool reports the running synthetic state`() {
        withGame(eventGame()) { driver ->
            driver.start()
            val body = json.parseToJsonElement(mcpText(mcpCall(McpServer(driver), "state", "{}"))).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            val pointer = body["pointer"]!!.jsonObject
            assertEquals(160, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(99, pointer["y"]!!.jsonPrimitive.int)
            assertEquals(0L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp click treats a non-string button as the left default`() {
        withGame(eventGame(EventType.LEFT_CLICK.value)) { driver ->
            val before = driver.start().screenVersion
            val body = json.parseToJsonElement(
                mcpText(mcpCall(McpServer(driver), "click", """{"x":10,"y":10,"button":{}}""")),
            ).jsonObject
            assertEquals(before + 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp state formats known and unknown party facings`() {
        for ((facing, label) in listOf(0 to "N", 1 to "E", 2 to "S", 3 to "W", 9 to "9")) {
            withGame(partyGame(running = true, facing = facing)) { driver ->
                driver.start()
                val state = testJson.parseToJsonElement(mcpText(mcpCall(McpServer(driver), "state", "{}"))).jsonObject
                assertEquals(label, state["party"]!!.jsonObject["facing"]!!.jsonPrimitive.content, "facing $facing")
            }
        }
    }

    @Test fun `mcp walk_path reports an unknown direction`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val reply = mcpCall(McpServer(driver), "walk_path", """{"steps":["diagonal"]}""")
            assertEquals("true", reply["isError"]!!.jsonPrimitive.content)
            assertEquals("unknown direction: diagonal", mcpText(reply))
        }
    }

    @Test fun `mcp save_list lists the save directory titles while running`() {
        val directory = ("Hero Save\r\nSecond\r\n" + "\r\n".repeat(10)).encodeToByteArray()
        withGame(eventGame(), mapOf("SAVEGAME/SAVEGAME.DIR" to directory)) { driver ->
            driver.start()
            val slots = testJson.parseToJsonElement(
                mcpText(mcpCall(McpServer(driver), "save_list", "{}")),
            ).jsonObject["slots"]!!.jsonArray
            assertEquals((1..12).toList(), slots.map { it.jsonObject["slot"]!!.jsonPrimitive.int })
            assertEquals("Hero Save", slots[0].jsonObject["title"]!!.jsonPrimitive.content)
            assertEquals("Second", slots[1].jsonObject["title"]!!.jsonPrimitive.content)
            assertEquals(List(10) { "" }, slots.drop(2).map { it.jsonObject["title"]!!.jsonPrimitive.content })
        }
    }

    @Test fun `mcp click missing a coordinate reports an error without clicking`() {
        withGame(eventGame(EventType.LEFT_CLICK.value)) { driver ->
            val started = driver.start()
            val reply = mcpCall(McpServer(driver), "click", """{"x":10}""")
            assertEquals("true", reply["isError"]!!.jsonPrimitive.content)
            assertEquals("missing integer y", mcpText(reply))
            assertEquals(started.screenVersion, driver.state().screenVersion)
        }
    }

    @Test fun `mcp load_save invalid slot reports an error without clicking`() {
        withGame(eventGame(EventType.CLICK.value)) { driver ->
            val started = driver.start()
            for (slot in listOf(0, 13)) {
                val reply = mcpCall(McpServer(driver), "load_save", """{"slot":$slot}""")
                assertEquals("true", reply["isError"]!!.jsonPrimitive.content)
                assertEquals("slot must be in 1..12", mcpText(reply))
                assertEquals(started.screenVersion, driver.state().screenVersion)
            }
        }
    }

    @Test fun `mcp step rejects an invalid direction without a key event`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val started = driver.start()
            val reply = mcpCall(McpServer(driver), "step", """{"direction":"diagonal"}""")
            assertEquals("true", reply["isError"]!!.jsonPrimitive.content)
            assertEquals("unknown direction: diagonal", mcpText(reply))
            assertEquals(started.screenVersion, driver.state().screenVersion)
        }
    }

    @Test fun `mcp start tool replaces a running game`() {
        withGame(eventGame()) { driver ->
            driver.start()
            driver.tick(1)
            assertEquals(64_000L, driver.state().screenVersion)
            val server = McpServer(driver)
            val body = testJson.parseToJsonElement(mcpText(mcpCall(server, "start", "{}"))).jsonObject
            assertEquals("running", body["status"]!!.jsonPrimitive.content)
            assertEquals(0L, body["screenVersion"]!!.jsonPrimitive.long)
            val pointer = body["pointer"]!!.jsonObject
            assertEquals(160, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(99, pointer["y"]!!.jsonPrimitive.int)
            val state = testJson.parseToJsonElement(mcpText(mcpCall(server, "state", "{}"))).jsonObject
            assertEquals(body, state)
        }
    }

    @Test fun `mcp audio_log returns and clears recorded events while running`() {
        withGame(eventGame()) { driver ->
            driver.start()
            driver.recordAudio(AudioEvent("sample", 2, 11025))
            val server = McpServer(driver)
            val before = mcpText(mcpCall(server, "audio_log", "{}"))
            assertEquals("""[{"kind":"sample","bytes":2,"sampleRate":11025}]""", before)
            val cleared = mcpText(mcpCall(server, "audio_log", """{"clear":true}"""))
            assertEquals(before, cleared)
            assertEquals("[]", mcpText(mcpCall(server, "audio_log", "{}")))
        }
    }

    @Test fun `mcp entities clamps radius to zero and the party radius`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            fun indexes(radius: String): List<Int> =
                testJson.parseToJsonElement(mcpText(mcpCall(server, "entities", """{"radius":$radius}""")))
                    .jsonArray.map { it.jsonObject["index"]!!.jsonPrimitive.int }
            val zero = indexes("0")
            assertEquals(listOf(1001), zero)
            assertEquals(zero, indexes("-5"))
            assertEquals(listOf(1001, 1002), indexes("32"))
            assertEquals(indexes("32"), indexes("999"))
        }
    }

    @Test fun `mcp ascii_map clamps its radius`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            fun map(radius: String): String = mcpText(mcpCall(server, "ascii_map", """{"radius":$radius}"""))
            assertEquals(map("1"), map("0"))
            assertEquals(map("1"), map("-5"))
            assertEquals(map("31"), map("999"))
        }
    }

    @Test fun `mcp tick tool defaults to two timer steps`() {
        withGame(eventGame()) { driver ->
            val before = driver.start().screenVersion
            val body = testJson.parseToJsonElement(
                mcpText(mcpCall(McpServer(driver), "tick", "{}")),
            ).jsonObject
            assertEquals(before + 2L * 64_000L, body["screenVersion"]!!.jsonPrimitive.long)
        }
    }

    @Test fun `mcp walk_path with no steps reports running unblocked`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val body = testJson.parseToJsonElement(
                mcpText(mcpCall(McpServer(driver), "walk_path", """{"steps":[]}""")),
            ).jsonObject
            assertEquals(0, body["completed"]!!.jsonPrimitive.int)
            assertEquals("false", body["blocked"]!!.jsonPrimitive.content)
            assertEquals("running", body["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        }
    }
}
