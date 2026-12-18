package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.events.EventType
import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.vm.Opcode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

internal class TestLe {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v and 0xFF) }
    fun u16(v: Int) = apply { u8(v); u8(v ushr 8) }
    fun u32(v: Long) = apply { u16((v and 0xFFFF).toInt()); u16((v ushr 16 and 0xFFFF).toInt()) }
    fun bytes(vararg b: Int) = apply { b.forEach { u8(it) } }
    fun bytes(b: ByteArray) = apply { out.write(b) }
    fun latin1(s: String) = apply { s.forEach { u8(it.code) } }
    fun toByteArray(): ByteArray = out.toByteArray()
}

internal fun testDictionary(pairs: List<Pair<String, String>>): ByteArray {
    val header = 2 + 4
    val le = TestLe().u16(1).u32(header.toLong())
    for ((k, v) in pairs) {
        le.u16(k.length + 1).latin1(k).u8(0)
        le.u16(v.length + 1).latin1(v).u8(0)
    }
    return le.u16(0).u16(0).toByteArray()
}

internal fun testBuildRes(resources: Map<Int, ByteArray>): ByteArray {
    val blockAt = ResFile.HEADER_SIZE
    val entriesAt = blockAt + ResFile.BLOCK_SIZE
    val offsets = mutableMapOf<Int, Int>()
    val body = TestLe()
    for ((id, payload) in resources.entries.sortedBy { it.key }) {
        offsets[id] = entriesAt + body.toByteArray().size
        body.u32(0).u32(0).u32(payload.size.toLong()).bytes(payload)
    }
    val file = TestLe().latin1("AESOP/16 V1.00").bytes(0, 0)
        .u32((entriesAt + body.toByteArray().size).toLong()).u32(0).u32(blockAt.toLong()).u32(0).u32(0)
        .u32(0)
    repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u8(if (slot in offsets) 0 else 1) }
    repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u32((offsets[slot] ?: 0).toLong()) }
    return file.bytes(body.toByteArray()).toByteArray()
}

internal const val PROGRAM_HEADER_SIZE = 14

