package dev.pelotasplus.eob3.probe

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Every native call a reference run made, in the order made, up to where the title first waits for
 * input. A native can run scripts that call natives in turn: [TraceEntry.depth] counts how many calls
 * were still open around this one.
 */
@Serializable
data class Trace(val source: String, val stopsAt: StopPoint, val calls: List<TraceEntry>)

@Serializable
data class StopPoint(val site: String, val cycle: Long)

/**
 * [call] is the slot in the runtime's native table, [args] the 32-bit arguments as pushed, and [ret]
 * the DX:AX result, or null when the call never returned. [unwound] marks a call whose stack was given
 * up without a return, as when a native ends the process; one with neither was still running when
 * the trace stopped.
 */
@Serializable
data class TraceEntry(
    val call: Int,
    val name: String,
    val cycle: Long,
    val depth: Int,
    val args: List<Long>,
    val ret: Long? = null,
    val unwound: Boolean = false,
)

private val json = Json { ignoreUnknownKeys = true }

fun loadTrace(file: File = File("fixtures/eob3/trace-boot-to-title.json")): List<TraceEntry> =
    json.decodeFromString<Trace>(file.readText()).calls
