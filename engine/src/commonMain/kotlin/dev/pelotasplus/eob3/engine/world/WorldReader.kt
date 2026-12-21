package dev.pelotasplus.eob3.engine.world

import dev.pelotasplus.eob3.engine.vm.ObjectClass
import dev.pelotasplus.eob3.engine.vm.Vm

/** Where the party stand: [facing] is 0..3 for N, E, S, W. */
data class PartyState(
    val level: Int,
    val x: Int,
    val y: Int,
    val facing: Int,
)

/** A level's squares as `lvlmap` bytes: [FLOOR] is open, anything else a wall. */
class LevelGrid(private val map: IntArray) {
    init {
        require(map.size == SIZE * SIZE) { "a level has ${SIZE * SIZE} squares" }
    }

    fun isFloor(x: Int, y: Int): Boolean = x in 0 until SIZE && y in 0 until SIZE && map[y * SIZE + x] == FLOOR

    companion object {
        const val SIZE = 32
        const val FLOOR = 0xFF
    }
}

/** Reads the game's world from the statics its programs export. */
class WorldReader {
    private val exportCache = mutableMapOf<ObjectClass, Map<String, Int>>()

    /** A class's `B:`, `W:` and `L:` exports, as offsets into its instance memory. */
    fun exportsOf(vm: Vm, cls: ObjectClass): Map<String, Int> =
        exportCache.getOrPut(cls) {
            buildMap {
                for (slot in cls.slots) {
                    for ((tag, value) in vm.res.table(slot.program.exports.value)) {
                        if (tag.length >= 3 && tag[1] == ':' && tag[0] in listOf('B', 'W', 'L')) {
                            val rel = value.substringBefore(',').toIntOrNull() ?: continue
                            val width = when (tag[0]) {
                                'B' -> 1
                                'W' -> 2
                                else -> 4
                            }
                            if (rel < 0 || rel.toLong() + width > slot.program.staticSize) continue
                            put(tag, slot.staticBase + rel)
                        }
                    }
                }
            }
        }

    fun party(vm: Vm): PartyState? {
        val kernel = vm.objects[0] ?: return null
        if (kernel.cls.name != "kernel") return null
        val exp = exportsOf(vm, kernel.cls)
        val lvlOff = exp["B:party_lvl"] ?: return null
        val xOff = exp["B:party_x"] ?: return null
        val yOff = exp["B:party_y"] ?: return null
        val fdirOff = exp["B:party_fdir"] ?: return null
        return PartyState(
            level = vm.memory.u8(kernel.memory + lvlOff),
            x = vm.memory.u8(kernel.memory + xOff),
            y = vm.memory.u8(kernel.memory + yOff),
            facing = vm.memory.u8(kernel.memory + fdirOff),
        )
    }

    /** The current level's 32x32 `lvlmap` squares, row by row, from the `dungeon` program. */
    fun levelGrid(vm: Vm): LevelGrid? {
        val dungeon = vm.objects.firstOrNull { it?.cls?.name == "dungeon" } ?: return null
        val mapOff = exportsOf(vm, dungeon.cls)["B:lvlmap"] ?: return null
        if (mapOff + LevelGrid.SIZE * LevelGrid.SIZE > dungeon.cls.instanceSize) return null
        return LevelGrid(IntArray(LevelGrid.SIZE * LevelGrid.SIZE) { vm.memory.u8(dungeon.memory + mapOff + it) })
    }
}
