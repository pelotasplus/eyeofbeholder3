package dev.pelotasplus.eob3.engine.save

import dev.pelotasplus.eob3.engine.vm.MessageNumber
import dev.pelotasplus.eob3.engine.vm.NativeCall
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.VmFault

private const val BINARY_MAGIC: Byte = 26
private const val IHDR_SIZE = 4
private const val CDESC_SIZE = 8
private const val EMPTY_SLOT = -1

const val FIRST_ITEM = 0
const val LAST_ITEM = 999
const val FIRST_LVL_OBJ = 1000
const val LAST_LVL_OBJ = 1999
const val NUM_LEVELS = 14

fun itemsBinName(slot: Int): String = "ITEMS_${twoDigit(slot)}.BIN"
fun lvlBinName(lvl: Int, slot: Int): String = "LVL${twoDigit(lvl)}_${twoDigit(slot)}.BIN"
/** What the party walked, kept beside the slot's saved game. */
fun mapBinName(slot: Int): String = "MAP_${twoDigit(slot)}.BIN"
fun lvlTmpName(lvl: Int): String = "LVL${twoDigit(lvl)}.TMP"
const val ITM_TMP_NAME = "ITEMS.TMP"

private fun twoDigit(n: Int): String = n.toString().padStart(2, '0')

fun saveRange(vm: Vm, store: SaveStore, filename: String, first: Int, last: Int) {
    if (first < 0 || last >= ObjectIndex.NUM_OBJECTS) {
        throw VmFault("object range $first..$last is outside the object list")
    }
    val out = ArrayList<Byte>()
    out.add(BINARY_MAGIC)
    for (index in first..last) {
        val inst = vm.objects[index]
        val codeId: Int
        val size: Int
        if (inst == null) {
            codeId = EMPTY_SLOT
            size = 0
        } else {
            codeId = inst.cls.slots.last().code.value
            size = inst.cls.instanceSize - IHDR_SIZE
        }
        out.addU16(index)
        out.addU32(codeId)
        out.addU16(size)
        if (inst != null && size > 0) {
            val base = inst.memory + IHDR_SIZE
            for (i in 0 until size) {
                out.add(vm.memory.u8(base + i).toByte())
            }
        }
    }
    store.write(filename, out.toByteArray())
}

suspend fun restoreRange(
    call: NativeCall,
    store: SaveStore,
    filename: String,
    first: Int,
    last: Int,
    restoring: Boolean,
    releaseObjectResources: (ObjectIndex) -> Unit,
) {
    if (first < 0 || last >= ObjectIndex.NUM_OBJECTS) {
        throw VmFault("object range $first..$last is outside the object list")
    }
    val data = store.read(filename) ?: throw VmFault("context file $filename is missing")
    if (data.isEmpty() || data[0] != BINARY_MAGIC) {
        throw VmFault("context file $filename is not binary (magic ${data.firstOrNull()})")
    }
    val vm = call.vm
    var pos = 1
    for (index in first..last) {
        if (pos + CDESC_SIZE > data.size) throw VmFault("context file $filename truncated at entry $index")
        val slot = u16(data, pos)
        val codeId = u32(data, pos + 2)
        val size = u16(data, pos + 6)
        pos += CDESC_SIZE
        if (slot != index) throw VmFault("context file $filename corrupt at entry $index (got slot $slot)")
        if (pos + size > data.size) throw VmFault("context file $filename truncated payload at entry $index")

        val objIndex = ObjectIndex(index)
        val cur = vm.objects[index]
        if (codeId == EMPTY_SLOT) {
            if (cur != null) call.destroyObject(objIndex)
            pos += size
            continue
        }

        val resId = ResourceId(codeId)
        val cls = vm.classOf(resId)
        val expected = cls.instanceSize - IHDR_SIZE
        if (size != expected) {
            throw VmFault("context file $filename entry $index (${cls.name}): file size $size != expected $expected")
        }
        if (cur != null) {
            if (cur.cls.slots.last().code != resId) {
                call.destroyObject(objIndex)
            } else {
                releaseObjectResources(objIndex)
            }
        }
        val inst = vm.objects[index] ?: vm.createInstance(objIndex, resId)
        if (size > 0) {
            val base = inst.memory + IHDR_SIZE
            for (i in 0 until size) {
                vm.memory.setU8(base + i, data[pos + i].toInt() and 0xFF)
            }
            pos += size
        }
        if (restoring) {
            call.send(objIndex, MessageNumber.RESTORE, emptyList())
        }
    }
}

private fun ArrayList<Byte>.addU16(v: Int) {
    add((v and 0xFF).toByte())
    add(((v ushr 8) and 0xFF).toByte())
}

private fun ArrayList<Byte>.addU32(v: Int) {
    addU16(v)
    addU16(v ushr 16)
}

private fun u16(b: ByteArray, at: Int): Int =
    (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

private fun u32(b: ByteArray, at: Int): Int =
    u16(b, at) or (u16(b, at + 2) shl 16)
