package dev.pelotasplus.eob3.engine.world

import dev.pelotasplus.eob3.engine.vm.Vm

data class Square(val x: Int, val y: Int)

/** The party's level as far as they have walked it. */
class DungeonMap(
    val party: PartyState,
    val grid: LevelGrid,
    val visited: Set<Square>,
)

/** Remembers the squares the party have stood on, level by level. */
class Cartographer(private val reader: WorldReader = WorldReader()) {
    private val visited = mutableMapOf<Int, MutableSet<Square>>()
    private var lastRecorded: PartyState? = null

    fun follow(vm: Vm) {
        val party = reader.party(vm) ?: return
        if (party == lastRecorded || reader.levelGrid(vm) == null) return
        lastRecorded = party
        visited.getOrPut(party.level) { mutableSetOf() } += Square(party.x, party.y)
    }

    fun map(vm: Vm): DungeonMap? {
        val party = reader.party(vm) ?: return null
        val grid = reader.levelGrid(vm) ?: return null
        return DungeonMap(party, grid, visited(party.level))
    }

    fun visited(level: Int): Set<Square> = visited[level].orEmpty().toSet()

    /** What was walked, as kept beside a saved game. */
    fun written(): ByteArray = mapFile(visited)

    /** Replaces what was walked with [file]; nothing, or a file that cannot be read, leaves a blank map. */
    fun readBack(file: ByteArray?) {
        visited.clear()
        lastRecorded = null
        for ((level, squares) in file?.let(::readMapFile).orEmpty()) {
            visited[level] = squares.toMutableSet()
        }
    }
}

private const val MAP_FILE_VERSION = 1
private const val LEVEL_BYTES = LevelGrid.SIZE * LevelGrid.SIZE / 8

/** A version byte, then per level its number and a bit per square, row by row. */
fun mapFile(visited: Map<Int, Set<Square>>): ByteArray {
    val levels = visited.filterValues { it.isNotEmpty() }.entries.sortedBy { it.key }
    val out = ByteArray(1 + levels.size * (1 + LEVEL_BYTES))
    out[0] = MAP_FILE_VERSION.toByte()
    var at = 1
    for ((level, squares) in levels) {
        out[at] = level.toByte()
        for (square in squares) {
            if (square.x !in 0 until LevelGrid.SIZE || square.y !in 0 until LevelGrid.SIZE) continue
            val bit = square.y * LevelGrid.SIZE + square.x
            out[at + 1 + bit / 8] = (out[at + 1 + bit / 8].toInt() or (1 shl (bit % 8))).toByte()
        }
        at += 1 + LEVEL_BYTES
    }
    return out
}

private fun readMapFile(file: ByteArray): Map<Int, Set<Square>>? {
    if (file.isEmpty() || file[0].toInt() != MAP_FILE_VERSION || (file.size - 1) % (1 + LEVEL_BYTES) != 0) return null
    return (1 until file.size step 1 + LEVEL_BYTES).associate { at ->
        val level = file[at].toInt() and 0xFF
        level to buildSet {
            for (bit in 0 until LevelGrid.SIZE * LevelGrid.SIZE) {
                if (file[at + 1 + bit / 8].toInt() and (1 shl (bit % 8)) != 0) {
                    add(Square(bit % LevelGrid.SIZE, bit / LevelGrid.SIZE))
                }
            }
        }
    }
}
