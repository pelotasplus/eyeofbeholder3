package dev.pelotasplus.eob3.app

import java.io.File
import java.io.IOException

actual object SavePersistence {
    private var rootDir: File? = null

    fun init(filesDir: File) {
        rootDir = File(filesDir, "eob3-saves")
    }

    actual fun loadOverlay(): Map<String, ByteArray> {
        val root = rootDir ?: return emptyMap()
        if (!root.isDirectory) return emptyMap()
        return root.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".TMP", ignoreCase = true) }
            ?.associate { it.name.uppercase() to it.readBytes() }
            .orEmpty()
    }

    actual fun persist(name: String, data: ByteArray): Boolean {
        if (name.endsWith(".TMP", ignoreCase = true)) return true
        val root = rootDir ?: return false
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
}
