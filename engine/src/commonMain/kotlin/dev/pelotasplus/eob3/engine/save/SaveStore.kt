package dev.pelotasplus.eob3.engine.save

import dev.pelotasplus.eob3.engine.vm.VmFault
import kotlin.jvm.JvmInline

@JvmInline
value class SaveSlot(val value: Int) {
    init {
        if (value !in 0 until NUM_SAVEGAMES) throw VmFault("save slot $value is out of range")
    }

    override fun toString() = "save slot $value"

    companion object {
        const val NUM_SAVEGAMES = 12
        const val MAX_TITLE_LEN = 26
    }
}

class SaveStore(
    initial: Map<String, ByteArray> = emptyMap(),
    private val onWrite: (String, ByteArray) -> Unit = { _, _ -> },
) {
    private val files = mutableMapOf<String, ByteArray>()
    private val titles = Array(SaveSlot.NUM_SAVEGAMES) { "" }

    init {
        for ((name, data) in initial) {
            files[normalize(name)] = data.copyOf()
        }
    }

    fun read(name: String): ByteArray? = files[normalize(name)]?.copyOf()

    fun write(name: String, data: ByteArray) {
        val key = normalize(name)
        val copy = data.copyOf()
        files[key] = copy
        onWrite(key, copy.copyOf())
    }

    fun exists(name: String): Boolean = normalize(name) in files

    fun copy(src: String, dst: String): Boolean {
        val data = read(src) ?: return false
        write(dst, data)
        return true
    }

    fun readDirectory() {
        val raw = read(SAVEDIR_NAME) ?: throw VmFault("$SAVEDIR_NAME is missing")
        val lines = decodeLatin1(raw).replace("\r\n", "\n").split("\n")
        val read = Array(SaveSlot.NUM_SAVEGAMES) { i -> lines.getOrElse(i) { "" } }
        for (line in read) validateTitle(line)
        for (i in read.indices) titles[i] = read[i].take(SaveSlot.MAX_TITLE_LEN)
    }

    fun writeDirectory() {
        val text = titles.joinToString("\r\n", postfix = "\r\n")
        write(SAVEDIR_NAME, encodeLatin1(text))
    }

    fun title(slot: SaveSlot): String = titles[slot.value]

    fun setTitle(slot: SaveSlot, title: String) {
        validateTitle(title)
        titles[slot.value] = title.take(SaveSlot.MAX_TITLE_LEN)
    }

    private fun validateTitle(title: String) {
        if (title.any { it.code > 0xFF }) throw VmFault("save title contains a character above 255")
        if (title.any { it == '\r' || it == '\n' }) throw VmFault("save title contains a line break")
        if (title.any { it.code == 0 }) throw VmFault("save title contains a NUL")
    }

    companion object {
        const val SAVEDIR_NAME = "SAVEGAME.DIR"
        private fun normalize(name: String) = name.substringAfterLast('/').substringAfterLast('\\').uppercase()
    }
}

private fun decodeLatin1(bytes: ByteArray): String =
    CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() }.concatToString()

private fun encodeLatin1(text: String): ByteArray =
    ByteArray(text.length) { (text[it].code and 0xFF).toByte() }
