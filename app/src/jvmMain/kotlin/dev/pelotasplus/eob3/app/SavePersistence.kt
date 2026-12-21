package dev.pelotasplus.eob3.app

import java.io.File
import java.io.IOException

actual object SavePersistence {
    private val dir: File
        get() = saveDirectory(System.getProperty("os.name").orEmpty(), System.getProperty("user.home"), System.getenv())

    actual fun loadOverlay(): Map<String, ByteArray> = loadSaveOverlay(dir)

    actual fun persist(name: String, data: ByteArray): Boolean = writeSaveFile(dir, name, data)
}

/** Where the desktop keeps its saves, following whatever each system expects. */
internal fun saveDirectory(osName: String, home: String, env: Map<String, String>): File {
    val os = osName.lowercase()
    val appData = when {
        os.contains("mac") -> "$home/Library/Application Support"
        os.contains("win") -> env["APPDATA"] ?: "$home/AppData/Roaming"
        else -> env["XDG_DATA_HOME"] ?: "$home/.local/share"
    }
    return File("$appData/EyeOfBeholder3/saves")
}

internal fun loadSaveOverlay(root: File): Map<String, ByteArray> {
    if (!root.isDirectory) return emptyMap()
    return root.listFiles()
        ?.filter { it.isFile && !it.name.endsWith(".TMP", ignoreCase = true) }
        ?.associate { it.name.uppercase() to it.readBytes() }
        .orEmpty()
}

internal fun writeSaveFile(root: File, name: String, data: ByteArray): Boolean {
    if (name.endsWith(".TMP", ignoreCase = true)) return true
    return try {
        root.mkdirs()
        val target = File(root, name)
        val temp = File(root, "$name.tmp")
        temp.writeBytes(data)
        if (!temp.renameTo(target)) {
            target.writeBytes(data)
            temp.delete()
        }
        true
    } catch (_: IOException) {
        false
    }
}
