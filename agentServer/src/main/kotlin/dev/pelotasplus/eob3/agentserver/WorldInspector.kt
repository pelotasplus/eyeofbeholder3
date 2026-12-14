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
)

class WorldInspector {
    private val exportCache = mutableMapOf<ObjectClass, Map<String, Int>>()

    private fun exportsOf(vm: Vm, cls: ObjectClass): Map<String, Int> =
        exportCache.getOrPut(cls) {
            buildMap {
                for (slot in cls.slots) {
                    for ((tag, value) in vm.res.table(slot.program.exports.value)) {
                        if (tag.firstOrNull() in listOf('B', 'W', 'L')) {
                            val rel = value.substringBefore(',').toIntOrNull() ?: continue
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
                    val item = vm.memory.u16(inst.memory + invOff + s * 2).toShort().toInt()
                    if (item != -1 && item != 0) invCount++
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
        for (idx in 1000 until 2000) {
            val inst = vm.objects[idx] ?: continue
            entityIfNearby(vm, inst, party, radius)?.let { out += it }
        }
        return out.sortedWith(compareBy<EntityInfo> { it.distance }.thenBy { it.index })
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
        )
    }
}
