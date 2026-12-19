package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.save.SaveStore
import java.io.File

/**
 * The game's SAVEGAME files, with [overlayDir] (when given) layered on top: its files win, and every
 * save the game writes goes there, so camp saves survive a restart without touching [gameDir].
 * LVLxx.TMP and ITEMS.TMP are the running game's scratch state and are never kept.
 */
internal fun openSaveStore(gameDir: File, overlayDir: File?): SaveStore {
    val base = readSaves(File(gameDir, "SAVEGAME"))
    if (overlayDir == null) return SaveStore(base)
    val overlay = readSaves(overlayDir).filterKeys { !isScratch(it) }
    return SaveStore(base + overlay) { name, data ->
        if (!isScratch(name)) {
            overlayDir.mkdirs()
            val temp = File(overlayDir, "$name.part")
            temp.writeBytes(data)
            val target = File(overlayDir, name)
            if (!temp.renameTo(target)) {
                target.writeBytes(data)
                temp.delete()
            }
        }
    }
}

private fun readSaves(dir: File): Map<String, ByteArray> =
    dir.listFiles()
        ?.filter { it.isFile && !it.name.endsWith(".part") }
        ?.associate { it.name.uppercase() to it.readBytes() }
        .orEmpty()

private fun isScratch(name: String): Boolean = name.endsWith(".TMP", ignoreCase = true)
