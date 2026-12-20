package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.vm.Instance
import dev.pelotasplus.eob3.engine.vm.ObjectClass
import dev.pelotasplus.eob3.engine.vm.Vm
import kotlin.math.abs

data class PcInfo(
    val index: Int,
    val slot: Int,
    val name: String,
    val hp: Int,
    val maxHp: Int,
    val food: Int,
    val status: Int,
    val arrows: Int,
    val inventoryCount: Int,
)

data class EntityInfo(
    val index: Int,
    val name: String,
    val x: Int,
    val y: Int,
    val region: Int,
    val distance: Int,
    val decflags: Int = 0,
)

data class InventoryItem(
    val invSlot: Int,
    val itemIndex: Int,
    val className: String,
)

data class PcInventory(
    val slot: Int,
    val name: String,
    val items: List<InventoryItem>,
)

data class ObjectFields(
    val index: Int,
    val className: String,
    val name: String?,
    val fields: Map<String, Int>,
)

/** One link of a square's object chain in `lvlobj` [layer]; [className] is null when the slot is empty. */
data class CellObject(
    val layer: Int,
    val index: Int,
    val className: String?,
)

data class ObjectSummary(
    val index: Int,
    val className: String,
    val name: String?,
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

/** Enough for the whole 32x32 level from any square. */
const val MAX_MAP_RADIUS = 31
private const val FIRST_ENTITY_SLOT = 1000
private const val LAST_ENTITY_SLOT = 1999
private const val LVLOBJ_LAYERS = 3

internal val ENTITY_ORDER: Comparator<EntityInfo> =
    compareBy<EntityInfo> { it.distance }.thenBy { it.index }

class WorldInspector {
    private val exportCache = mutableMapOf<ObjectClass, Map<String, Int>>()

    private fun exportsOf(vm: Vm, cls: ObjectClass): Map<String, Int> =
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

    fun readPartyState(vm: Vm): PartyState? {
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

    fun readPartyMembers(vm: Vm): List<PcInfo> {
        val out = mutableListOf<PcInfo>()
        for (idx in 32..47) {
            val inst = vm.objects[idx] ?: continue
            val exp = exportsOf(vm, inst.cls)
            val nameOff = exp["B:name"] ?: continue
            val hptsOff = exp["W:hpts"] ?: continue
            val hmaxOff = exp["W:hmax"] ?: continue
            val foodOff = exp["W:food"] ?: continue
            val statOff = exp["B:PCstat"] ?: continue
            val pcNumOff = exp["B:PC_num"] ?: continue
            val slot = vm.memory.u8(inst.memory + pcNumOff)
            if (slot !in 0..5) continue
            val arrowsOff = exp["W:arrows"]
            val invOff = exp["W:inventory"]

            var invCount = 0
            if (invOff != null) {
                for (s in 0 until 26) {
                    val item = inventoryWord(vm, inst, invOff, s) ?: break
                    if (item > 0) invCount++
                }
            }
            out += PcInfo(
                index = idx,
                slot = slot,
                name = vm.memory.cString(inst.memory + nameOff),
                hp = vm.memory.u16(inst.memory + hptsOff).toShort().toInt(),
                maxHp = vm.memory.u16(inst.memory + hmaxOff).toShort().toInt(),
                food = vm.memory.u16(inst.memory + foodOff).toShort().toInt(),
                status = vm.memory.u8(inst.memory + statOff),
                arrows = arrowsOff?.let { vm.memory.u16(inst.memory + it) } ?: 0,
                inventoryCount = invCount,
            )
        }
        return out.sortedBy { it.slot }
    }

    fun readNearbyEntities(vm: Vm, party: PartyState, radius: Int): List<EntityInfo> {
        val out = mutableListOf<EntityInfo>()
        for (idx in FIRST_ENTITY_SLOT..LAST_ENTITY_SLOT) {
            val inst = vm.objects[idx] ?: continue
            entityIfNearby(vm, inst, party, radius)?.let { out += it }
        }
        return out.sortedWith(ENTITY_ORDER)
    }

    private fun entityIfNearby(vm: Vm, inst: Instance, party: PartyState, radius: Int): EntityInfo? {
        val exp = exportsOf(vm, inst.cls)
        val xOff = exp["B:x"] ?: return null
        val yOff = exp["B:y"] ?: return null
        val regionOff = exp["B:region"] ?: return null
        val x = vm.memory.u8(inst.memory + xOff)
        val y = vm.memory.u8(inst.memory + yOff)
        val dist = maxOf(abs(x - party.x), abs(y - party.y))
        if (dist > radius) return null
        return EntityInfo(
            index = inst.index.value,
            name = inst.cls.name,
            x = x,
            y = y,
            region = vm.memory.u8(inst.memory + regionOff),
            distance = dist,
            decflags = exp["W:decflags"]?.let { vm.memory.u16(inst.memory + it).toShort().toInt() } ?: 0,
        )
    }

    fun readInventory(vm: Vm, pcSlot: Int? = null): List<PcInventory> {
        val out = mutableListOf<PcInventory>()
        for (idx in 32..47) {
            val inst = vm.objects[idx] ?: continue
            val exp = exportsOf(vm, inst.cls)
            val nameOff = exp["B:name"] ?: continue
            val pcNumOff = exp["B:PC_num"] ?: continue
            val invOff = exp["W:inventory"] ?: continue
            val slot = vm.memory.u8(inst.memory + pcNumOff)
            if (slot !in 0..5) continue
            if (pcSlot != null && slot != pcSlot) continue
            val items = mutableListOf<InventoryItem>()
            for (s in 0 until 26) {
                val itemIdx = inventoryWord(vm, inst, invOff, s) ?: break
                if (itemIdx <= 0) continue
                val clsName = vm.objects.getOrNull(itemIdx)?.cls?.name ?: "obj#$itemIdx"
                items += InventoryItem(invSlot = s, itemIndex = itemIdx, className = clsName)
            }
            out += PcInventory(
                slot = slot,
                name = vm.memory.cString(inst.memory + nameOff),
                items = items,
            )
        }
        return out.sortedBy { it.slot }
    }

    private fun inventoryWord(vm: Vm, inst: Instance, invOff: Int, slot: Int): Int? {
        val at = invOff.toLong() + slot * 2L
        if (at < 0 || at + 2 > inst.cls.instanceSize.toLong()) return null
        return vm.memory.u16(inst.memory + at.toInt()).toShort().toInt()
    }

    /** The current level's 32x32 `lvlmap` squares, row by row, from the `dungeon` program. */
    fun readLevelGrid(vm: Vm): LevelGrid? {
        val dungeon = vm.objects.firstOrNull { it?.cls?.name == "dungeon" } ?: return null
        val mapOff = exportsOf(vm, dungeon.cls)["B:lvlmap"] ?: return null
        if (mapOff + LevelGrid.SIZE * LevelGrid.SIZE > dungeon.cls.instanceSize) return null
        return LevelGrid(IntArray(LevelGrid.SIZE * LevelGrid.SIZE) { vm.memory.u8(dungeon.memory + mapOff + it) })
    }

    /**
     * The objects the dungeon's `lvlobj` lists on square ([x], [y]) in each of its layers,
     * following each object's `next`. A layer's walk stops at an empty slot or an object already seen.
     */
    fun readCellChain(vm: Vm, x: Int, y: Int): List<CellObject>? {
        if (x !in 0 until LevelGrid.SIZE || y !in 0 until LevelGrid.SIZE) return null
        val dungeon = vm.objects.firstOrNull { it?.cls?.name == "dungeon" } ?: return null
        val heads = exportsOf(vm, dungeon.cls)["W:lvlobj"] ?: return null
        val cells = LevelGrid.SIZE * LevelGrid.SIZE
        if (heads + LVLOBJ_LAYERS * cells * 2 > dungeon.cls.instanceSize) return null
        return (0 until LVLOBJ_LAYERS).flatMap { layer ->
            val chain = mutableListOf<CellObject>()
            val head = dungeon.memory + heads + (layer * cells + y * LevelGrid.SIZE + x) * 2
            var index = vm.memory.u16(head).toShort().toInt()
            while (index >= 0 && chain.none { it.index == index }) {
                val inst = vm.objects.getOrNull(index)
                chain += CellObject(layer, index, inst?.cls?.name)
                val next = inst?.let { exportsOf(vm, it.cls)["W:next"] } ?: break
                index = vm.memory.u16(inst.memory + next).toShort().toInt()
            }
            chain
        }
    }

    private fun gridGlyph(grid: LevelGrid, x: Int, y: Int, here: List<EntityInfo>?): Char? = when {
        !grid.isFloor(x, y) -> '#'
        here == null -> null
        here.any { it.name.endsWith(" door") || it.name == "door" } -> 'D'
        here.any { it.name == "solid wall" } -> '#'
        else -> null
    }

    fun renderAsciiMap(party: PartyState, entities: List<EntityInfo>, radius: Int, grid: LevelGrid? = null): String {
        val r = radius.coerceIn(1, MAX_MAP_RADIUS)
        val shown = if (grid == null) entities else entities.filterNot { it.name == "solid wall" && it.decflags and 0x8000 != 0 }
        val byCoord = shown.groupBy { it.x to it.y }
        val partyGlyph = when (party.facing) {
            0 -> '^'
            1 -> '>'
            2 -> 'v'
            3 -> '<'
            else -> '@'
        }
        return buildString {
            appendLine("Level ${party.level} party=(${party.x},${party.y}) facing=$partyGlyph radius=$r")
            for (dy in -r..r) {
                val y = party.y + dy
                append(y.toString().padStart(2))
                append(' ')
                for (dx in -r..r) {
                    val x = party.x + dx
                    val here = byCoord[x to y]
                    val ch = when {
                        dx == 0 && dy == 0 -> partyGlyph
                        else -> grid?.let { gridGlyph(it, x, y, here) }
                            ?: here?.first()?.name?.firstOrNull()?.uppercaseChar()
                            ?: if (here != null) 'E' else '.'
                    }
                    append(ch)
                }
                appendLine()
            }
            if (grid != null) appendLine("# wall, D door, letter = first letter of an entity (see entities)")
        }
    }

    fun readObjectFields(vm: Vm, index: Int): ObjectFields? {
        val inst = vm.objects.getOrNull(index) ?: return null
        val exp = exportsOf(vm, inst.cls)
        val size = inst.cls.instanceSize
        var strName: String? = null
        val fields = linkedMapOf<String, Int>()
        for ((tag, off) in exp.entries.sortedBy { it.value }) {
            val kind = tag.firstOrNull() ?: continue
            val fieldName = tag.substring(2)
            if (tag == "B:name" && off < size) {
                strName = vm.memory.cString(inst.memory + off)
            }
            when (kind) {
                'B' -> if (off + 1 <= size) fields[fieldName] = vm.memory.u8(inst.memory + off)
                'W' -> if (off + 2 <= size) fields[fieldName] = vm.memory.u16(inst.memory + off).toShort().toInt()
                'L' -> if (off + 4 <= size) fields[fieldName] = vm.memory.u32(inst.memory + off)
            }
        }
        return ObjectFields(
            index = index,
            className = inst.cls.name,
            name = strName,
            fields = fields,
        )
    }

    fun listObjects(vm: Vm, fromIndex: Int, toIndex: Int): List<ObjectSummary> {
        if (fromIndex > toIndex || toIndex < 0 || fromIndex >= vm.objects.size) return emptyList()
        val lo = fromIndex.coerceAtLeast(0)
        val hi = toIndex.coerceAtMost(vm.objects.size - 1)
        val out = mutableListOf<ObjectSummary>()
        for (idx in lo..hi) {
            val inst = vm.objects[idx] ?: continue
            val exp = exportsOf(vm, inst.cls)
            val nameOff = exp["B:name"]
            val strName = if (nameOff != null && nameOff < inst.cls.instanceSize) {
                vm.memory.cString(inst.memory + nameOff).ifBlank { null }
            } else {
                null
            }
            out += ObjectSummary(index = idx, className = inst.cls.name, name = strName)
        }
        return out
    }
}
