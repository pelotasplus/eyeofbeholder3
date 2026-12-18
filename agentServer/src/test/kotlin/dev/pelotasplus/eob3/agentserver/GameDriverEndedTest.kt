package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.vm.Opcode
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameDriverEndedTest {
    private class Le {
        private val out = ByteArrayOutputStream()
        fun u8(v: Int) = apply { out.write(v and 0xFF) }
        fun u16(v: Int) = apply { u8(v); u8(v ushr 8) }
        fun u32(v: Long) = apply { u16((v and 0xFFFF).toInt()); u16((v ushr 16 and 0xFFFF).toInt()) }
        fun bytes(b: ByteArray) = apply { out.write(b) }
        fun latin1(s: String) = apply { s.forEach { u8(it.code) } }
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private fun dictionary(pairs: List<Pair<String, String>>): ByteArray {
        val header = 2 + 4
        val le = Le().u16(1).u32(header.toLong())
        for ((k, v) in pairs) {
            le.u16(k.length + 1).latin1(k).u8(0)
            le.u16(v.length + 1).latin1(v).u8(0)
        }
        return le.u16(0).u16(0).toByteArray()
    }

    private fun buildRes(resources: Map<Int, ByteArray>): ByteArray {
        val blockAt = ResFile.HEADER_SIZE
        val blockSize = ResFile.BLOCK_SIZE
        val entriesAt = blockAt + blockSize
        val offsets = mutableMapOf<Int, Int>()
        val body = Le()
        for ((id, payload) in resources.entries.sortedBy { it.key }) {
            offsets[id] = entriesAt + body.toByteArray().size
            body.u32(0).u32(0).u32(payload.size.toLong()).bytes(payload)
        }
        val file = Le().latin1("AESOP/16 V1.00").bytes(byteArrayOf(0, 0))
            .u32((entriesAt + body.toByteArray().size).toLong()).u32(0).u32(blockAt.toLong()).u32(0).u32(0)
            .u32(0)
        repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u8(if (slot in offsets) 0 else 1) }
        repeat(ResFile.SLOTS_PER_BLOCK) { slot -> file.u32((offsets[slot] ?: 0).toLong()) }
        return file.bytes(body.toByteArray()).toByteArray()
    }

    private fun stoppingGame(): ByteArray {
        val body = Le()
            .u16(2)
            .u8(Opcode.RCRS.ordinal).u16(0)
            .u8(Opcode.CALL.ordinal).u8(0)
            .u8(Opcode.END.ordinal)
            .toByteArray()
        val program = Le().u16(0).u32(11).u32(12).u32(0xFFFFFFFFL).bytes(body).toByteArray()
        return buildRes(
            mapOf(
                ResFile.ROED to dictionary(listOf("start" to "10")),
                NATIVE_NAMES_ID to dictionary(listOf("load_level" to "0")),
                10 to program,
                11 to dictionary(listOf("C:load_level" to "0")),
                12 to dictionary(listOf("N:OBJECT" to "start", "M:0" to "14")),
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
            assertEquals(emptyList(), driver.party())
            assertEquals(emptyList(), driver.entities())
            assertEquals(emptyList(), driver.inventory())
            assertEquals("no active party", driver.asciiMap())
            assertNull(driver.inspectObject(0))
            assertEquals(emptyList(), driver.listObjects())
        }
    }
}
