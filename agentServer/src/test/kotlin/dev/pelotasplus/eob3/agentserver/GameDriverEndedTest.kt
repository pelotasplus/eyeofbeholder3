package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.save.SaveSlot
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.vm.Opcode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.util.Base64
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

    private fun withGame(resource: ByteArray, block: (GameDriver) -> Unit) {
        val dir = Files.createTempDirectory("eob3-agent-ended").toFile()
        try {
            File(dir, "EYE.RES").writeBytes(resource)
            GameDriver(dir).use(block)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun withStoppingGame(block: (GameDriver) -> Unit) = withGame(stoppingGame(), block)

    private fun withPartyGame(running: Boolean, block: (GameDriver) -> Unit) = withGame(partyGame(running), block)

    private fun program(staticSize: Int, imports: Int, exports: Int, body: ByteArray): ByteArray =
        TestLe().u16(staticSize).u32(imports.toLong()).u32(exports.toLong()).u32(0xFFFFFFFFL).bytes(body).toByteArray()

    private fun setStaticBytes(vararg writes: Pair<Int, Int>): ByteArray {
        val le = TestLe().u16(2)
        for ((offset, value) in writes) {
            le.u8(Opcode.SHTC.ordinal).u8(value)
            le.u8(Opcode.SSB.ordinal).u16(offset)
        }
        return le.u8(Opcode.END.ordinal).toByteArray()
    }

    private fun partyGame(running: Boolean = false): ByteArray {
        val create = TestLe().u16(2)
        for ((index, code) in listOf(0 to 20, 1000 to 23, 1001 to 26, 1002 to 29)) {
            create
                .u8(Opcode.RCRS.ordinal).u16(0)
                .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(index.toLong())
                .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(code.toLong())
                .u8(Opcode.CALL.ordinal).u8(2)
        }
        if (running) {
            create.u8(Opcode.RCRS.ordinal).u16(4).u8(Opcode.CALL.ordinal).u8(0)
            val loopAt = PROGRAM_HEADER_SIZE + create.toByteArray().size
            create
                .u8(Opcode.RCRS.ordinal).u16(8).u8(Opcode.CALL.ordinal).u8(0)
                .u8(Opcode.BRA.ordinal).u16(loopAt)
        } else {
            create.u8(Opcode.RCRS.ordinal).u16(4).u8(Opcode.CALL.ordinal).u8(0).u8(Opcode.END.ordinal)
        }

        val start = program(0, 11, 12, create.toByteArray())
        val kernel = program(
            4, 21, 22,
            ByteArray(0),
        )
        val grave = program(3, 24, 25, setStaticBytes(0 to 50, 1 to 0, 2 to 0))
        val grave0 = program(3, 27, 28, setStaticBytes(0 to 0, 1 to 0, 2 to 0))
        val near = program(3, 30, 31, setStaticBytes(0 to 1, 1 to 0, 2 to 0))
        val entityExports = listOf(
            "N:OBJECT" to "grave",
            "B:x" to "0", "B:y" to "1", "B:region" to "2", "M:0" to "14",
        )
        return testBuildRes(
            mapOf(
                ResFile.ROED to testDictionary(
                    listOf("start" to "10", "kernel" to "20", "grave" to "23", "grave0" to "26", "near" to "29"),
                ),
                NATIVE_NAMES_ID to testDictionary(
                    if (running) {
                        listOf("create_program" to "0", "flush_input_events" to "4", "dispatch_event" to "8")
                    } else {
                        listOf("create_program" to "0", "load_level" to "4")
                    },
                ),
                10 to start,
                11 to testDictionary(
                    if (running) {
                        listOf("C:create_program" to "0", "C:flush_input_events" to "4", "C:dispatch_event" to "8")
                    } else {
                        listOf("C:create_program" to "0", "C:load_level" to "4")
                    },
                ),
                12 to testDictionary(listOf("N:OBJECT" to "start", "M:0" to "$PROGRAM_HEADER_SIZE")),
                20 to kernel,
                21 to testDictionary(emptyList()),
                22 to testDictionary(
                    listOf(
                        "N:OBJECT" to "kernel",
                        "B:party_lvl" to "0", "B:party_x" to "1", "B:party_y" to "2", "B:party_fdir" to "3",
                    ),
                ),
                23 to grave,
                24 to testDictionary(emptyList()),
                25 to testDictionary(entityExports),
                26 to grave0,
                27 to testDictionary(emptyList()),
                28 to testDictionary(entityExports),
                29 to near,
                30 to testDictionary(emptyList()),
                31 to testDictionary(entityExports.map { if (it.first == "N:OBJECT") "N:OBJECT" to "near" else it }),
            ),
        )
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
            assertEquals(JsonPrimitive(true), inspect["isError"])
            assertEquals(
                "no live object at index 0",
                inspect["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
            val shot = call(7, "screenshot")["content"]!!.jsonArray[0].jsonObject
            assertEquals("image/png", shot["mimeType"]!!.jsonPrimitive.content)
            val png = Base64.getDecoder().decode(shot["data"]!!.jsonPrimitive.content)
            assertEquals(
                listOf<Byte>(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
                png.take(4),
            )
            val hash = json.parseToJsonElement(text(8, "frame_hash")).jsonObject["sha256"]!!.jsonPrimitive.content
            assertTrue(Regex("[0-9a-f]{64}").matches(hash), hash)
            assertEquals(driver.frameHash(), hash)
        }
    }

    private companion object {
        const val PROGRAM_HEADER_SIZE = 14
    }

    @Test fun `running driver reports a blocked walk when the party cannot move`() {
        withPartyGame(running = true) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val walk = driver.walkPath(listOf("forward"))
            assertEquals(0, walk.completed)
            assertTrue(walk.blocked)
            assertEquals(started.party, walk.state.party)
            assertEquals("running", driver.state().status)
            assertEquals(listOf(1001, 1002), driver.entities(999).map { it.index })
            assertEquals(listOf(1001), driver.entities(-5).map { it.index })
            assertEquals(" 0 .^N", driver.asciiMap(-5).lines()[2])
        }
    }

    @Test fun `mcp server walk_path reports blocked on a running synthetic game`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val json = Json { ignoreUnknownKeys = true }
            val reply = json.parseToJsonElement(
                server.handle(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"walk_path","arguments":{"steps":["forward"]}}}""",
                )!!,
            ).jsonObject["result"]!!.jsonObject
            val text = reply["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val body = json.parseToJsonElement(text).jsonObject
            assertEquals(0, body["completed"]!!.jsonPrimitive.int)
            assertTrue(body["blocked"]!!.jsonPrimitive.boolean)
            assertEquals("running", body["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)
        }
    }

    @Test fun `mcp server inspects living synthetic objects`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val json = Json { ignoreUnknownKeys = true }
            fun call(id: Int, name: String, args: String): JsonElement =
                json.parseToJsonElement(
                    server.handle(
                        """{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":{"name":"$name","arguments":$args}}""",
                    )!!,
                ).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                    .let { json.parseToJsonElement(it) }

            val inspected = call(1, "inspect_object", """{"index":1000}""").jsonObject
            assertEquals(1000, inspected["index"]!!.jsonPrimitive.int)
            assertEquals("grave", inspected["className"]!!.jsonPrimitive.content)
            val fields = inspected["fields"]!!.jsonObject
            assertEquals(50, fields["x"]!!.jsonPrimitive.int)
            assertEquals(0, fields["y"]!!.jsonPrimitive.int)
            assertEquals(0, fields["region"]!!.jsonPrimitive.int)
            val listed = call(2, "list_objects", """{"from":0,"to":2047}""").jsonArray
            assertEquals(listOf(0, 1000, 1001, 1002, 2000), listed.map { it.jsonObject["index"]!!.jsonPrimitive.int })
            val missing = json.parseToJsonElement(
                server.handle(
                    """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"inspect_object","arguments":{"index":999}}}""",
                )!!,
            ).jsonObject["result"]!!.jsonObject
            assertEquals(JsonPrimitive(true), missing["isError"])
            assertEquals(
                "no live object at index 999",
                missing["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content,
            )
        }
    }

    @Test fun `running driver reports a synthetic PC party and inventory`() {
        val create = TestLe().u16(2)
        for ((index, code) in listOf(0 to 20, 32 to 40)) {
            create
                .u8(Opcode.RCRS.ordinal).u16(0)
                .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(index.toLong())
                .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(code.toLong())
                .u8(Opcode.CALL.ordinal).u8(2)
        }
        create.u8(Opcode.RCRS.ordinal).u16(4).u8(Opcode.CALL.ordinal).u8(0)
        val loopAt = PROGRAM_HEADER_SIZE + create.toByteArray().size
        create
            .u8(Opcode.RCRS.ordinal).u16(8).u8(Opcode.CALL.ordinal).u8(0)
            .u8(Opcode.BRA.ordinal).u16(loopAt)
        val pcExports = listOf(
            "N:OBJECT" to "pc",
            "B:name" to "0", "B:PC_num" to "2", "W:hpts" to "4", "W:hmax" to "6",
            "W:food" to "8", "B:PCstat" to "10", "W:inventory" to "12", "M:0" to "14",
        )
        val res = testBuildRes(
            mapOf(
                ResFile.ROED to testDictionary(listOf("start" to "10", "kernel" to "20", "pc" to "40")),
                NATIVE_NAMES_ID to testDictionary(
                    listOf("create_program" to "0", "flush_input_events" to "4", "dispatch_event" to "8"),
                ),
                10 to program(0, 11, 12, create.toByteArray()),
                11 to testDictionary(
                    listOf("C:create_program" to "0", "C:flush_input_events" to "4", "C:dispatch_event" to "8"),
                ),
                12 to testDictionary(listOf("N:OBJECT" to "start", "M:0" to "$PROGRAM_HEADER_SIZE")),
                20 to program(4, 21, 22, ByteArray(0)),
                21 to testDictionary(emptyList()),
                22 to testDictionary(
                    listOf(
                        "N:OBJECT" to "kernel",
                        "B:party_lvl" to "0", "B:party_x" to "1", "B:party_y" to "2", "B:party_fdir" to "3",
                    ),
                ),
                40 to program(
                    14,
                    41,
                    42,
                    setStaticBytes(
                        0 to 'A'.code, 1 to 0, 2 to 1, 4 to 10, 6 to 20,
                        8 to 30, 10 to 2, 12 to 1,
                    ),
                ),
                41 to testDictionary(emptyList()),
                42 to testDictionary(pcExports),
            ),
        )
        withGame(res) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val pc = driver.party().single()
            assertEquals(1, pc.slot)
            assertEquals("A", pc.name)
            assertEquals(10, pc.hp)
            assertEquals(20, pc.maxHp)
            assertEquals(30, pc.food)
            assertEquals(2, pc.status)
            assertEquals(1, pc.inventoryCount)
            val inv = driver.inventory(1).single()
            assertEquals(1, inv.slot)
            assertEquals("A", inv.name)
            val item = inv.items.single()
            assertEquals(0, item.invSlot)
            assertEquals(1, item.itemIndex)
            assertEquals("obj#1", item.className)
            assertEquals(emptyList(), driver.inventory(0))
            val inspected = driver.inspectObject(32)!!
            assertEquals("pc", inspected.className)
            assertEquals(1, inspected.fields["PC_num"])
        }
    }

    @Test fun `mcp list_objects applies defaults and clamps reversed or out-of-range bounds`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val json = Json { ignoreUnknownKeys = true }
            fun indexes(args: String): List<Int> {
                val reply = json.parseToJsonElement(
                    server.handle(
                        """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"list_objects","arguments":$args}}""",
                    )!!,
                ).jsonObject["result"]!!.jsonObject
                val text = reply["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                return json.parseToJsonElement(text).jsonArray.map { it.jsonObject["index"]!!.jsonPrimitive.int }
            }
            // Synthetic objects are kernel 0, graves 1000..1002 and start 2000.
            assertEquals(listOf(0), indexes("{}"))
            assertEquals(listOf(0), indexes("""{"from":"x","to":{}}"""))
            assertEquals(emptyList(), indexes("""{"from":1001,"to":1000}"""))
            assertEquals(listOf(0, 1000), indexes("""{"from":-5,"to":1000}"""))
            assertEquals(listOf(2000), indexes("""{"from":2000,"to":999999}"""))
        }
    }

    @Test fun `ended driver saveTitles reads the game save directory`() {
        val dir = Files.createTempDirectory("eob3-ended-saves").toFile()
        try {
            File(dir, "EYE.RES").writeBytes(stoppingGame())
            val saves = File(dir, "SAVEGAME").apply { mkdir() }
            File(saves, "SAVEGAME.DIR").writeBytes(
                ("First\r\nSecond\r\n" + "\r\n".repeat(10)).encodeToByteArray(),
            )
            GameDriver(dir).use { driver ->
                assertEquals("stopped", driver.start().status)
                val titles = driver.saveTitles()
                assertEquals(SaveSlot.NUM_SAVEGAMES, titles.size)
                assertEquals("First", titles[0])
                assertEquals("Second", titles[1])
                assertTrue(titles.drop(2).all { it.isEmpty() })
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `mcp look combines synthetic state party and entities`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val json = Json { ignoreUnknownKeys = true }
            val reply = json.parseToJsonElement(
                server.handle(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"look","arguments":{"radius":6}}}""",
                )!!,
            ).jsonObject["result"]!!.jsonObject
            val text = reply["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val body = json.parseToJsonElement(text).jsonObject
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

    @Test fun `ended entities and ascii map clamp radius like a live game`() {
        withPartyGame(running = false) { driver ->
            val started = driver.start()
            assertEquals("stopped", started.status)
            assertEquals("load_level", started.detail)
            assertEquals(PartyState(0, 0, 0, 0), started.party)
            assertEquals(listOf(1001, 1002), driver.entities(999).map { it.index })
            assertEquals(driver.entities(32), driver.entities(999))
            assertEquals(listOf(1001), driver.entities(-5).map { it.index })
            assertEquals(driver.entities(0), driver.entities(-5))
            val mapClamped = driver.asciiMap(-5)
            assertEquals(driver.asciiMap(1), mapClamped)
            assertEquals(" 0 .^N", mapClamped.lines()[2])
            assertEquals(driver.asciiMap(16), driver.asciiMap(999))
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
            assertEquals(stopped, driver.loadSave(1))
            assertEquals(stopped, driver.loadSave(SaveSlot.NUM_SAVEGAMES))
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
