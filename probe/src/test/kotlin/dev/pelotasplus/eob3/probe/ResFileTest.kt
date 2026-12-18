package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.ResFormatException
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ResFileTest {
    private val res = GameData.res

    @Test fun `header matches the shipped file`() {
        assumeTrue(res != null, "game data not staged")
        val r = res!!
        assertEquals("AESOP/16 V1.00", r.signature)
        assertEquals(4_405_066, r.fileSize)
        assertEquals(20, r.directoryBlockCount)
    }

    @Test fun `entries and names resolve to the expected resources`() {
        assumeTrue(res != null, "game data not staged")
        val r = res!!
        assertEquals(2448, r.entries().size)
        assertEquals(2443, r.nameToId().size)
        assertEquals(189, r.nameToId()["Reward"])
        assertEquals(209, r.nameToId()["Troll"])
        assertEquals(335, r.nameToId()["Fixed palette"])
        assertEquals(184, r.nameToId()["6x8 font"])
    }

    @Test fun `a resource by name is the same bytes as by id`() {
        assumeTrue(res != null, "game data not staged")
        val r = res!!
        assertEquals(r.bytesOf(335).toList(), r.bytesOf("Fixed palette").toList())
    }

    @Test fun `a file cut short after the header fails loudly`() {
        assumeTrue(GameData.eyeRes.exists(), "game data not staged")
        val file = GameData.eyeRes.readBytes()
        val head = file.copyOf(1000)
        assertEquals(
            "EYE.RES: header says ${file.size} bytes, have 1000",
            assertFailsWith<ResFormatException> { ResFile(head) }.message,
        )
    }

    @Test fun `unknown name is an error, not null`() {
        assumeTrue(res != null, "game data not staged")
        assertEquals(
            "no resource named \"no such resource\"",
            assertFailsWith<IllegalArgumentException> { res!!.bytesOf("no such resource") }.message,
        )
    }
}
