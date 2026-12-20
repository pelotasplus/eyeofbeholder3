package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.junit.jupiter.api.parallel.Isolated
import java.io.ByteArrayInputStream
import java.io.File
import java.io.PrintStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Duration
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Isolated
class McpServerTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val gameDir = File("../EOB3")

    private fun call(server: McpServer, id: Int, method: String, params: String = "{}") =
        json.parseToJsonElement(
            server.handle("""{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}""")!!,
        ).jsonObject

    private fun toolCall(server: McpServer, id: Int, name: String, args: String = "{}") =
        call(server, id, "tools/call", """{"name":"$name","arguments":$args}""")["result"]!!.jsonObject

    private fun withRes(prefix: String, resources: Map<Int, ByteArray>, block: (GameDriver) -> Unit) {
        val dir = Files.createTempDirectory(prefix).toFile()
        try {
            File(dir, "EYE.RES").writeBytes(testBuildRes(resources))
            GameDriver(dir).use(block)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `initialize, ping and tools list work without game data`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val init = call(server, 1, "initialize", """{"protocolVersion":"2024-11-05"}""")
            assertEquals("eob3-agent", init["result"]!!.jsonObject["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
            assertEquals("0.1", init["result"]!!.jsonObject["serverInfo"]!!.jsonObject["version"]!!.jsonPrimitive.content)
            assertEquals(
                "false",
                init["result"]!!.jsonObject["capabilities"]!!.jsonObject["tools"]!!.jsonObject["listChanged"]!!
                    .jsonPrimitive.content,
            )

            val ping = call(server, 2, "ping")
            assertNotNull(ping["result"])
            assertEquals(0, ping["result"]!!.jsonObject.size)

            val list = call(server, 3, "tools/list")["result"]!!.jsonObject["tools"]!!.jsonArray
            val names = list.map { it.jsonObject["name"]!!.jsonPrimitive.content }.toSet()
            assertEquals(list.size, names.size)
            assertEquals(
                setOf(
                    "start", "state", "screenshot", "frame_hash", "move", "click", "key", "keys", "tick",
                    "save_list", "party", "entities", "look", "step", "walk_path", "inventory", "ascii_map",
                    "audio_log", "load_save", "inspect_object", "list_objects", "cell_objects",
                ),
                names,
            )
            var arrayProps = 0
            for (entry in list) {
                val props = entry.jsonObject["inputSchema"]!!.jsonObject["properties"]!!.jsonObject
                for ((propName, prop) in props) {
                    val schema = prop.jsonObject
                    if (schema["type"]!!.jsonPrimitive.content == "array") {
                        arrayProps++
                        assertEquals(
                            "string",
                            schema["items"]!!.jsonObject["type"]!!.jsonPrimitive.content,
                            "${entry.jsonObject["name"]!!.jsonPrimitive.content}.$propName",
                        )
                    }
                }
            }
            assertEquals(2, arrayProps)
        }
    }

    @Test fun `initialize returns instructions that mention start`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val instructions = call(server, 1, "initialize")["result"]!!.jsonObject["instructions"]!!
                .jsonPrimitive.content
            assertTrue(instructions.contains("`start`"), instructions)
        }
    }

    @Test fun `initialize negotiates a supported protocol and rejects malformed params safely`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val unsupported = call(server, 1, "initialize", """{"protocolVersion":"2099-01-01"}""")
            assertEquals(
                "2024-11-05",
                unsupported["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
            )
            val supported = call(server, 2, "initialize", """{"protocolVersion":"2024-11-05"}""")
            assertEquals(
                "2024-11-05",
                supported["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
            )
            val fallback = call(server, 3, "initialize")
            assertEquals(
                "2024-11-05",
                fallback["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
            )
            val nullParams = call(server, 4, "initialize", "null")
            assertEquals(
                "2024-11-05",
                nullParams["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
            )
            val badCall = call(server, 5, "tools/call", "null")
            assertEquals(-32602, badCall["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
            val arrayCall = call(server, 6, "tools/call", "[]")
            assertEquals(-32602, arrayCall["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
            val arrayInit = call(server, 7, "initialize", "[]")
            assertEquals(
                "2024-11-05",
                arrayInit["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
            )
        }
    }

    @Test fun `tool schemas describe every tool and list their required arguments`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val list = call(server, 1, "tools/list")["result"]!!.jsonObject["tools"]!!.jsonArray
            val required = mapOf(
                "move" to listOf("x", "y"), "click" to listOf("x", "y"),
                "key" to listOf("key"), "keys" to listOf("keys"),
                "step" to listOf("direction"), "walk_path" to listOf("steps"),
                "inspect_object" to listOf("index"),
                "cell_objects" to listOf("x", "y"),
            )
            for (entry in list) {
                val tool = entry.jsonObject
                val name = tool["name"]!!.jsonPrimitive.content
                assertTrue(tool["description"]!!.jsonPrimitive.content.isNotBlank(), name)
                val schema = tool["inputSchema"]!!.jsonObject
                assertEquals("object", schema["type"]!!.jsonPrimitive.content, name)
                val listed = schema["required"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList()
                assertEquals(required[name] ?: emptyList(), listed, name)
            }
        }
    }

    @Test fun `every tool property schema has a type and description`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val list = call(server, 1, "tools/list")["result"]!!.jsonObject["tools"]!!.jsonArray
            var count = 0
            for (entry in list) {
                val toolName = entry.jsonObject["name"]!!.jsonPrimitive.content
                val props = entry.jsonObject["inputSchema"]!!.jsonObject["properties"]!!.jsonObject
                for ((propName, prop) in props) {
                    count++
                    val schema = prop.jsonObject
                    val type = schema["type"]!!.jsonPrimitive.content
                    assertTrue(type in setOf("integer", "string", "array", "boolean"), "$toolName.$propName $type")
                    assertTrue(
                        schema["description"]!!.jsonPrimitive.content.isNotBlank(),
                        "$toolName.$propName",
                    )
                }
            }
            assertTrue(count > 10, "only $count properties")
        }
    }

    @Test fun `initialize tolerates non-string protocolVersion values`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            for ((i, params) in listOf(
                """{"protocolVersion":123}""",
                """{"protocolVersion":null}""",
                """{"protocolVersion":true}""",
            ).withIndex()) {
                val response = call(server, i + 1, "initialize", params)
                assertEquals(
                    "2024-11-05",
                    response["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content,
                )
            }
        }
    }

    @Test fun `requests without an id get no response`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            assertEquals(null, server.handle("""{"jsonrpc":"2.0","method":"initialize","params":{}}"""))
            assertEquals(null, server.handle("""{"jsonrpc":"2.0","method":"no/such"}"""))
        }
    }

    @Test fun `driver state before start is idle and closing twice is safe`() {
        val driver = GameDriver(gameDir)
        val before = driver.state()
        assertEquals("idle", before.status)
        assertEquals("call start first", before.detail)
        driver.close()
        driver.close()
    }

    @Test fun `start tool reports a missing EYE RES as an error`() {
        val empty = Files.createTempDirectory("eob3-no-game").toFile()
        try {
            GameDriver(empty).use { driver ->
                val server = McpServer(driver)
                val result = toolCall(server, 1, "start")
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean())
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals("EYE.RES not found at ${File(empty, "EYE.RES").absolutePath}", text)
                assertEquals("idle", driver.state().status)
            }
        } finally {
            empty.deleteRecursively()
        }
    }

    @Test fun `start tool reports a malformed EYE RES as an error`() {
        val bad = Files.createTempDirectory("eob3-bad-game").toFile()
        try {
            File(bad, "EYE.RES").writeBytes(byteArrayOf(1, 2, 3))
            GameDriver(bad).use { driver ->
                val server = McpServer(driver)
                val result = toolCall(server, 1, "start")
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean())
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals("EYE.RES: needs 36 bytes at 0, has 3", text)
                assertEquals("idle", driver.state().status)
            }
        } finally {
            bad.deleteRecursively()
        }
    }

    @Test fun `start returns a faulted state without a start program`() {
        withRes("eob3-no-start", mapOf(
            ResFile.ROED to testDictionary(emptyList()),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
        )) { driver ->
            val state = assertTimeoutPreemptively(Duration.ofSeconds(5)) { driver.start() }
            assertEquals("faulted", state.status)
            assertEquals("the game has no program named start", state.detail)
        }
    }

    @Test fun `start returns a faulted state for a malformed start program`() {
        withRes("eob3-bad-start", mapOf(
            ResFile.ROED to testDictionary(listOf("start" to "10")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            10 to ByteArray(3),
        )) { driver ->
            val state = assertTimeoutPreemptively(Duration.ofSeconds(5)) { driver.start() }
            assertEquals("faulted", state.status)
            assertEquals("program 10: needs 4 bytes at 2, has 3", state.detail)
        }
    }

    @Test fun `start returns a faulted state when the game name table is missing`() {
        val bad = Files.createTempDirectory("eob3-no-names").toFile()
        try {
            File(bad, "EYE.RES").writeBytes(testBuildRes(mapOf(10 to ByteArray(14))))
            GameDriver(bad).use { driver ->
                val state = assertTimeoutPreemptively(Duration.ofSeconds(5)) { driver.start() }
                assertEquals("faulted", state.status)
                assertEquals("EYE.RES: has no name table (resource 0)", state.detail)
            }
        } finally {
            bad.deleteRecursively()
        }
    }

    @Test fun `state tool reports the idle pointer and screen version before start`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val text = toolCall(server, 1, "state")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val body = json.parseToJsonElement(text).jsonObject
            assertEquals("idle", body["status"]!!.jsonPrimitive.content)
            assertEquals("call start first", body["detail"]!!.jsonPrimitive.content)
            val pointer = body["pointer"]!!.jsonObject
            assertEquals(0, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(0, pointer["y"]!!.jsonPrimitive.int)
            assertFalse(pointer["visible"]!!.jsonPrimitive.boolean)
            assertEquals(0, body["screenVersion"]!!.jsonPrimitive.int)
            assertFalse("party" in body)
        }
    }

    @Test fun `world tools report not started before start`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            for ((i, name) in listOf("look", "inventory", "party", "entities", "ascii_map").withIndex()) {
                val result = toolCall(server, i + 1, name)
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean(), name)
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals("game not started; call start first", text, name)
            }
        }
    }

    @Test fun `gameplay tools report not started before start and walk path blocks`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val cases = listOf(
                "move" to """{"x":1,"y":2}""",
                "click" to """{"x":1,"y":2}""",
                "key" to """{"key":"Down"}""",
                "tick" to """{"count":1}""",
                "save_list" to "{}",
                "screenshot" to "{}",
                "frame_hash" to "{}",
                "inspect_object" to """{"index":0}""",
                "list_objects" to "{}",
                "cell_objects" to """{"x":0,"y":0}""",
                "load_save" to """{"slot":1}""",
                "step" to """{"direction":"forward"}""",
            )
            for ((i, case) in cases.withIndex()) {
                val (name, args) = case
                val result = toolCall(server, i + 1, name, args)
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean(), name)
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals("game not started; call start first", text, name)
            }
            val walk = toolCall(server, 20, "walk_path", """{"steps":["forward"]}""")
            val body = json.parseToJsonElement(
                walk["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(0, body["completed"]!!.jsonPrimitive.int)
            assertTrue(body["blocked"]!!.jsonPrimitive.boolean)
            assertEquals("idle", body["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)

            val keys = toolCall(server, 21, "keys", """{"keys":["c"]}""")
            assertNull(keys["isError"])
            val keysBody = json.parseToJsonElement(
                keys["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("idle", keysBody["status"]!!.jsonPrimitive.content)
            val audio = toolCall(server, 22, "audio_log")
            assertNull(audio["isError"])
            assertTrue(
                json.parseToJsonElement(
                    audio["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
                ).jsonArray.isEmpty(),
            )
            val clear = toolCall(server, 23, "audio_log", """{"clear":true}""")
            assertNull(clear["isError"])
            assertTrue(
                json.parseToJsonElement(
                    clear["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
                ).jsonArray.isEmpty(),
            )
        }
    }

    @Test fun `step accepts every direction alias before start`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val aliases = listOf(
                "forward", "f", "up", "back", "backward", "b", "down",
                "left", "strafe_left", "l", "right", "strafe_right", "r",
                "turn_left", "tl", "turn_right", "tr",
            )
            val keys = mapOf(
                "forward" to "up", "f" to "up", "up" to "up",
                "back" to "down", "backward" to "down", "b" to "down", "down" to "down",
                "left" to "left", "strafe_left" to "left", "l" to "left",
                "right" to "right", "strafe_right" to "right", "r" to "right",
                "turn_left" to "home", "tl" to "home",
                "turn_right" to "pageup", "tr" to "pageup",
            )
            for ((i, direction) in aliases.withIndex()) {
                assertEquals(keys[direction], GameDriver.directionKey(direction), direction)
                val result = toolCall(server, i + 1, "step", """{"direction":"$direction"}""")
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean(), direction)
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals("game not started; call start first", text, direction)
            }
        }
    }

    @Test fun `load_save tool reports invalid slots`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            for ((i, slot) in listOf(-1, 0, 13).withIndex()) {
                val result = toolCall(server, i + 1, "load_save", """{"slot":$slot}""")
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean())
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals("slot must be in 1..12", text)
            }
        }
    }

    @Test fun `audioLog clear returns recorded events and then empties`() {
        GameDriver(gameDir).use { driver ->
            driver.recordAudio(AudioEvent("sample", 3, 11025))
            driver.recordAudio(AudioEvent("sequence", 5))
            assertEquals(
                listOf(AudioEvent("sample", 3, 11025), AudioEvent("sequence", 5)),
                driver.audioLog(clear = true),
            )
            assertEquals(emptyList(), driver.audioLog())
        }
    }

    @Test fun `audioLog returns a snapshot of the recorded events`() {
        GameDriver(gameDir).use { driver ->
            driver.recordAudio(AudioEvent("sample", 1))
            val snapshot = driver.audioLog()
            driver.recordAudio(AudioEvent("sequence", 2))
            assertEquals(listOf(AudioEvent("sample", 1)), snapshot)
            assertEquals(2, driver.audioLog().size)
        }
    }

    @Test fun `audio_log tool includes sample rate only for samples`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            driver.recordAudio(AudioEvent("sample", 3, 11025))
            driver.recordAudio(AudioEvent("sequence", 5))
            val text = toolCall(server, 1, "audio_log")["content"]!!.jsonArray[0].jsonObject["text"]!!
                .jsonPrimitive.content
            assertEquals(
                json.parseToJsonElement("""[{"kind":"sample","bytes":3,"sampleRate":11025},{"kind":"sequence","bytes":5}]"""),
                json.parseToJsonElement(text),
            )
        }
    }

    @Test fun `audioLog keeps only the newest 64 events`() {
        GameDriver(gameDir).use { driver ->
            for (i in 0 until 66) driver.recordAudio(AudioEvent("sample", i))
            val log = driver.audioLog()
            assertEquals(64, log.size)
            assertEquals(2, log.first().bytes)
            assertEquals(65, log.last().bytes)
        }
    }

    @Test fun `driver rejects invalid save slots and step directions`() {
        GameDriver(gameDir).use { driver ->
            val low = assertFailsWith<IllegalArgumentException> { driver.loadSave(0) }
            assertEquals("slot must be in 1..12", low.message)
            val high = assertFailsWith<IllegalArgumentException> { driver.loadSave(13) }
            assertEquals("slot must be in 1..12", high.message)
            val badDir = assertFailsWith<IllegalArgumentException> { driver.step("diagonal") }
            assertEquals("unknown direction: diagonal", badDir.message)
        }
    }

    @Test fun `directionKey ignores case and rejects unknown directions`() {
        assertEquals("up", GameDriver.directionKey("FORWARD"))
        assertEquals("home", GameDriver.directionKey("Turn_Left"))
        assertEquals("right", GameDriver.directionKey("STRAFE_RIGHT"))
        val err = assertFailsWith<IllegalArgumentException> { GameDriver.directionKey("Backward_Left") }
        assertEquals("unknown direction: Backward_Left", err.message)
    }

    @Test fun `driver walkPath and keys accept empty sequences`() {
        GameDriver(gameDir).use { driver ->
            val walk = driver.walkPath(emptyList())
            assertEquals(0, walk.completed)
            assertFalse(walk.blocked)
            assertEquals("idle", walk.state.status)
            assertEquals("idle", driver.keys(emptyList()).status)
        }
    }

    @Test fun `keys stops on a non-running state before parsing later keys`() {
        GameDriver(gameDir).use { driver ->
            val result = driver.keys(listOf("NotAKey", "Escape"))
            assertEquals("idle", result.status)
            assertEquals("call start first", result.detail)
        }
    }

    @Test fun `tools call treats non-object arguments as empty`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            for ((i, arg) in listOf("[]", "null", "\"x\"", "42", "true").withIndex()) {
                val params = """{"name":"state","arguments":$arg}"""
                val response = call(server, i + 1, "tools/call", params)
                val result = response["result"]!!.jsonObject
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals("idle", json.parseToJsonElement(text).jsonObject["status"]!!.jsonPrimitive.content)
            }
            val move = call(server, 3, "tools/call", """{"name":"move","arguments":[]}""")["result"]!!.jsonObject
            assertTrue(move["isError"]!!.jsonPrimitive.content.toBoolean())
            val moveText = move["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertEquals("missing integer x", moveText)
        }
    }

    @Test fun `tools call without an arguments object defaults to empty`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val result = call(server, 1, "tools/call", """{"name":"state"}""")["result"]!!.jsonObject
            val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertEquals("idle", json.parseToJsonElement(text).jsonObject["status"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `protocol errors, notifications and unknown tools are handled`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)

            assertEquals(null, server.handle("""{"jsonrpc":"2.0","method":"ping"}"""))
            assertEquals(null, server.handle("   "))

            val parse = json.parseToJsonElement(server.handle("{not json")!!).jsonObject
            assertEquals(-32700, parse["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

            val unknownMethod = call(server, 1, "no/such")
            assertEquals(-32601, unknownMethod["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)

            val unknownTool = toolCall(server, 2, "no_such_tool")
            assertTrue(unknownTool["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "unknown tool: no_such_tool",
                unknownTool["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )

            val missingArg = toolCall(server, 3, "click", """{"x":1}""")
            assertTrue(missingArg["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "missing integer y",
                missingArg["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
        }
    }

    @Test fun `valid JSON that is not an object reports not JSON`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            for ((i, line) in listOf("[1,2]", "\"text\"", "42", "true", "null").withIndex()) {
                val reply = json.parseToJsonElement(server.handle(line)!!).jsonObject
                assertEquals("not JSON", reply["error"]!!.jsonObject["message"]!!.jsonPrimitive.content, line)
                assertEquals(JsonNull, reply["id"], line)
            }
        }
    }

    @Test fun `protocol errors carry their reason messages`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val parse = json.parseToJsonElement(server.handle("{not json")!!).jsonObject
            assertEquals("not JSON", parse["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)

            val unknownMethod = call(server, 1, "no/such")
            assertEquals("no such method", unknownMethod["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)

            val badParams = call(server, 2, "tools/call", "null")
            assertEquals("params must be an object", badParams["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)

            val badArrayParams = call(server, 3, "tools/call", "[]")
            assertEquals("params must be an object", badArrayParams["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `non-string method is method not found and keeps the id`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            for ((i, methodValue) in listOf("42", "true", "null", "{}").withIndex()) {
                val reply = json.parseToJsonElement(
                    server.handle("""{"jsonrpc":"2.0","id":"r$i","method":$methodValue}""")!!,
                ).jsonObject
                assertEquals(-32601, reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.int, methodValue)
                assertEquals("r$i", reply["id"]!!.jsonPrimitive.content, methodValue)
            }
        }
    }

    @Test fun `a request without a method returns method not found and keeps the id`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val reply = json.parseToJsonElement(server.handle("""{"jsonrpc":"2.0","id":7}""")!!).jsonObject
            assertEquals(-32601, reply["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
            assertEquals("no such method", reply["error"]!!.jsonObject["message"]!!.jsonPrimitive.content)
            assertEquals(7, reply["id"]!!.jsonPrimitive.int)
            assertFalse(reply["id"]!!.jsonPrimitive.isString)
        }
    }

    @Test fun `responses preserve string and explicit null ids`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val stringReply = json.parseToJsonElement(
                server.handle("""{"jsonrpc":"2.0","id":"req-1","method":"ping"}""")!!,
            ).jsonObject
            val stringId = stringReply["id"]!!.jsonPrimitive
            assertTrue(stringId.isString)
            assertEquals("req-1", stringId.content)
            assertNotNull(stringReply["result"])

            val nullReply = json.parseToJsonElement(
                server.handle("""{"jsonrpc":"2.0","id":null,"method":"ping"}""")!!,
            ).jsonObject
            assertTrue(nullReply["id"] is JsonNull)
            assertNotNull(nullReply["result"])
        }
    }

    @Test fun `tools call with a numeric name reports unknown tool`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val result = call(server, 1, "tools/call", """{"name":42}""")["result"]!!.jsonObject
            assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean())
            val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertEquals("unknown tool: 42", text)
        }
    }

    @Test fun `tools call without params returns invalid params`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val response = json.parseToJsonElement(
                server.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call"}""")!!,
            ).jsonObject
            assertEquals(-32602, response["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
        }
    }

    @Test fun `tools call without a tool name reports unknown tool`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val result = call(server, 1, "tools/call", "{}")["result"]!!.jsonObject
            assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean())
            val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertEquals("unknown tool: ", text)
        }
    }

    @Test fun `tools with missing arguments report the missing argument`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val cases = listOf(
                Triple("move", """{"y":2}""", "missing integer x"),
                Triple("move", """{"x":1}""", "missing integer y"),
                Triple("click", """{"y":2}""", "missing integer x"),
                Triple("click", """{"x":1}""", "missing integer y"),
                Triple("key", "{}", "missing string key"),
                Triple("keys", "{}", "missing string array keys"),
                Triple("step", "{}", "missing string direction"),
                Triple("walk_path", "{}", "missing string array steps"),
                Triple("inspect_object", "{}", "missing integer index"),
                Triple("cell_objects", """{"y":0}""", "missing integer x"),
                Triple("cell_objects", """{"x":0}""", "missing integer y"),
            )
            for ((i, case) in cases.withIndex()) {
                val (name, args, expected) = case
                val result = toolCall(server, i + 1, name, args)
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean(), name)
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals(expected, text, name)
            }
        }
    }

    @Test fun `keys with a non-array or non-string argument reports an error`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val nonArray = toolCall(server, 1, "keys", """{"keys":5}""")
            assertTrue(nonArray["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "missing string array keys",
                nonArray["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
            for ((i, element) in listOf("5", "true", "null", "{}", "[]").withIndex()) {
                val nonString = toolCall(server, i + 2, "keys", """{"keys":["Escape",$element]}""")
                assertTrue(nonString["isError"]!!.jsonPrimitive.content.toBoolean(), element)
                assertEquals(
                    "keys must be strings",
                    nonString["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
                    element,
                )
            }
        }
    }

    @Test fun `click tolerates a non-string button argument`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            for ((i, arg) in listOf("{}", "[]", "true").withIndex()) {
                val result = toolCall(server, i + 1, "click", """{"x":1,"y":2,"button":$arg}""")
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean(), arg)
                assertEquals(
                    "game not started; call start first",
                    result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
                    arg,
                )
            }
        }
    }

    @Test fun `inventory and audio_log tolerate non-primitive arguments`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val inventory = toolCall(server, 1, "inventory", """{"slot":{}}""")
            assertTrue(inventory["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "game not started; call start first",
                inventory["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
            val audio = toolCall(server, 2, "audio_log", """{"clear":{}}""")
            assertNull(audio["isError"])
            assertTrue(
                json.parseToJsonElement(
                    audio["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
                ).jsonArray.isEmpty(),
            )
        }
    }

    @Test fun `optional numeric arguments ignore non-primitive values`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val cases = listOf(
                "tick" to """{"count":{}}""",
                "entities" to """{"radius":[]}""",
                "look" to """{"radius":{}}""",
                "ascii_map" to """{"radius":[]}""",
                "load_save" to """{"slot":{}}""",
                "list_objects" to """{"from":{},"to":[]}""",
            )
            for ((i, case) in cases.withIndex()) {
                val (name, args) = case
                val result = toolCall(server, i + 1, name, args)
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean(), name)
                assertEquals(
                    "game not started; call start first",
                    result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
                    name,
                )
            }
        }
    }

    @Test fun `key and step reject non-string arguments`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val cases = listOf(
                Triple("key", """{"key":{}}""", "missing string key"),
                Triple("key", """{"key":5}""", "missing string key"),
                Triple("step", """{"direction":true}""", "missing string direction"),
                Triple("step", """{"direction":[]}""", "missing string direction"),
            )
            for ((i, case) in cases.withIndex()) {
                val (name, args, expected) = case
                val result = toolCall(server, i + 1, name, args)
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean(), name)
                assertEquals(
                    expected,
                    result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
                    "$name $args",
                )
            }
        }
    }

    @Test fun `keys with an empty list before start reports idle`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val result = toolCall(server, 1, "keys", """{"keys":[]}""")
            assertNull(result["isError"])
            val body = json.parseToJsonElement(
                result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("idle", body["status"]!!.jsonPrimitive.content)
            assertEquals("call start first", body["detail"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `walk_path with empty steps before start reports idle not blocked`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val result = toolCall(server, 1, "walk_path", """{"steps":[]}""")
            assertNull(result["isError"])
            val body = json.parseToJsonElement(
                result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(0, body["completed"]!!.jsonPrimitive.int)
            assertFalse(body["blocked"]!!.jsonPrimitive.content.toBoolean())
            assertEquals("idle", body["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `walk_path with a non-array or non-string argument reports an error`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val nonArray = toolCall(server, 1, "walk_path", """{"steps":"forward"}""")
            assertTrue(nonArray["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "missing string array steps",
                nonArray["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
            for ((i, element) in listOf("5", "true", "null", "{}", "[]").withIndex()) {
                val nonString = toolCall(server, i + 2, "walk_path", """{"steps":["forward",$element]}""")
                assertTrue(nonString["isError"]!!.jsonPrimitive.content.toBoolean(), element)
                assertEquals(
                    "steps must be strings",
                    nonString["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
                    element,
                )
            }
        }
    }

    @Test fun `non-integer coordinates are rejected as missing`() {
        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)
            val cases = listOf(
                Triple("move", """{"x":"ten","y":2}""", "missing integer x"),
                Triple("move", """{"x":1,"y":true}""", "missing integer y"),
                Triple("click", """{"x":null,"y":2}""", "missing integer x"),
                Triple("move", """{"x":{},"y":2}""", "missing integer x"),
                Triple("move", """{"x":"5","y":2}""", "missing integer x"),
                Triple("click", """{"x":1,"y":[]}""", "missing integer y"),
                Triple("inspect_object", """{"index":{}}""", "missing integer index"),
                Triple("move", """{"x":1.5,"y":2}""", "missing integer x"),
                Triple("click", """{"x":1,"y":999999999999999999999}""", "missing integer y"),
            )
            for ((i, case) in cases.withIndex()) {
                val (name, args, expected) = case
                val result = toolCall(server, i + 1, name, args)
                assertTrue(result["isError"]!!.jsonPrimitive.content.toBoolean(), name)
                val text = result["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                assertEquals(expected, text, name)
            }
        }
    }

    @Test fun `parseBiosKey maps named keys, ASCII characters and rejects unknown names`() {
        assertEquals(0x1C0D, GameDriver.parseBiosKey("Enter"))
        assertEquals(0x5000, GameDriver.parseBiosKey("Down"))
        assertEquals(0x3B00, GameDriver.parseBiosKey("F1"))
        assertEquals(0x63, GameDriver.parseBiosKey("c"))
        assertEquals(null, GameDriver.parseBiosKey("NotAKey"))
        assertEquals(null, GameDriver.parseBiosKey("ab"))
    }

    @Test fun `parseBiosKey accepts aliases, function keys and uppercase letters`() {
        assertEquals(0x1C0D, GameDriver.parseBiosKey("Return"))
        assertEquals(0x1C0D, GameDriver.parseBiosKey("ENTER"))
        assertEquals(0x011B, GameDriver.parseBiosKey("Esc"))
        assertEquals(0x4900, GameDriver.parseBiosKey("pgup"))
        assertEquals(0x5100, GameDriver.parseBiosKey("PgDn"))
        assertEquals(0x4400, GameDriver.parseBiosKey("f10"))
        assertEquals('A'.code, GameDriver.parseBiosKey("A"))
        assertEquals('a'.code, GameDriver.parseBiosKey("a"))
        assertEquals(null, GameDriver.parseBiosKey(""))
    }

    @Test fun `parseBiosKey maps every named key and function key`() {
        val expected = mapOf(
            "enter" to 0x1C0D, "return" to 0x1C0D, "escape" to 0x011B, "esc" to 0x011B,
            "backspace" to 0x0E08, "tab" to 0x0F09, "space" to 0x3920,
            "up" to 0x4800, "down" to 0x5000, "left" to 0x4B00, "right" to 0x4D00,
            "home" to 0x4700, "end" to 0x4F00,
            "pageup" to 0x4900, "pgup" to 0x4900, "pagedown" to 0x5100, "pgdn" to 0x5100,
        )
        for ((name, code) in expected) assertEquals(code, GameDriver.parseBiosKey(name), name)
        for (i in 0 until 10) {
            assertEquals(0x3B00 + (i shl 8), GameDriver.parseBiosKey("f${i + 1}"), "f${i + 1}")
        }
        assertEquals(0x3B00, GameDriver.parseBiosKey("F1"))
        assertNull(GameDriver.parseBiosKey("f11"))
        assertNull(GameDriver.parseBiosKey("f12"))
    }

    @Test fun `parseBiosKey accepts printable ASCII and rejects control or non-ASCII chars`() {
        assertEquals(' '.code, GameDriver.parseBiosKey(" "))
        assertEquals('~'.code, GameDriver.parseBiosKey("~"))
        assertNull(GameDriver.parseBiosKey("\n"))
        assertNull(GameDriver.parseBiosKey("\u001F"))
        assertNull(GameDriver.parseBiosKey("\u007F"))
        assertNull(GameDriver.parseBiosKey("é"))
        assertNull(GameDriver.parseBiosKey("ab"))
    }

    @Test fun `agent can boot, take a PNG screenshot, load Quick Start Party, read party state and walk forward`() {
        assumeTrue(File(gameDir, "EYE.RES").isFile, "game data not staged")

        GameDriver(gameDir).use { driver ->
            val server = McpServer(driver)

            val started = json.parseToJsonElement(
                toolCall(server, 1, "start")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("running", started["status"]!!.jsonPrimitive.content)

            val state = json.parseToJsonElement(
                toolCall(server, 100, "state")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("running", state["status"]!!.jsonPrimitive.content)
            val moved = json.parseToJsonElement(
                toolCall(server, 101, "move", """{"x":12,"y":34}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("running", moved["status"]!!.jsonPrimitive.content)
            val stateAfterMove = json.parseToJsonElement(
                toolCall(server, 104, "state")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            val pointer = stateAfterMove["pointer"]!!.jsonObject
            assertEquals(12, pointer["x"]!!.jsonPrimitive.int)
            assertEquals(34, pointer["y"]!!.jsonPrimitive.int)

            // Screenshot returns a valid PNG
            val shot = toolCall(server, 2, "screenshot")["content"]!!.jsonArray[0].jsonObject
            assertEquals("image", shot["type"]!!.jsonPrimitive.content)
            assertEquals("image/png", shot["mimeType"]!!.jsonPrimitive.content)
            val pngBytes = Base64.getDecoder().decode(shot["data"]!!.jsonPrimitive.content)
            assertEquals(0x89.toByte(), pngBytes[0])
            assertEquals('P'.code.toByte(), pngBytes[1])
            assertEquals('N'.code.toByte(), pngBytes[2])
            assertEquals('G'.code.toByte(), pngBytes[3])
            val pngImage = ImageIO.read(ByteArrayInputStream(pngBytes))
            assertEquals(320, pngImage.width)
            assertEquals(200, pngImage.height)

            // Click Continue the Quest -> Restore Game menu
            toolCall(server, 3, "click", """{"x":159,"y":121}""")

            // Check save_list
            val saves = json.parseToJsonElement(
                toolCall(server, 4, "save_list")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject["slots"]!!.jsonArray
            assertEquals(12, saves.size)
            assertEquals((1..12).toList(), saves.map { it.jsonObject["slot"]!!.jsonPrimitive.int })
            assertEquals("Quick Start Party", saves[0].jsonObject["title"]!!.jsonPrimitive.content)

            // Click Quick Start Party -> Level 3 (graveyard)
            val loaded = json.parseToJsonElement(
                toolCall(server, 5, "click", """{"x":70,"y":21}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            val partyBefore = loaded["party"]!!.jsonObject
            assertEquals(3, partyBefore["level"]!!.jsonPrimitive.int)
            assertEquals("E", partyBefore["facing"]!!.jsonPrimitive.content)
            val xBefore = partyBefore["x"]!!.jsonPrimitive.int
            val yBefore = partyBefore["y"]!!.jsonPrimitive.int

            val partyTool = json.parseToJsonElement(
                toolCall(server, 102, "party")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(4, partyTool.size)
            assertTrue(partyTool.all { it.jsonObject["name"]!!.jsonPrimitive.content.isNotBlank() })

            val ticked = json.parseToJsonElement(
                toolCall(server, 107, "tick", """{"count":1}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("running", ticked["status"]!!.jsonPrimitive.content)
            val defaultTick = json.parseToJsonElement(
                toolCall(server, 108, "tick")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("running", defaultTick["status"]!!.jsonPrimitive.content)

            // Click forward arrow -> party coordinates change
            val stepped = json.parseToJsonElement(
                toolCall(server, 6, "step", """{"direction":"forward"}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            val partyAfter = stepped["party"]!!.jsonObject
            assertEquals(3, partyAfter["level"]!!.jsonPrimitive.int)
            assertNotEquals(xBefore to yBefore, partyAfter["x"]!!.jsonPrimitive.int to partyAfter["y"]!!.jsonPrimitive.int)

            // Turn right -> facing changes
            val facingBefore = partyAfter["facing"]!!.jsonPrimitive.content
            val turned = json.parseToJsonElement(
                toolCall(server, 7, "step", """{"direction":"turn_right"}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertNotEquals(facingBefore, turned["party"]!!.jsonObject["facing"]!!.jsonPrimitive.content)

            // Look returns live party roster (4 Quick Start PCs with names and HP) and nearby entities
            val looked = json.parseToJsonElement(
                toolCall(server, 8, "look", """{"radius":6}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("running", looked["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            val members = looked["members"]!!.jsonArray
            assertEquals(4, members.size)
            assertTrue(members.all { it.jsonObject["name"]!!.jsonPrimitive.content.isNotBlank() })
            assertTrue(members.all { it.jsonObject["hp"]!!.jsonPrimitive.int > 0 })
            assertEquals(partyTool, members)
            assertTrue(looked["entities"]!!.jsonArray.isNotEmpty())
            val entitiesTool = json.parseToJsonElement(
                toolCall(server, 103, "entities", """{"radius":6}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(looked["entities"]!!.jsonArray, entitiesTool)
            val entitiesDefault = json.parseToJsonElement(
                toolCall(server, 115, "entities", """{"radius":{}}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            val entitiesFive = json.parseToJsonElement(
                toolCall(server, 116, "entities", """{"radius":5}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(entitiesFive, entitiesDefault)
            val lookedDefault = json.parseToJsonElement(
                toolCall(server, 142, "look", """{"radius":{}}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            val lookedFive = json.parseToJsonElement(
                toolCall(server, 143, "look", """{"radius":5}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            val lookedString = json.parseToJsonElement(
                toolCall(server, 144, "look", """{"radius":"2"}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            val lookedTwo = json.parseToJsonElement(
                toolCall(server, 145, "look", """{"radius":2}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(lookedFive["entities"], lookedDefault["entities"])
            assertEquals(lookedFive["members"], lookedDefault["members"])
            assertEquals(lookedFive["entities"], lookedString["entities"])
            assertEquals(lookedFive["members"], lookedString["members"])
            assertTrue(lookedFive["entities"]!!.jsonArray.isNotEmpty())
            assertNotEquals(lookedTwo["entities"], lookedFive["entities"])

            // Inventory lists items for the 4 Quick Start PCs
            val inv = json.parseToJsonElement(
                toolCall(server, 9, "inventory")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(4, inv.size)
            assertTrue(inv.any { it.jsonObject["items"]!!.jsonArray.isNotEmpty() })
            val firstSlot = inv[0].jsonObject["slot"]!!.jsonPrimitive.int
            val oneSlot = json.parseToJsonElement(
                toolCall(server, 105, "inventory", """{"slot":$firstSlot}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(1, oneSlot.size)
            assertEquals(firstSlot, oneSlot[0].jsonObject["slot"]!!.jsonPrimitive.int)
            val allSlotsObject = json.parseToJsonElement(
                toolCall(server, 117, "inventory", """{"slot":{}}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(inv, allSlotsObject)
            val allSlotsString = json.parseToJsonElement(
                toolCall(server, 118, "inventory", """{"slot":"$firstSlot"}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(inv, allSlotsString)

            // ASCII map renders party header and grid
            val mapText = toolCall(server, 10, "ascii_map", """{"radius":4}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertTrue(mapText.startsWith("Level 3 "))
            assertTrue(mapText.lines().size >= 10)
            val mapSix = toolCall(server, 119, "ascii_map", """{"radius":6}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val mapObject = toolCall(server, 120, "ascii_map", """{"radius":{}}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val mapString = toolCall(server, 121, "ascii_map", """{"radius":"2"}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertEquals(mapSix, mapObject)
            assertEquals(mapSix, mapString)
            val mapClampedHigh = toolCall(server, 146, "ascii_map", """{"radius":999}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val mapWhole = toolCall(server, 147, "ascii_map", """{"radius":31}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertEquals(mapWhole, mapClampedHigh)
            val mapClampedLow = toolCall(server, 148, "ascii_map", """{"radius":0}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val mapOne = toolCall(server, 149, "ascii_map", """{"radius":1}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            assertEquals(mapOne, mapClampedLow)
            val entitiesClampedHigh = json.parseToJsonElement(
                toolCall(server, 150, "entities", """{"radius":999}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            val entities32 = json.parseToJsonElement(
                toolCall(server, 151, "entities", """{"radius":32}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(entities32, entitiesClampedHigh)
            val entitiesClampedLow = json.parseToJsonElement(
                toolCall(server, 152, "entities", """{"radius":-5}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            val entitiesZero = json.parseToJsonElement(
                toolCall(server, 153, "entities", """{"radius":0}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(entitiesZero, entitiesClampedLow)

            // audio_log records real sound/music events and a non-false clear keeps them
            val audioDefault = json.parseToJsonElement(
                toolCall(server, 122, "audio_log", """{"clear":{}}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            val audio = json.parseToJsonElement(
                toolCall(server, 11, "audio_log", """{"clear":true}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertTrue(audio.isNotEmpty())
            assertEquals(audio, audioDefault)
            val audioAfterClear = json.parseToJsonElement(
                toolCall(server, 12, "audio_log")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(0, audioAfterClear.size)

            // Restart and load slot 1 via load_save convenience tool
            toolCall(server, 13, "start")
            val quickLoaded = json.parseToJsonElement(
                toolCall(server, 14, "load_save", """{"slot":1}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(3, quickLoaded["party"]!!.jsonObject["level"]!!.jsonPrimitive.int)

            // inspect_object reads all exported fields of a live PC
            val firstPcIndex = members[0].jsonObject["index"]!!.jsonPrimitive.int
            val inspected = json.parseToJsonElement(
                toolCall(server, 15, "inspect_object", """{"index":$firstPcIndex}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(firstPcIndex, inspected["index"]!!.jsonPrimitive.int)
            val fields = inspected["fields"]!!.jsonObject
            assertTrue("hpts" in fields && "hmax" in fields && "food" in fields)

            // walk_path executes multiple steps and reports completed count
            val walked = json.parseToJsonElement(
                toolCall(server, 16, "walk_path", """{"steps":["forward","turn_right","turn_left"]}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(3, walked["completed"]!!.jsonPrimitive.int)

            // frame_hash returns a 64-char hex SHA-256
            val hash = json.parseToJsonElement(
                toolCall(server, 17, "frame_hash")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject["sha256"]!!.jsonPrimitive.content
            assertEquals(64, hash.length)
            val hashAgain = json.parseToJsonElement(
                toolCall(server, 106, "frame_hash")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject["sha256"]!!.jsonPrimitive.content
            assertEquals(hash, hashAgain)
            toolCall(server, 109, "move", """{"x":300,"y":180}""")
            val hashMoved = json.parseToJsonElement(
                toolCall(server, 110, "frame_hash")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject["sha256"]!!.jsonPrimitive.content
            assertNotEquals(hash, hashMoved)

            // keys presses Camp ('c') then Escape in one call
            val afterKeys = json.parseToJsonElement(
                toolCall(server, 18, "keys", """{"keys":["c","Escape"]}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("running", afterKeys["status"]!!.jsonPrimitive.content)

            // list_objects lists kernel at index 0
            val objs = json.parseToJsonElement(
                toolCall(server, 19, "list_objects", """{"from":0,"to":63}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertTrue(objs.any { it.jsonObject["index"]!!.jsonPrimitive.int == 0 && it.jsonObject["className"]!!.jsonPrimitive.content == "kernel" })

            val defaultObjs = json.parseToJsonElement(
                toolCall(server, 113, "list_objects")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonArray
            assertEquals(objs, defaultObjs)

            val keyResult = toolCall(server, 111, "key", """{"key":"Escape"}""")
            assertNull(keyResult["isError"])
            val singleKey = json.parseToJsonElement(
                keyResult["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals("running", singleKey["status"]!!.jsonPrimitive.content)
            val badKey = toolCall(server, 112, "key", """{"key":"NotAKey"}""")
            assertTrue(badKey["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "unknown key: NotAKey",
                badKey["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
            val badKeys = toolCall(server, 114, "keys", """{"keys":["NotAKey"]}""")
            assertTrue(badKeys["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "unknown key: NotAKey",
                badKeys["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )

            // A later bad step rejects the whole walk before moving the party.
            val stateBeforeBadWalk = json.parseToJsonElement(
                toolCall(server, 137, "state")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            val badWalk = toolCall(server, 138, "walk_path", """{"steps":["turn_left",5]}""")
            assertTrue(badWalk["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "steps must be strings",
                badWalk["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
            val stateAfterBadWalk = json.parseToJsonElement(
                toolCall(server, 139, "state")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(stateBeforeBadWalk, stateAfterBadWalk)

            // A later bad key rejects the whole sequence before pressing the earlier key.
            val badKeySequence = toolCall(server, 140, "keys", """{"keys":["Home",5]}""")
            assertTrue(badKeySequence["isError"]!!.jsonPrimitive.content.toBoolean())
            assertEquals(
                "keys must be strings",
                badKeySequence["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
            val stateAfterBadKeys = json.parseToJsonElement(
                toolCall(server, 141, "state")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(stateBeforeBadWalk, stateAfterBadKeys)

            // Defaults used by load_save, tick and click match their explicit values.
            toolCall(server, 123, "start")
            val defaultLoaded = json.parseToJsonElement(
                toolCall(server, 124, "load_save", """{"slot":{}}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(3, defaultLoaded["party"]!!.jsonObject["level"]!!.jsonPrimitive.int)

            toolCall(server, 125, "start")
            toolCall(server, 126, "load_save", """{"slot":1}""")
            val defaultTickCount = json.parseToJsonElement(
                toolCall(server, 127, "tick", """{"count":{}}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            toolCall(server, 128, "start")
            toolCall(server, 129, "load_save", """{"slot":1}""")
            val twoTickCount = json.parseToJsonElement(
                toolCall(server, 130, "tick", """{"count":2}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(twoTickCount, defaultTickCount)

            toolCall(server, 131, "start")
            toolCall(server, 132, "load_save", """{"slot":1}""")
            val objectButtonClick = json.parseToJsonElement(
                toolCall(server, 133, "click", """{"x":300,"y":180,"button":{}}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            toolCall(server, 134, "start")
            toolCall(server, 135, "load_save", """{"slot":1}""")
            val plainClick = json.parseToJsonElement(
                toolCall(server, 136, "click", """{"x":300,"y":180}""")["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            ).jsonObject
            assertEquals(plainClick, objectButtonClick)
        }
    }

    @Test fun `parseBiosKey rejects f0`() {
        assertNull(GameDriver.parseBiosKey("f0"))
    }

    @Test fun `main answers a request and exits at EOF`() {
        val dir = Files.createTempDirectory("eob3-main").toFile()
        val oldIn = System.`in`
        val oldOut = System.out
        try {
            val output = ByteArrayOutputStream()
            System.setIn(ByteArrayInputStream("""{"jsonrpc":"2.0","id":1,"method":"ping"}""".plus("\n").encodeToByteArray()))
            System.setOut(PrintStream(output, true, "UTF-8"))
            main(arrayOf(dir.absolutePath))
            val body = json.parseToJsonElement(output.toString("UTF-8").trim()).jsonObject
            assertEquals("2.0", body["jsonrpc"]!!.jsonPrimitive.content)
            assertEquals(1, body["id"]!!.jsonPrimitive.int)
            assertNotNull(body["result"])
            assertNull(body["error"])
        } finally {
            System.setIn(oldIn)
            System.setOut(oldOut)
            dir.deleteRecursively()
        }
    }
}