internal fun stoppingGame(): ByteArray {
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

internal fun withGame(
    resource: ByteArray,
    files: Map<String, ByteArray> = emptyMap(),
    block: (GameDriver) -> Unit,
) {
    val dir = Files.createTempDirectory("eob3-agent-ended").toFile()
    try {
        File(dir, "EYE.RES").writeBytes(resource)
        for ((name, bytes) in files) {
            val file = File(dir, name)
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
        GameDriver(dir).use(block)
    } finally {
        dir.deleteRecursively()
    }
}

internal fun withStoppingGame(block: (GameDriver) -> Unit) = withGame(stoppingGame(), block = block)

internal fun withPartyGame(running: Boolean, block: (GameDriver) -> Unit) = withGame(partyGame(running), block = block)

internal fun program(staticSize: Int, imports: Int, exports: Int, body: ByteArray): ByteArray =
    TestLe().u16(staticSize).u32(imports.toLong()).u32(exports.toLong()).u32(0xFFFFFFFFL).bytes(body).toByteArray()

internal fun setStaticBytes(vararg writes: Pair<Int, Int>): ByteArray {
    val le = TestLe().u16(2)
    for ((offset, value) in writes) {
        le.u8(Opcode.SHTC.ordinal).u8(value)
        le.u8(Opcode.SSB.ordinal).u16(offset)
    }
    return le.u8(Opcode.END.ordinal).toByteArray()
}

internal fun partyGame(running: Boolean = false, facing: Int = 0): ByteArray {
    val create = TestLe().u16(2)
    for ((index, code) in listOf(0 to 20, 1000 to 23, 1001 to 26, 1002 to 29)) {
        create
            .u8(Opcode.RCRS.ordinal).u16(0)
            .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(index.toLong())
            .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(code.toLong())
            .u8(Opcode.CALL.ordinal).u8(2)
    }
    if (running) {
        create.u8(Opcode.RCRS.ordinal).u16(12).u8(Opcode.CALL.ordinal).u8(0)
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
        if (facing == 0) ByteArray(0) else setStaticBytes(3 to facing),
    )
    val kernelExports = listOf(
        "N:OBJECT" to "kernel",
        "B:party_lvl" to "0", "B:party_x" to "1", "B:party_y" to "2", "B:party_fdir" to "3",
    ) + if (facing == 0) emptyList() else listOf("M:0" to "$PROGRAM_HEADER_SIZE")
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
                    listOf(
                        "create_program" to "0", "flush_input_events" to "4",
                        "dispatch_event" to "8", "init_interface" to "12",
                    )
                } else {
                    listOf("create_program" to "0", "load_level" to "4")
                },
            ),
            10 to start,
            11 to testDictionary(
                if (running) {
                    listOf(
                        "C:create_program" to "0", "C:flush_input_events" to "4",
                        "C:dispatch_event" to "8", "C:init_interface" to "12",
                    )
                } else {
                    listOf("C:create_program" to "0", "C:load_level" to "4")
                },
            ),
            12 to testDictionary(listOf("N:OBJECT" to "start", "M:0" to "$PROGRAM_HEADER_SIZE")),
            20 to kernel,
            21 to testDictionary(emptyList()),
            22 to testDictionary(kernelExports),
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
internal fun eventGame(notificationType: Int = EventType.TIMER.value): ByteArray {
    val names = listOf("init_interface", "notify", "flush_input_events", "dispatch_event", "wipe_window")
    val start = TestLe().u16(2)
        .u8(Opcode.RCRS.ordinal).u16(0).u8(Opcode.CALL.ordinal).u8(0)
        .u8(Opcode.RCRS.ordinal).u16(4)
        .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(2000L)
        .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(5L)
        .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(notificationType.toLong())
        .u8(Opcode.PUSH.ordinal).u8(Opcode.LNGC.ordinal).u32(0xFFFFFFFFL)
        .u8(Opcode.CALL.ordinal).u8(4)
        .u8(Opcode.RCRS.ordinal).u16(8).u8(Opcode.CALL.ordinal).u8(0)
    val loopAt = PROGRAM_HEADER_SIZE + start.toByteArray().size
    start
        .u8(Opcode.RCRS.ordinal).u16(12).u8(Opcode.CALL.ordinal).u8(0)
        .u8(Opcode.BRA.ordinal).u16(loopAt)
    val startBytes = start.toByteArray()
    val timer = TestLe().u16(2)
        .u8(Opcode.RCRS.ordinal).u16(16)
        .u8(Opcode.PUSH.ordinal).u8(Opcode.SHTC.ordinal).u8(0)
        .u8(Opcode.PUSH.ordinal).u8(Opcode.SHTC.ordinal).u8(7)
        .u8(Opcode.CALL.ordinal).u8(2)
        .u8(Opcode.END.ordinal).toByteArray()
    val nativeTable = testDictionary(names.mapIndexed { i, n -> n to "${i * 4}" })
    val imports = testDictionary(names.mapIndexed { i, n -> "C:$n" to "${i * 4}" })
    val timerAt = PROGRAM_HEADER_SIZE + startBytes.size
    val exports = testDictionary(
        listOf("N:OBJECT" to "start", "M:0" to "$PROGRAM_HEADER_SIZE", "M:5" to "$timerAt"),
    )
    return testBuildRes(
        mapOf(
            ResFile.ROED to testDictionary(listOf("start" to "10")),
            NATIVE_NAMES_ID to nativeTable,
            10 to program(0, 11, 12, startBytes + timer),
            11 to imports,
            12 to exports,
        ),
    )
}

internal val testJson = Json { ignoreUnknownKeys = true }

internal fun mcpCall(server: McpServer, id: Int, name: String, args: String = "{}"): JsonObject =
    testJson.parseToJsonElement(
        server.handle(
            """{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":{"name":"$name","arguments":$args}}""",
        )!!,
    ).jsonObject["result"]!!.jsonObject

internal fun mcpCall(server: McpServer, name: String, args: String = "{}"): JsonObject =
    mcpCall(server, 1, name, args)

internal fun mcpText(reply: JsonObject): String =
    reply["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
