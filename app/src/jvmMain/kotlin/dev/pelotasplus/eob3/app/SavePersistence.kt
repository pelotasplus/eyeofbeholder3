package dev.pelotasplus.eob3.app

import java.io.File

actual object SavePersistence {
    private val dir: File
        get() = File(System.getProperty("user.home"), ".eob3/saves")

    actual fun loadOverlay(): Map<String, ByteArray> {
        val root = dir
        if (!root.isDirectory) return emptyMap()
        return root.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".TMP", ignoreCase = true) }
            ?.associate { it.name.uppercase() to it.readBytes() }
            .orEmpty()
    }

    actual fun persist(name: String, data: ByteArray) {
        if (name.endsWith(".TMP", ignoreCase = true)) return
        val root = dir
        root.mkdirs()
        File(root, name).writeBytes(data)
    }
}
