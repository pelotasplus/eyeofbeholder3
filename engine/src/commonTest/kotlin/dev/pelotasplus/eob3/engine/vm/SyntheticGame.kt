package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.Le
import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.res.SyntheticRes
import dev.pelotasplus.eob3.engine.res.dictionary

/** One program for [syntheticGame]: its code resource is the 14-byte header followed by [body]. */
class ObjectSpec(
    val code: Int,
    val name: String,
    val parent: Int? = null,
    val staticSize: Int = 0,
    val exports: List<Pair<String, String>> = emptyList(),
    val imports: List<Pair<String, String>> = emptyList(),
    val body: ByteArray = ByteArray(0),
)

/**
 * A resource file holding [objects], with [natives] named in slot order. Code ids must lie in 10..63;
 * the import and export dictionaries take ids from 64 up.
 */
fun syntheticGame(
    objects: List<ObjectSpec>,
    natives: List<String> = emptyList(),
    extra: Map<Int, ByteArray> = emptyMap(),
): ResFile {
    val resources = mutableMapOf<Int, ByteArray>()
    resources.putAll(extra)
    val names = mutableListOf<Pair<String, String>>()
    var nextDictionary = 64
    for (o in objects) {
        require(o.code in 10..63)
        val imports = nextDictionary++
        val exports = nextDictionary++
        resources[o.code] = Le()
            .u16(o.staticSize).u32(imports.toLong()).u32(exports.toLong()).u32(o.parent?.toLong() ?: 0xFFFFFFFFL)
            .bytes(o.body)
            .toByteArray()
        resources[imports] = dictionary(o.imports)
        resources[exports] = dictionary(listOf("N:OBJECT" to o.name) + o.exports)
        names += o.name to "${o.code}"
    }
    resources[ResFile.ROED] = dictionary(names)
    resources[NATIVE_NAMES_ID] = dictionary(natives.mapIndexed { slot, name -> name to "${slot * 4}" })
    return ResFile(SyntheticRes.build(resources))
}
