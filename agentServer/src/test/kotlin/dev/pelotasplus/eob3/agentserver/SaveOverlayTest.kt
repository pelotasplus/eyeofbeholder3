package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.vm.VmFault
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    @Test fun `a scratch-only write does not create the overlay`() {
        openSaveStore(gameDir, overlay).write("LVL01.TMP", "work".encodeToByteArray())
        assertFalse(overlay.exists())
    }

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

    @Test fun `a save replaces case variants and leftover part files are ignored`() {
        overlay.mkdirs()
        File(overlay, "items_01.bin").writeBytes("old".encodeToByteArray())
        File(overlay, "ITEMS_02.BIN.part").writeBytes("half".encodeToByteArray())
        val store = openSaveStore(gameDir, overlay)
        assertNull(store.read("ITEMS_02.BIN.PART"))
        store.write("ITEMS_01.BIN", "new".encodeToByteArray())
        store.write("ITEMS_01.BIN", "newer".encodeToByteArray())
        val saved = overlay.listFiles()!!.filter { it.name.equals("ITEMS_01.BIN", ignoreCase = true) }
        assertEquals(1, saved.size)
        assertContentEquals("newer".encodeToByteArray(), saved.single().readBytes())
        assertContentEquals("newer".encodeToByteArray(), openSaveStore(gameDir, overlay).read("ITEMS_01.BIN"))
    }

    @Test fun `game saves behind symlinks are read and never written`() {
        val original = File(root, "original.bin").apply { writeBytes("orig".encodeToByteArray()) }
        Files.createSymbolicLink(File(gameDir, "SAVEGAME/ITEMS_01.BIN").toPath(), original.toPath())
        val store = openSaveStore(gameDir, overlay)
        assertContentEquals("orig".encodeToByteArray(), store.read("ITEMS_01.BIN"))
        store.write("ITEMS_01.BIN", "saved".encodeToByteArray())
        assertContentEquals("orig".encodeToByteArray(), original.readBytes())
        assertContentEquals("saved".encodeToByteArray(), File(overlay, "ITEMS_01.BIN").readBytes())
    }

    @Test fun `an overlay path that is a file is rejected`() {
        overlay.writeText("not a directory")
        assertFailsWith<IllegalArgumentException> { openSaveStore(gameDir, overlay) }
    }

    @Test fun `a failed save write is a VM fault, not an IO exception`() {
        val store = openSaveStore(gameDir, overlay)
        overlay.writeText("became a file")
        assertFailsWith<VmFault> { store.write("ITEMS_01.BIN", "x".encodeToByteArray()) }
    }

    @Test fun `a blank overlay setting means no overlay`() {
        assertNull(saveOverlayDir(listOf("game", ""), mapOf("EOB3_AGENT_SAVES" to " ")))
        assertEquals(File("/s"), saveOverlayDir(listOf("game", ""), mapOf("EOB3_AGENT_SAVES" to "/s")))
        assertEquals(File("/a"), saveOverlayDir(listOf("game", "/a"), mapOf("EOB3_AGENT_SAVES" to "/s")))
        assertNull(saveOverlayDir(listOf("game"), emptyMap()))
    }

    @Test fun `working TMP files are neither persisted nor loaded from the overlay`() {
        gameSave("LVL01.TMP", "game")
        overlay.mkdirs()
        File(overlay, "LVL02.TMP").writeBytes("stale".encodeToByteArray())
        val store = openSaveStore(gameDir, overlay)
        store.write("LVL01.TMP", "work".encodeToByteArray())
        store.write("lvl03.tmp", "work".encodeToByteArray())
        assertFalse(File(overlay, "LVL01.TMP").exists())
        assertNull(store.read("LVL02.TMP"))
        assertEquals(listOf("LVL02.TMP"), overlay.list()!!.toList())
    }
}
