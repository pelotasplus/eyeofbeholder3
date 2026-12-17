package dev.pelotasplus.eob3.app

import java.io.File

actual object SavePersistence {
    private val dir: File
        get() = File(System.getProperty("user.home"), ".eob3/saves")

    actual fun loadOverlay(): Map<String, ByteArray> = loadSaveOverlay(dir)

    actual fun persist(name: String, data: ByteArray) {
        writeSaveFile(dir, name, data)
    }
}

internal fun loadSaveOverlay(root: File): Map<String, ByteArray> {
    if (!root.isDirectory) return emptyMap()
    return root.listFiles()
        ?.filter { it.isFile && !it.name.endsWith(".TMP", ignoreCase = true) }
        ?.associate { it.name.uppercase() to it.readBytes() }
        .orEmpty()
}

internal fun writeSaveFile(root: File, name: String, data: ByteArray) {
    if (name.endsWith(".TMP", ignoreCase = true)) return
    root.mkdirs()
    val target = File(root, name)
    val temp = File(root, "$name.tmp")
    temp.writeBytes(data)
    if (!temp.renameTo(target)) {
        target.writeBytes(data)
        temp.delete()
    }
}
