package dev.pelotasplus.eob3.app

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SavePersistenceTest {
    @Test fun `writes a save file atomically and skips temp names`() {
        val dir = Files.createTempDirectory("eob3-saves").toFile()
        try {
            writeSaveFile(dir, "ITEMS_01.BIN", byteArrayOf(1, 2, 3))
            assertContentEquals(byteArrayOf(1, 2, 3), File(dir, "ITEMS_01.BIN").readBytes())

            writeSaveFile(dir, "ITEMS_01.BIN", byteArrayOf(4, 5))
            assertContentEquals(byteArrayOf(4, 5), File(dir, "ITEMS_01.BIN").readBytes())

            writeSaveFile(dir, "LVL01.TMP", byteArrayOf(9))
            assertFalse(File(dir, "LVL01.TMP").exists())
            assertEquals(listOf("ITEMS_01.BIN"), dir.list()!!.sorted())
        } finally {
            dir.deleteRecursively()
        }
    }
}
