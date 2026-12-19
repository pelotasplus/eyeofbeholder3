package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.save.SaveStore
import dev.pelotasplus.eob3.engine.vm.VmFault
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

private const val PART = ".part"

/** The overlay directory from argument 1, else EOB3_AGENT_SAVES; blank means none. */
internal fun saveOverlayDir(args: List<String>, env: Map<String, String>): File? =
    (args.getOrNull(1)?.takeIf { it.isNotBlank() } ?: env["EOB3_AGENT_SAVES"]?.takeIf { it.isNotBlank() })
        ?.let(::File)

/**
 * The game's SAVEGAME files, with [overlayDir] (when given) layered on top: its files win, and every
 * save the game writes goes there, so camp saves survive a restart without touching [gameDir].
 * LVLxx.TMP and ITEMS.TMP are the running game's scratch state and are never kept.
 */
internal fun openSaveStore(gameDir: File, overlayDir: File?): SaveStore {
    val base = readSaves(File(gameDir, "SAVEGAME"), keepScratch = true)
    if (overlayDir == null) return SaveStore(base)
    require(!overlayDir.exists() || overlayDir.isDirectory) { "save overlay $overlayDir is not a directory" }
    return SaveStore(base + readSaves(overlayDir, keepScratch = false)) { name, data ->
        if (!isScratch(name)) {
            try {
                persist(overlayDir, name, data)
            } catch (e: IOException) {
                throw VmFault("cannot save $name to $overlayDir: ${e.message}", e)
            }
        }
    }
}

private fun persist(dir: File, name: String, data: ByteArray) {
    if (!dir.isDirectory && !dir.mkdirs()) throw IOException("cannot create directory")
    val target = File(dir, name)
    val temp = File(dir, "$name$PART")
    try {
        temp.writeBytes(data)
        try {
            Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), REPLACE_EXISTING)
        }
    } finally {
        temp.delete()
    }
    dir.listFiles()
        ?.filter { it.isFile && it.name != name && it.name.equals(name, ignoreCase = true) }
        ?.filterNot { Files.isSameFile(it.toPath(), target.toPath()) }
        ?.forEach { it.delete() }
}

private fun readSaves(dir: File, keepScratch: Boolean): Map<String, ByteArray> =
    dir.listFiles()
        ?.filter { it.isFile && !it.name.endsWith(PART, ignoreCase = true) && (keepScratch || !isScratch(it.name)) }
        ?.associate { it.name.uppercase() to it.readBytes() }
        .orEmpty()

private fun isScratch(name: String): Boolean = name.endsWith(".TMP", ignoreCase = true)
