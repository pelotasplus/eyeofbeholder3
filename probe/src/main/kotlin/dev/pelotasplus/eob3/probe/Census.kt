package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import kotlinx.serialization.Serializable

/**
 * One bytecode object: its code resource and what it imports. [calls] are the runtime's native
 * functions (`C:` entries, prefix stripped); [vars] are the variables it shares with other objects
 * (`B:`, `W:`, `L:` — byte, word, long — prefix kept).
 */
@Serializable
data class ObjectInfo(
    val name: String,
    val codeId: Int,
    val importId: Int,
    val exportId: Int,
    val parentId: Int?,
    val calls: List<String>,
    val vars: List<String>,
)

/**
 * Every object in the file. An object is a code resource `<name>` with `<name>.IMPT` and
 * `<name>.EXPT` beside it. The code starts with its own header:
 * ```
 *  0  u16  size of the object's static data
 *  2  u32  import table resource id
 *  6  u32  export table resource id
 * 10  u32  parent object's code resource id, 0xFFFFFFFF for none
 * ```
 * The import table is a dictionary like any other (see [ResFile.table]).
 */
fun census(res: ResFile): List<ObjectInfo> {
    val names = res.nameToId()
    return names.keys
        .filter { "$it.IMPT" in names && "$it.EXPT" in names }
        .map { name ->
            val codeId = names.getValue(name)
            if (codeId !in res) throw ResFormatException("code $name: resource $codeId is not in the file")
            val header = Bytes(res.bytesOf(codeId), "code $name")
            val importId = header.id(2)
            val exportId = header.id(6)
            val parentId = if (header.u32(10) == NO_PARENT) null else header.id(10)
            for ((what, id) in listOf("import table" to importId, "export table" to exportId, "parent" to parentId)) {
                if (id != null && id !in res) header.fail("$what $id is not in the file")
            }
            val calls = mutableListOf<String>()
            val vars = mutableListOf<String>()
            res.table(exportId) // validate the export dictionary
            for ((key, _) in res.table(importId)) {
                when (key.substringBefore(':', missingDelimiterValue = "")) {
                    "C" -> calls += key.removePrefix("C:")
                    "B", "W", "L" -> vars += key
                    else -> throw ResFormatException("$name imports \"$key\", which is neither a call nor a variable")
                }
            }
            ObjectInfo(
                name = name,
                codeId = codeId,
                importId = importId,
                exportId = exportId,
                parentId = parentId,
                calls = calls,
                vars = vars,
            )
        }
}

/** How many objects import each runtime call. */
fun callCounts(objects: List<ObjectInfo>): Map<String, Int> =
    objects.flatMap { it.calls.distinct() }.groupingBy { it }.eachCount().toSortedMap()

private const val NO_PARENT = 0xFFFFFFFFL
