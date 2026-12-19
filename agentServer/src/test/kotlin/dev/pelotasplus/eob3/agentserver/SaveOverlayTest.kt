package dev.pelotasplus.eob3.agentserver

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SaveOverlayTest {
    private val root = Files.createTempDirectory("eob3-overlay").toFile()
    private val gameDir = File(root, "game").apply { File(this, "SAVEGAME").mkdirs() }
    private val overlay = File(root, "saves")

    @AfterTest fun cleanup() {
        root.deleteRecursively()
    }

    private fun gameSave(name: String, text: String) =
        File(gameDir, "SAVEGAME/$name").writeBytes(text.encodeToByteArray())

    @Test fun `without an overlay the store holds the game saves and writes stay in memory`() {
        gameSave("ITEMS_01.BIN", "game")
        val store = openSaveStore(gameDir, null)
        store.write("ITEMS_02.BIN", "new".encodeToByteArray())
        assertContentEquals("game".encodeToByteArray(), store.read("ITEMS_01.BIN"))
        assertFalse(File(gameDir, "SAVEGAME/ITEMS_02.BIN").exists())
    }

    @Test fun `overlay files replace game saves of the same name in any case`() {
        gameSave("ITEMS_01.BIN", "game")
        overlay.mkdirs()
        File(overlay, "items_01.bin").writeBytes("mine".encodeToByteArray())
        val store = openSaveStore(gameDir, overlay)
        assertContentEquals("mine".encodeToByteArray(), store.read("ITEMS_01.BIN"))
    }

    @Test fun `writes persist to the overlay and never to the game directory`() {
        gameSave("ITEMS_01.BIN", "game")
        val store = openSaveStore(gameDir, overlay)
        store.write("ITEMS_01.BIN", "saved".encodeToByteArray())
        assertContentEquals("saved".encodeToByteArray(), File(overlay, "ITEMS_01.BIN").readBytes())
        assertContentEquals("game".encodeToByteArray(), File(gameDir, "SAVEGAME/ITEMS_01.BIN").readBytes())
        assertContentEquals("saved".encodeToByteArray(), openSaveStore(gameDir, overlay).read("ITEMS_01.BIN"))
    }

    @Test fun `working TMP files are neither persisted nor loaded from the overlay`() {
        gameSave("LVL01.TMP", "game")
        overlay.mkdirs()
        File(overlay, "LVL02.TMP").writeBytes("stale".encodeToByteArray())
        val store = openSaveStore(gameDir, overlay)
        store.write("LVL01.TMP", "work".encodeToByteArray())
        assertFalse(File(overlay, "LVL01.TMP").exists())
        assertNull(store.read("LVL02.TMP"))
        assertEquals(listOf("LVL02.TMP"), overlay.list()!!.toList())
    }
}
