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
        return DungeonMap(party, grid, visited[party.level].orEmpty().toSet())
    }
}
