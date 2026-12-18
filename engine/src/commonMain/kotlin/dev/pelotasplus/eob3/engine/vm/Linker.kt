package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile

class LinkException(message: String) : RuntimeException(message)

/**
 * One class of an object's chain as linked into it.
 *
 * Both fixup tables are keyed by the byte offset a handler of this class names in its code:
 * [nativeFixups] gives the native it calls, [externFixups] the offset, inside the object it reaches,
 * of the variable it reads or writes.
 */
class ClassSlot(
    val code: ResourceId,
    val program: Program,
    val staticBase: Int,
    val nativeFixups: Map<Int, String>,
    val externFixups: Map<Int, Int>,
)

data class Handler(val slot: ClassSlot, val offset: Int)

/**
 * [slots] run from the root class to the object's own. Each message's handlers run the other way,
 * the object's own first, so passing a message on goes to the next in its list.
 */
class ObjectClass(
    val name: String,
    val slots: List<ClassSlot>,
    val handlers: Map<MessageNumber, List<Handler>>,
    val instanceSize: Int,
)

/** Every instance starts with a header this size; the statics follow it. */
const val INSTANCE_HEADER_SIZE = 4

/** Deeper than any chain in the game; a chain that loops back on itself stops here. */
private const val MAX_DEPTH = 16

fun link(res: ResFile, code: ResourceId): ObjectClass {
    val chain = generateSequence(program(res, code)) { p -> p.parent?.let { program(res, it) } }
        .take(MAX_DEPTH + 1).toList()
    if (chain.size > MAX_DEPTH) throw LinkException("$code has more than $MAX_DEPTH classes in its chain")
    val natives = res.table(NATIVE_NAMES_ID).filter { it.second.toIntOrNull() != null }.map { it.first }.toSet()

    val slots = mutableListOf<ClassSlot>()
    var base = INSTANCE_HEADER_SIZE
    for (p in chain.asReversed()) {
        val nativeFixups = mutableMapOf<Int, String>()
        val externFixups = mutableMapOf<Int, Int>()
        for ((tag, def) in res.table(p.imports.value)) {
            when (tag.firstOrNull()) {
                'C' -> {
                    val name = importName(p, tag, 'C')
                    if (name !in natives) throw LinkException("${p.code}: no native named \"$name\"")
                    nativeFixups[number(def, p, tag)] = name
                }
                'B', 'W', 'L' -> {
                    importName(p, tag, tag[0])
                    val parts = def.split(',')
                    if (parts.size != 2) throw LinkException("${p.code}: extern $tag has \"$def\", not offset,source")
                    val context = "extern $tag"
                    externFixups[number(parts[0], p, context)] =
                        externOffset(res, ResourceId(number(parts[1], p, context)), tag)
                }
                else -> throw LinkException("${p.code}: import $tag has an unknown type")
            }
        }
        slots += ClassSlot(p.code, p, base, nativeFixups, externFixups)
        base += p.staticSize
    }

    val handlers = mutableMapOf<MessageNumber, MutableList<Handler>>()
    for (slot in slots.asReversed()) {
        for ((tag, def) in res.table(slot.program.exports.value)) {
            if (!tag.startsWith("M:")) continue
            val message = MessageNumber(number(tag.substring(2), slot.program, tag))
            handlers.getOrPut(message) { mutableListOf() } += Handler(slot, number(def, slot.program, tag))
        }
    }

    val name = res.nameToId().entries.firstOrNull { it.value == code.value }?.key ?: "#${code.value}"
    return ObjectClass(name, slots, handlers, base)
}

/**
 * Where [tag] sits inside an object of class [source]: found in the first class up from [source]
 * that exports it, past the header and the statics of every class above that one.
 */
private fun externOffset(res: ResFile, source: ResourceId, tag: String): Int {
    var offset = INSTANCE_HEADER_SIZE
    var found = false
    var at: ResourceId? = source
    var depth = 0
    while (at != null) {
        if (++depth > MAX_DEPTH) {
            throw LinkException("class ${source.value} has more than $MAX_DEPTH classes in its chain")
        }
        val p = program(res, at)
        if (found) {
            offset += p.staticSize
        } else {
            val def = res.table(p.exports.value).firstOrNull { it.first == tag }?.second
            if (def != null) {
                found = true
                offset += number(def.substringBefore(','), p, tag)
            }
        }
        at = p.parent
    }
    if (!found) throw LinkException("no class from ${source} up exports $tag")
    return offset
}

private fun program(res: ResFile, code: ResourceId): Program {
    if (code.value !in res) throw LinkException("no program $code")
    return Program(code, res.bytesOf(code.value))
}

private fun number(text: String, p: Program, tag: String): Int =
    text.toIntOrNull() ?: throw LinkException("${p.code}: $tag has \"$text\", not a number")

private fun importName(p: Program, tag: String, kind: Char): String {
    if (!tag.startsWith("$kind:") || tag.length < 3) throw LinkException("${p.code}: import $tag is not $kind:name")
    return tag.substring(2)
}
