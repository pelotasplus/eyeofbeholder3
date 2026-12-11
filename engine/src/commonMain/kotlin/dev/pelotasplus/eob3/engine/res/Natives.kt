package dev.pelotasplus.eob3.engine.res

/** The dictionary that names the runtime's native functions. */
const val NATIVE_NAMES_ID = 3

/**
 * Slot in the runtime's table of far pointers → the function's name. Each name's value is its byte
 * offset into that table; a name whose value is not a number is handled by the interpreter itself
 * and has no slot.
 */
fun nativeTable(res: ResFile): Map<Int, String> {
    val table = HashMap<Int, String>()
    for ((name, value) in res.table(NATIVE_NAMES_ID)) {
        val offset = value.toIntOrNull() ?: continue
        if (offset < 0 || offset % FAR_POINTER != 0) throw ResFormatException("native $name at byte $offset is not a slot")
        val previous = table.put(offset / FAR_POINTER, name)
        if (previous != null) throw ResFormatException("natives $previous and $name share byte $offset")
    }
    return table.entries.sortedBy { it.key }.associate { it.key to it.value }
}

private const val FAR_POINTER = 4
