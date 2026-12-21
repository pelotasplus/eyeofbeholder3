package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.world.PartyState
import dev.pelotasplus.eob3.engine.events.EventType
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
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameDriverEndedTest {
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
            assertEquals(List(SaveSlot.NUM_SAVEGAMES) { "" }, titles)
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

    @Test fun `starting a running synthetic game again replaces the session`() {
        withPartyGame(running = true) { driver ->
            assertEquals("running", driver.start().status)
            driver.move(12, 34)
            assertEquals(12, driver.state().pointerX)
            val restarted = driver.start()
            assertEquals("running", restarted.status)
            assertEquals(160, restarted.pointerX)
            assertEquals(99, restarted.pointerY)
            assertEquals("running", driver.state().status)
            assertEquals(listOf(1001, 1002), driver.entities(999).map { it.index })
        }
    }

    @Test fun `running driver clamps pointer coordinates`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val moved = driver.move(-10, 999)
            assertEquals(0, moved.pointerX)
            assertEquals(199, moved.pointerY)
            val clicked = driver.click(999, -10)
            assertEquals(319, clicked.pointerX)
            assertEquals(0, clicked.pointerY)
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
            val server = McpServer(driver)
            fun jsonCall(id: Int, name: String, args: String) =
                testJson.parseToJsonElement(mcpText(mcpCall(server, id, name, args)))
            val body = jsonCall(1, "inspect_object", """{"index":32}""").jsonObject
            assertEquals("A", body["name"]!!.jsonPrimitive.content)
            val listed = jsonCall(2, "list_objects", """{"from":32,"to":32}""").jsonArray
            assertEquals("A", listed.single().jsonObject["name"]!!.jsonPrimitive.content)
            val partyTool = jsonCall(3, "party", "{}").jsonArray
            val member = partyTool.single().jsonObject
            assertEquals("A", member["name"]!!.jsonPrimitive.content)
            assertEquals(10, member["hp"]!!.jsonPrimitive.int)
            val invTool = jsonCall(4, "inventory", """{"slot":1}""").jsonArray
            val pcBody = invTool.single().jsonObject
            assertEquals(1, pcBody["slot"]!!.jsonPrimitive.int)
            assertEquals(
                "obj#1",
                pcBody["items"]!!.jsonArray.single().jsonObject["className"]!!.jsonPrimitive.content,
            )
            val look = jsonCall(5, "look", "{}").jsonObject
            val lookMember = look["members"]!!.jsonArray.single().jsonObject
            assertEquals("A", lookMember["name"]!!.jsonPrimitive.content)
            assertEquals("running", look["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)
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
                assertEquals(List(SaveSlot.NUM_SAVEGAMES - 2) { "" }, titles.drop(2))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `ended driver keys stops before parsing an invalid key`() {
        withStoppingGame { driver ->
            val stopped = driver.start()
            assertEquals(stopped, driver.keys(listOf("NotAKey")))
        }
    }

    @Test fun `ended driver loadSave rejects an invalid slot`() {
        withStoppingGame { driver ->
            driver.start()
            for (slot in listOf(0, SaveSlot.NUM_SAVEGAMES + 1)) {
                val err = assertFailsWith<IllegalArgumentException> { driver.loadSave(slot) }
                assertEquals("slot must be in 1..12", err.message)
            }
        }
    }

    @Test fun `ended driver step rejects an invalid direction`() {
        withStoppingGame { driver ->
            driver.start()
            val err = assertFailsWith<IllegalArgumentException> { driver.step("diagonal") }
            assertEquals("unknown direction: diagonal", err.message)
        }
    }

    @Test fun `ended driver saveTitles tolerates a malformed save directory`() {
        val files = mapOf("SAVEGAME/SAVEGAME.DIR" to "Bad\u0000Title".encodeToByteArray())
        withGame(stoppingGame(), files) { driver ->
            assertEquals("stopped", driver.start().status)
            assertEquals(List(SaveSlot.NUM_SAVEGAMES) { "" }, driver.saveTitles())
        }
        val good = ("Ended One\r\n" + "\r\n".repeat(SaveSlot.NUM_SAVEGAMES - 1)).encodeToByteArray()
        withGame(stoppingGame(), mapOf("SAVEGAME/SAVEGAME.DIR" to good)) { driver ->
            assertEquals("stopped", driver.start().status)
            val titles = driver.saveTitles()
            assertEquals("Ended One", titles[0])
            assertEquals(List(SaveSlot.NUM_SAVEGAMES - 1) { "" }, titles.drop(1))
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
            assertEquals(driver.asciiMap(31), driver.asciiMap(999))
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
            assertNull(driver.inspectObject(-1))
            assertNull(driver.inspectObject(2048))
            assertEquals(emptyList(), driver.listObjects())
        }
    }

    @Test fun `saveTitles reads the save directory while running`() {
        val dir = Files.createTempDirectory("eob3-running-saves").toFile()
        try {
            File(dir, "EYE.RES").writeBytes(partyGame(running = true))
            val saves = File(dir, "SAVEGAME").apply { mkdir() }
            File(saves, "SAVEGAME.DIR").writeBytes(
                ("Running One\r\nRunning Two\r\n" + "\r\n".repeat(10)).encodeToByteArray(),
            )
            GameDriver(dir).use { driver ->
                assertEquals("running", driver.start().status)
                val titles = driver.saveTitles()
                assertEquals(SaveSlot.NUM_SAVEGAMES, titles.size)
                assertEquals("Running One", titles[0])
                assertEquals("Running Two", titles[1])
                assertEquals(List(SaveSlot.NUM_SAVEGAMES - 2) { "" }, titles.drop(2))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `running driver rejects an unknown key`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val err = assertFailsWith<IllegalArgumentException> { driver.key("NotAKey") }
            assertEquals("unknown key: NotAKey", err.message)
            assertEquals("running", driver.state().status)
        }
    }

    @Test fun `running loadSave ends with the pointer on the slot row`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val first = driver.loadSave(1)
            assertEquals(70, first.pointerX)
            assertEquals(21, first.pointerY)
            val last = driver.loadSave(SaveSlot.NUM_SAVEGAMES)
            assertEquals(70, last.pointerX)
            assertEquals(98, last.pointerY)
        }
    }

    @Test fun `running walkPath rejects an unknown direction`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val err = assertFailsWith<IllegalArgumentException> { driver.walkPath(listOf("diagonal")) }
            assertEquals("unknown direction: diagonal", err.message)
        }
    }

    @Test fun `running walkPath reports a blocked turn`() {
        withPartyGame(running = true) { driver ->
            val started = driver.start()
            val turn = driver.walkPath(listOf("turn_left"))
            assertEquals(0, turn.completed)
            assertTrue(turn.blocked)
            assertEquals(started.party, turn.state.party)
        }
    }

    @Test fun `running driver tick delivers timer events that change the screen`() {
        withGame(eventGame()) { driver ->
            val started = driver.start()
            assertEquals("running", started.status, started.detail)
            val ticked = driver.tick(1)
            assertEquals("running", ticked.status)
            assertEquals(64_000L, ticked.screenVersion - started.screenVersion)
        }
    }

    @Test fun `running driver tick of zero still runs one timer step`() {
        withGame(eventGame()) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val ticked = driver.tick(0)
            assertEquals("running", ticked.status)
            assertEquals(64_000L, ticked.screenVersion - started.screenVersion)
        }
    }

    @Test fun `running driver tick clamps a huge count to 120 timer steps`() {
        withGame(eventGame()) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val ticked = driver.tick(500)
            assertEquals("running", ticked.status)
            assertEquals(120L * 64_000L, ticked.screenVersion - started.screenVersion)
        }
    }

    @Test fun `running driver screenshot and frame hash answer while running`() {
        withPartyGame(running = true) { driver ->
            assertEquals("running", driver.start().status)
            val png = driver.screenshotPng()
            assertEquals(
                listOf<Byte>(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()),
                png.take(4),
            )
            val image = ImageIO.read(png.inputStream())
            assertEquals(320, image.width)
            assertEquals(200, image.height)
            val hash = driver.frameHash()
            assertEquals(64, hash.length)
            assertEquals(hash, driver.frameHash())
            assertEquals("running", driver.state().status)
        }
    }

    @Test fun `running driver right click runs its handler but left click does not`() {
        withGame(eventGame(EventType.RIGHT_CLICK.value)) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val right = driver.click(10, 10, right = true)
            assertEquals("running", right.status)
            assertEquals(64_000L, right.screenVersion - started.screenVersion)
            val left = driver.click(10, 10)
            assertEquals(right.screenVersion, left.screenVersion)
        }
    }

    @Test fun `running driver key delivers a key down to its handler`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val keyed = driver.key("Up")
            assertEquals("running", keyed.status)
            assertEquals(64_000L, keyed.screenVersion - started.screenVersion)
        }
    }

    @Test fun `running driver keys delivers every key in sequence`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val keyed = driver.keys(listOf("Up", "Down"))
            assertEquals("running", keyed.status)
            assertEquals(2L * 64_000L, keyed.screenVersion - started.screenVersion)
        }
    }

    @Test fun `running driver move delivers a mouse move event`() {
        withGame(eventGame(EventType.MOUSEMOVE.value)) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val moved = driver.move(10, 20)
            assertEquals("running", moved.status)
            assertEquals(10, moved.pointerX)
            assertEquals(20, moved.pointerY)
            assertEquals(64_000L, moved.screenVersion - started.screenVersion)
        }
    }

    @Test fun `running loadSave clicks the load button and the slot row`() {
        withGame(eventGame(EventType.CLICK.value)) { driver ->
            val started = driver.start()
            assertEquals("running", started.status)
            val loaded = driver.loadSave(1)
            assertEquals("running", loaded.status)
            assertEquals(2L * 64_000L, loaded.screenVersion - started.screenVersion)
        }
    }

    @Test fun `restarting after a timer step resets the screen`() {
        withGame(eventGame()) { driver ->
            val first = driver.start()
            val ticked = driver.tick(1)
            assertTrue(ticked.screenVersion > first.screenVersion)
            val restarted = driver.start()
            assertEquals("running", restarted.status)
            assertEquals(0L, restarted.screenVersion)
        }
    }

    @Test fun `starting clears recorded audio events`() {
        withGame(eventGame()) { driver ->
            assertEquals("running", driver.start().status)
            driver.recordAudio(AudioEvent("sample", 1, 11025))
            assertEquals("running", driver.start().status)
            assertEquals(emptyList(), driver.audioLog())
        }
    }

    @Test fun `running keys applies earlier keys before rejecting an unknown one`() {
        withGame(eventGame(EventType.KEYDOWN.value)) { driver ->
            val started = driver.start()
            val err = assertFailsWith<IllegalArgumentException> {
                driver.keys(listOf("Up", "NotAKey"))
            }
            assertEquals("unknown key: NotAKey", err.message)
            assertEquals(64_000L, driver.state().screenVersion - started.screenVersion)
        }
    }
}
