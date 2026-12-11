package dev.pelotasplus.eob3.engine.vm

import dev.pelotasplus.eob3.engine.res.ResFile

/** The natives a test saw called, in order, each with its arguments. */
class RecordingNatives(private val answer: suspend (NativeCall, String, List<Int>) -> Int = { _, _, _ -> 0 }) : Natives {
    val calls = mutableListOf<Pair<String, List<Int>>>()

    override suspend fun call(call: NativeCall, name: String, args: List<Int>): Int {
        calls += name to args
        return answer(call, name, args)
    }
}

/** A game of one object, code 10, whose CREATE handler is the first thing [body] assembles. */
fun oneHandler(natives: List<String> = emptyList(), imports: List<Pair<String, String>> = emptyList(), staticSize: Int = 0, body: Asm.() -> Unit): ResFile {
    val asm = Asm()
    val create = asm.here
    asm.body()
    return syntheticGame(
        listOf(ObjectSpec(code = 10, name = "thing", staticSize = staticSize, exports = listOf("M:0" to "$create"), imports = imports, body = asm.build())),
        natives,
    )
}

suspend fun Vm.runCreate(index: Int = 1, args: List<Int> = emptyList()): Int {
    val instance = objects[index] ?: createInstance(ObjectIndex(index), ResourceId(10))
    return send(instance.index, MessageNumber.CREATE, args)
}
