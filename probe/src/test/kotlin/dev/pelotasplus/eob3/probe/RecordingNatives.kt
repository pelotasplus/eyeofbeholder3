package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ProcessExit
import java.security.MessageDigest

class RecordingNatives {
    private val entries = mutableListOf<TraceEntry>()
    private var depth = 0

    val calls: List<TraceEntry> get() = entries

    fun around(next: Natives): Natives = Natives { call, name, args ->
        val index = entries.size
        val entryDepth = depth
        entries += TraceEntry(
            call = 0,
            name = name,
            cycle = 0,
            depth = entryDepth,
            args = args.map { it.toLong() and 0xFFFFFFFFL },
        )
        depth++
        try {
            val result = next.call(call, name, args)
            entries[index] = entries[index].copy(ret = result.toLong() and 0xFFFFFFFFL)
            result
        } catch (exit: ProcessExit) {
            entries[index] = entries[index].copy(unwound = true)
            throw exit
        } finally {
            depth--
        }
    }
}

fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
