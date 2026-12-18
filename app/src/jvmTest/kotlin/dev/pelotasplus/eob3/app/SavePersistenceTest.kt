package dev.pelotasplus.eob3.app

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SavePersistenceTest {
    @Test fun `writes a save file atomically and skips temp names`() {
        val dir = Files.createTempDirectory("eob3-saves").toFile()
        try {
            writeSaveFile(dir, "ITEMS_01.BIN", byteArrayOf(1, 2, 3))
            assertContentEquals(byteArrayOf(1, 2, 3), File(dir, "ITEMS_01.BIN").readBytes())

            writeSaveFile(dir, "ITEMS_01.BIN", byteArrayOf(4, 5))
            assertContentEquals(byteArrayOf(4, 5), File(dir, "ITEMS_01.BIN").readBytes())

            writeSaveFile(dir, "LVL01.TMP", byteArrayOf(9))
            writeSaveFile(dir, "lvl02.tmp", byteArrayOf(9))
            writeSaveFile(dir, "LVL03.TmP", byteArrayOf(9))
            assertFalse(File(dir, "LVL01.TMP").exists())
            assertFalse(File(dir, "lvl02.tmp").exists())
            assertFalse(File(dir, "LVL03.TmP").exists())
            assertEquals(listOf("ITEMS_01.BIN"), dir.list()!!.sorted())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `writeSaveFile ignores temp names without creating directories`() {
        val parent = Files.createTempDirectory("eob3-saves").toFile()
        try {
            val root = File(parent, "nested")
            writeSaveFile(root, "A.TMP", byteArrayOf(1))
            assertFalse(root.exists())
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test fun `writeSaveFile ignores a lowercase tmp suffix`() {
        val root = Files.createTempDirectory("eob3-saves").toFile()
        try {
            val target = File(root, "ITEMS_01.BIN.tmp")
            writeSaveFile(root, target.name, byteArrayOf(1))
            assertFalse(target.exists())
            assertTrue(root.listFiles()!!.isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun `writeSaveFile creates a missing directory chain`() {
        val parent = Files.createTempDirectory("eob3-saves").toFile()
        try {
            val root = File(parent, "nested/saves")
            writeSaveFile(root, "A.BIN", byteArrayOf(1))
            assertContentEquals(byteArrayOf(1), File(root, "A.BIN").readBytes())
        } finally {
            parent.deleteRecursively()
        }
    }

    @Test fun `loadSaveOverlay normalizes names and ignores temp files and subdirectories`() {
        val dir = Files.createTempDirectory("eob3-saves").toFile()
        try {
            File(dir, "lvl02_01.bin").writeBytes(byteArrayOf(7, 8))
            File(dir, "LVL01.TMP").writeBytes(byteArrayOf(9))
            File(dir, "ITEMS_01.BIN.tmp").writeBytes(byteArrayOf(9))
            File(dir, "nested").mkdirs()
            File(dir, "nested/IGNORED.BIN").writeBytes(byteArrayOf(1))
            val loaded = loadSaveOverlay(dir)
            assertEquals(setOf("LVL02_01.BIN"), loaded.keys)
            assertContentEquals(byteArrayOf(7, 8), loaded.getValue("LVL02_01.BIN"))
            assertEquals(emptyMap(), loadSaveOverlay(File(dir, "missing")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `persist and loadOverlay use the home eob3 saves directory`() {
        val home = Files.createTempDirectory("eob3-home").toFile()
        val old = System.getProperty("user.home")
        try {
            // Tests in this JVM run one at a time; user.home is restored in finally.
            System.setProperty("user.home", home.absolutePath)
            assertEquals(emptyMap(), SavePersistence.loadOverlay())
            SavePersistence.persist("items_01.bin", byteArrayOf(4, 5))
            assertContentEquals(byteArrayOf(4, 5), File(home, ".eob3/saves/items_01.bin").readBytes())
            assertEquals(setOf("ITEMS_01.BIN"), SavePersistence.loadOverlay().keys)
            assertContentEquals(byteArrayOf(4, 5), SavePersistence.loadOverlay().getValue("ITEMS_01.BIN"))
            SavePersistence.persist("x.tmp", byteArrayOf(9))
            assertFalse(File(home, ".eob3/saves/x.tmp").exists())
        } finally {
            System.setProperty("user.home", old)
            home.deleteRecursively()
        }
    }

    @Test fun `writeSaveFile writes an empty payload`() {
        val dir = Files.createTempDirectory("eob3-saves").toFile()
        try {
            writeSaveFile(dir, "EMPTY.BIN", ByteArray(0))
            assertContentEquals(ByteArray(0), File(dir, "EMPTY.BIN").readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `loadSaveOverlay returns empty for a regular file path`() {
        val dir = Files.createTempDirectory("eob3-saves").toFile()
        try {
            val file = File(dir, "A.BIN").apply { writeBytes(byteArrayOf(1)) }
            assertEquals(emptyMap(), loadSaveOverlay(file))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `loadSaveOverlay returns empty for a directory with only temp files`() {
        val dir = Files.createTempDirectory("eob3-saves").toFile()
        try {
            File(dir, "LVL01.TMP").writeBytes(byteArrayOf(1))
            File(dir, "items.tmp").writeBytes(byteArrayOf(2))
            assertEquals(emptyMap(), loadSaveOverlay(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `loadSaveOverlay returns empty for an empty directory`() {
        val empty = Files.createTempDirectory("eob3-empty").toFile()
        try {
            assertEquals(emptyMap(), loadSaveOverlay(empty))
        } finally {
            empty.deleteRecursively()
        }
    }
}
