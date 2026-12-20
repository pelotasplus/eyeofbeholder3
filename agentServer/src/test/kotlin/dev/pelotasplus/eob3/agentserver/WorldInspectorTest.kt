package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.res.NATIVE_NAMES_ID
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.ObjectIndex
import dev.pelotasplus.eob3.engine.vm.ResourceId
import dev.pelotasplus.eob3.engine.vm.Vm
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class WorldInspectorTest {
    private fun pcResources(exclude: String? = null): Map<Int, ByteArray> {
        val staticSize = 82
        val exports = testDictionary(
            listOf(
                "N:OBJECT" to "pc",
                "B:name" to "0",
                "B:PC_num" to "16",
                "W:inventory" to "17",
                "B:PCstat" to "69",
                "W:arrows" to "70",
                "W:hpts" to "72",
                "W:hmax" to "74",
                "W:food" to "76",
                "L:gold" to "78",
            ).filter { it.first != exclude },
        )
        val program = TestLe().u16(staticSize).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        return mapOf(
            ResFile.ROED to testDictionary(listOf("pc" to "10")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            10 to program,
            11 to testDictionary(emptyList()),
            12 to exports,
        )
    }

    private fun kernelResources(): Map<Int, ByteArray> {
        val exports = testDictionary(
            listOf("N:OBJECT" to "kernel", "B:party_lvl" to "0", "B:party_x" to "1", "B:party_y" to "2", "B:party_fdir" to "3"),
        )
        val program = TestLe().u16(4).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        return mapOf(
            ResFile.ROED to testDictionary(listOf("kernel" to "14")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            14 to program,
            11 to testDictionary(emptyList()),
            12 to exports,
        )
    }

    private fun entityResources(): Map<Int, ByteArray> {
        val exports = testDictionary(listOf("N:OBJECT" to "grave", "B:x" to "0", "B:y" to "1", "B:region" to "2"))
        val program = TestLe().u16(3).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        return mapOf(
            ResFile.ROED to testDictionary(listOf("grave" to "20")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            20 to program,
            11 to testDictionary(emptyList()),
            12 to exports,
        )
    }

    @Test fun `renderAsciiMap ignores entities outside its radius`() {
        val text = WorldInspector().renderAsciiMap(
            PartyState(1, 5, 5, 0),
            listOf(EntityInfo(1001, "goblin", 7, 5, 0, 2)),
            1,
        )
        assertEquals(
            listOf("Level 1 party=(5,5) facing=^ radius=1", " 4 ...", " 5 .^.", " 6 ..."),
            text.lines().dropLast(1),
        )
        assertEquals("", text.lines().last())
    }

    @Test fun `renderAsciiMap uses facing glyphs and clamps radius`() {
        val inspector = WorldInspector()
        val glyphs = mapOf(0 to '^', 1 to '>', 2 to 'v', 3 to '<', 9 to '@')
        for ((facing, glyph) in glyphs) {
            val text = inspector.renderAsciiMap(PartyState(1, 5, 5, facing), emptyList(), 1)
            assertEquals("Level 1 party=(5,5) facing=$glyph radius=1", text.lines()[0])
            assertEquals(" 5 .${glyph}.", text.lines()[2])
        }
        val small = inspector.renderAsciiMap(PartyState(1, 5, 5, 0), emptyList(), -3).lines()
        val large = inspector.renderAsciiMap(PartyState(1, 5, 5, 0), emptyList(), 99).lines()
        assertEquals("radius=1", small[0].substringAfter("facing=^ "))
        assertEquals("radius=31", large[0].substringAfter("facing=^ "))
        assertEquals(1 + 3, small.filter { it.isNotEmpty() }.size)
        assertEquals(1 + 63, large.filter { it.isNotEmpty() }.size)
        assertEquals(6, small.single { it.startsWith(" 5 ") }.length)
        assertEquals(66, large.single { it.startsWith(" 5 ") }.length)
    }

    @Test fun `renderAsciiMap formats negative party coordinates`() {
        val text = WorldInspector().renderAsciiMap(PartyState(1, -1, -1, 0), emptyList(), 1)
        assertEquals("Level 1 party=(-1,-1) facing=^ radius=1", text.lines()[0])
        assertEquals("-2 ...", text.lines()[1])
        assertEquals("-1 .^.", text.lines()[2])
        assertEquals(" 0 ...", text.lines()[3])
    }

    @Test fun `renderAsciiMap draws entities at negative coordinates around the party`() {
        val text = WorldInspector().renderAsciiMap(
            PartyState(1, 0, 0, 0),
            listOf(EntityInfo(1001, "goblin", -1, -1, 0, 1)),
            1,
        )
        assertEquals("Level 1 party=(0,0) facing=^ radius=1", text.lines()[0])
        assertEquals("-1 G..", text.lines()[1])
        assertEquals(" 0 .^.", text.lines()[2])
        assertEquals(" 1 ...", text.lines()[3])
    }

    @Test fun `renderAsciiMap uses the first entity at a shared square`() {
        val map = WorldInspector().renderAsciiMap(
            PartyState(1, 5, 5, 0),
            listOf(EntityInfo(1, "alpha", 6, 5, 0, 1), EntityInfo(2, "zeta", 6, 5, 0, 1)),
            1,
        )
        assertEquals(" 5 .^A", map.lines()[2])
    }

    @Test fun `renderAsciiMap draws the party glyph over an entity on its square`() {
        val map = WorldInspector().renderAsciiMap(
            PartyState(1, 5, 5, 1),
            listOf(EntityInfo(1001, "goblin", 5, 5, 0, 0)),
            1,
        )
        assertEquals(" 5 .>.", map.lines()[2])
    }

    @Test fun `renderAsciiMap falls back to E for an entity with a blank name`() {
        val map = WorldInspector().renderAsciiMap(
            PartyState(1, 5, 5, 0),
            listOf(EntityInfo(1001, "", 6, 5, 0, 1)),
            1,
        )
        assertEquals(" 5 .^E", map.lines()[2])
    }

    private fun dungeonResources(mapAt: Int = 2, staticSize: Int = 1026): Map<Int, ByteArray> {
        val exports = testDictionary(listOf("N:OBJECT" to "dungeon", "B:lvlmap" to "$mapAt,1024"))
        val program = TestLe().u16(staticSize).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        return mapOf(
            ResFile.ROED to testDictionary(listOf("dungeon" to "21")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            21 to program,
            11 to testDictionary(emptyList()),
            12 to exports,
        )
    }

    private fun openGrid(vararg walls: Pair<Int, Int>): LevelGrid {
        val map = IntArray(LevelGrid.SIZE * LevelGrid.SIZE) { 0xFF }
        for ((x, y) in walls) map[y * LevelGrid.SIZE + x] = 0
        return LevelGrid(map)
    }

    private suspend fun dungeonVm(resources: Map<Int, ByteArray>): Vm {
        val vm = Vm(ResFile(testBuildRes(resources)), Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(2001), ResourceId(21))
        return vm
    }

    @Test fun `readLevelGrid reads the dungeon's lvlmap bytes at their export offset`() = runTest {
        val vm = Vm(ResFile(testBuildRes(dungeonResources())), Natives { _, _, _ -> 0 })
        assertNull(WorldInspector().readLevelGrid(vm))
        vm.createProgram(ObjectIndex(2001), ResourceId(21))
        val map = vm.objects[2001]!!.memory + 4 + 2
        for (i in 0 until 1024) vm.memory.setU8(map + i, 0xFF)
        vm.memory.setU8(map + 33, 0x01)
        val grid = WorldInspector().readLevelGrid(vm)!!
        assertEquals(listOf(true, false, true), (0..2).map { grid.isFloor(it, 1) })
        assertEquals(false, grid.isFloor(-1, 0))
        assertEquals(false, grid.isFloor(0, 32))
    }

    @Test fun `readLevelGrid is null without lvlmap or when lvlmap runs past the instance`() = runTest {
        val noMap = dungeonResources().toMutableMap()
        noMap[12] = testDictionary(listOf("N:OBJECT" to "dungeon"))
        assertNull(WorldInspector().readLevelGrid(dungeonVm(noMap)))
        assertNull(WorldInspector().readLevelGrid(dungeonVm(dungeonResources(mapAt = 3))))
    }

    @Test fun `LevelGrid needs 32 by 32 squares`() {
        assertFailsWith<IllegalArgumentException> { LevelGrid(IntArray(10)) }
    }

    @Test fun `renderAsciiMap draws map walls and squares off the level as walls`() {
        val text = WorldInspector().renderAsciiMap(PartyState(1, 0, 1, 0), emptyList(), 1, openGrid(1 to 2))
        assertEquals(listOf("#..", "#^.", "#.#"), text.lines().drop(1).take(3).map { it.drop(3) })
    }

    @Test fun `renderAsciiMap draws the party on a wall square, and a wall over what is mounted on it`() {
        val entities = listOf(
            EntityInfo(1030, "mausoleum lever", 6, 5, 1, 1),
            EntityInfo(1047, "door", 4, 5, 10, 1),
        )
        val text = WorldInspector().renderAsciiMap(PartyState(1, 5, 5, 0), entities, 1, openGrid(5 to 5, 6 to 5, 4 to 5))
        assertEquals(" 5 #^#", text.lines()[2])
    }

    @Test fun `renderAsciiMap draws doors over what shares their square, and active solid walls as walls`() {
        val entities = listOf(
            EntityInfo(1265, "mausoleum door button", 6, 5, 10, 1),
            EntityInfo(1047, "mausoleum Star Trek(TM) door", 6, 5, 10, 1),
            EntityInfo(1288, "solid wall", 6, 5, 15, 1),
            EntityInfo(1751, "sword wraith", 4, 5, 0, 1),
            EntityInfo(1285, "solid wall", 4, 5, 15, 1),
            EntityInfo(1049, "door", 5, 4, 10, 1),
        )
        val text = WorldInspector().renderAsciiMap(PartyState(1, 5, 5, 0), entities, 1, openGrid())
        assertEquals(listOf(".D.", "#^D", "..."), text.lines().drop(1).take(3).map { it.drop(3) })
    }

    @Test fun `renderAsciiMap leaves out solid walls whose decflags bit 15 is set`() {
        val entities = listOf(
            EntityInfo(1285, "solid wall", 4, 5, 15, 1, decflags = -32768),
            EntityInfo(1751, "sword wraith", 6, 5, 0, 1),
            EntityInfo(1286, "solid wall", 6, 5, 15, 1, decflags = -32768),
        )
        val text = WorldInspector().renderAsciiMap(PartyState(1, 5, 5, 0), entities, 1, openGrid())
        assertEquals(" 5 .^S", text.lines()[2])
    }

    @Test fun `readNearbyEntities reads decflags when the class exports it`() = runTest {
        val resources = entityResources().toMutableMap()
        resources[12] = testDictionary(listOf("N:OBJECT" to "grave", "B:x" to "0", "B:y" to "1", "B:region" to "2", "W:decflags" to "3"))
        resources[20] = TestLe().u16(5).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        val vm = Vm(ResFile(testBuildRes(resources)), Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(1001), ResourceId(20))
        val base = vm.objects[1001]!!.memory + 4
        vm.memory.setU8(base, 5)
        vm.memory.setU8(base + 1, 5)
        vm.memory.setU16(base + 3, 0x8000)
        assertEquals(listOf(-32768), WorldInspector().readNearbyEntities(vm, PartyState(1, 5, 5, 0), 0).map { it.decflags })
    }

    @Test fun `renderAsciiMap with a grid ends with a legend`() {
        val text = WorldInspector().renderAsciiMap(PartyState(1, 5, 5, 0), emptyList(), 1, openGrid())
        assertEquals("# wall, D door, letter = first letter of an entity (see entities)", text.lines().dropLast(1).last())
    }

    @Test fun `readNearbyEntities with no live objects returns empty`() = runTest {
        val res = ResFile(testBuildRes(entityResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        assertEquals(emptyList(), WorldInspector().readNearbyEntities(vm, PartyState(1, 5, 5, 0), 3))
    }

    @Test fun `readNearbyEntities skips an entity without coordinate exports`() = runTest {
        val exports = listOf("N:OBJECT" to "grave", "B:x" to "0", "B:y" to "1", "B:region" to "2")
        for (missing in listOf("B:x", "B:y", "B:region")) {
            val resources = entityResources().toMutableMap()
            resources[12] = testDictionary(exports.filter { it.first != missing })
            val res = ResFile(testBuildRes(resources))
            val vm = Vm(res, Natives { _, _, _ -> 0 })
            vm.createProgram(ObjectIndex(1001), ResourceId(20))
            assertEquals(
                emptyList(),
                WorldInspector().readNearbyEntities(vm, PartyState(1, 5, 5, 0), 10),
                missing,
            )
        }
    }

    @Test fun `readNearbyEntities with a negative radius returns empty`() = runTest {
        val res = ResFile(testBuildRes(entityResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(1001), ResourceId(20))
        val inst = vm.objects[1001]!!
        vm.memory.setU8(inst.memory + 4, 5)
        vm.memory.setU8(inst.memory + 4 + 1, 5)
        vm.memory.setU8(inst.memory + 4 + 2, 0)
        val party = PartyState(1, 5, 5, 0)
        assertEquals(emptyList(), WorldInspector().readNearbyEntities(vm, party, -1))
        assertEquals(listOf(1001), WorldInspector().readNearbyEntities(vm, party, 0).map { it.index })
    }

    @Test fun `readNearbyEntities scans slots 1000 to 1999 only`() = runTest {
        val res = ResFile(testBuildRes(entityResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        suspend fun entity(index: Int) {
            vm.createProgram(ObjectIndex(index), ResourceId(20))
            val inst = vm.objects[index]!!
            vm.memory.setU8(inst.memory + 4, 5)
            vm.memory.setU8(inst.memory + 4 + 1, 5)
            vm.memory.setU8(inst.memory + 4 + 2, 0)
        }
        entity(999)
        entity(1000)
        entity(1999)
        entity(2000)
        assertEquals(
            listOf(1000, 1999),
            WorldInspector().readNearbyEntities(vm, PartyState(1, 5, 5, 0), 0).map { it.index },
        )
    }

    @Test fun `readNearbyEntities radius zero includes only entities on the party square`() = runTest {
        val res = ResFile(testBuildRes(entityResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        suspend fun entity(index: Int, x: Int, y: Int) {
            vm.createProgram(ObjectIndex(index), ResourceId(20))
            val inst = vm.objects[index]!!
            vm.memory.setU8(inst.memory + 4, x)
            vm.memory.setU8(inst.memory + 4 + 1, y)
            vm.memory.setU8(inst.memory + 4 + 2, 15)
        }
        entity(1002, 6, 5)
        entity(1003, 5, 6)
        entity(1001, 5, 5)
        val party = PartyState(3, 5, 5, 1)
        val inspector = WorldInspector()
        assertEquals(listOf(1001), inspector.readNearbyEntities(vm, party, 0).map { it.index })
        assertEquals(listOf(1001, 1002, 1003), inspector.readNearbyEntities(vm, party, 1).map { it.index })
    }

    @Test fun `entity order sorts by distance then index`() {
        val entities = listOf(
            EntityInfo(1005, "e", 0, 0, 0, 1),
            EntityInfo(1007, "e", 0, 0, 0, 0),
            EntityInfo(1001, "e", 0, 0, 0, 1),
        )
        assertEquals(listOf(1007, 1001, 1005), entities.sortedWith(ENTITY_ORDER).map { it.index })
    }

    @Test fun `readNearbyEntities uses Chebyshev distance`() = runTest {
        val res = ResFile(testBuildRes(entityResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(1001), ResourceId(20))
        val inst = vm.objects[1001]!!
        val exports = res.table(12)
            .filter { it.first.isNotEmpty() && it.first[0] in "BWL" }
            .associate { (tag, value) -> tag to value.substringBefore(',').toInt() }
        fun at(tag: String) = inst.memory + 4 + exports.getValue(tag)
        vm.memory.setU8(at("B:x"), 7)
        vm.memory.setU8(at("B:y"), 7)
        vm.memory.setU8(at("B:region"), 0)
        val party = PartyState(1, 5, 5, 0)
        val inspector = WorldInspector()
        val found = inspector.readNearbyEntities(vm, party, 2)
        assertEquals(listOf(1001), found.map { it.index })
        assertEquals(2, found.single().distance)
        assertEquals(emptyList(), inspector.readNearbyEntities(vm, party, 1))
    }

    @Test fun `readNearbyEntities filters by distance and renderAsciiMap draws them`() = runTest {
        val res = ResFile(testBuildRes(entityResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        suspend fun entity(index: Int, x: Int, y: Int, region: Int) {
            vm.createProgram(ObjectIndex(index), ResourceId(20))
            val inst = vm.objects[index]!!
            vm.memory.setU8(inst.memory + 4, x)
            vm.memory.setU8(inst.memory + 4 + 1, y)
            vm.memory.setU8(inst.memory + 4 + 2, region)
        }
        entity(1003, 7, 5, 2)
        entity(1001, 6, 5, 15)
        entity(1002, 10, 10, 1)
        val party = PartyState(3, 5, 5, 1)
        val inspector = WorldInspector()
        val nearby = inspector.readNearbyEntities(vm, party, 2)
        assertEquals(listOf(1001, 1003), nearby.map { it.index })
        assertEquals(listOf(1, 2), nearby.map { it.distance })
        assertEquals(listOf(15, 2), nearby.map { it.region })
        assertEquals("grave", nearby[0].name)

        val map = inspector.renderAsciiMap(party, nearby, 2)
        assertEquals("Level 3 party=(5,5) facing=> radius=2", map.lines()[0])
        assertEquals(" 5 ..>GG", map.lines()[3])
    }

    @Test fun `readPartyMembers reads PC fields, filters slots and sorts by slot`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        suspend fun setup(index: Int, slot: Int, name: String, hp: Int, max: Int, food: Int, status: Int, arrows: Int, inv: List<Int>) {
            vm.createProgram(ObjectIndex(index), ResourceId(10))
            val pc = vm.objects[index]!!
            for ((i, c) in name.withIndex()) vm.memory.setU8(pc.memory + 4 + i, c.code)
            vm.memory.setU8(pc.memory + 4 + 16, slot)
            vm.memory.setU8(pc.memory + 4 + 69, status)
            vm.memory.setU16(pc.memory + 4 + 70, arrows)
            vm.memory.setU16(pc.memory + 4 + 72, hp)
            vm.memory.setU16(pc.memory + 4 + 74, max)
            vm.memory.setU16(pc.memory + 4 + 76, food)
            for (s in 0 until 26) vm.memory.setU16(pc.memory + 4 + 17 + s * 2, 0)
            for ((s, item) in inv.withIndex()) vm.memory.setU16(pc.memory + 4 + 17 + s * 2, item)
        }
        setup(32, 1, "Second", 90, 95, 88, 3, 12, listOf(15, 5000, -1))
        setup(33, 0, "First", 96, 97, 100, 0, 4, listOf(-1))
        setup(34, 6, "OutOfRange", 1, 1, 1, 0, 0, emptyList())

        assertEquals(
            listOf(
                PcInfo(33, 0, "First", 96, 97, 100, 0, 4, 0),
                PcInfo(32, 1, "Second", 90, 95, 88, 3, 12, 2),
            ),
            WorldInspector().readPartyMembers(vm),
        )
    }

    @Test fun `readPartyMembers scans pc slots 32 to 47 only`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        for (index in listOf(31, 32, 47, 48)) vm.createProgram(ObjectIndex(index), ResourceId(10))
        assertEquals(listOf(32, 47), WorldInspector().readPartyMembers(vm).map { it.index })
    }

    @Test fun `readPartyMembers counts only positive inventory items`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val pc = vm.objects[32]!!
        vm.memory.setU8(pc.memory + 4 + 16, 0)
        for (s in 0 until 26) vm.memory.setU16(pc.memory + 4 + 17 + s * 2, 0)
        vm.memory.setU16(pc.memory + 4 + 17 + 3 * 2, 0xFFFF)
        vm.memory.setU16(pc.memory + 4 + 17 + 4 * 2, 0xFFFE)
        vm.memory.setU16(pc.memory + 4 + 17 + 5 * 2, 15)
        val member = WorldInspector().readPartyMembers(vm).single()
        assertEquals(1, member.inventoryCount)
    }

    @Test fun `readPartyMembers defaults missing optional exports`() = runTest {
        val resources = pcResources().toMutableMap()
        resources[12] = testDictionary(listOf(
            "N:OBJECT" to "pc", "B:name" to "0", "B:PC_num" to "16", "B:PCstat" to "69",
            "W:hpts" to "72", "W:hmax" to "74", "W:food" to "76",
        ))
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val pc = vm.objects[32]!!
        vm.memory.setU16(pc.memory + 4 + 70, 12)
        for (s in 0 until 26) vm.memory.setU16(pc.memory + 4 + 17 + s * 2, s + 1)
        assertEquals(
            listOf(PcInfo(32, 0, "", 0, 0, 0, 0, 0, 0)),
            WorldInspector().readPartyMembers(vm),
        )
    }

    @Test fun `readPartyMembers sign-extends negative word fields`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val pc = vm.objects[32]!!
        vm.memory.setU16(pc.memory + 4 + 72, 0xFFFF)
        vm.memory.setU16(pc.memory + 4 + 74, 0x8000)
        vm.memory.setU16(pc.memory + 4 + 76, 0x7FFF)
        val member = WorldInspector().readPartyMembers(vm).single()
        assertEquals(-1, member.hp)
        assertEquals(-32768, member.maxHp)
        assertEquals(32767, member.food)
    }

    @Test fun `inventory reads stop at the instance end instead of faulting`() = runTest {
        val exports = testDictionary(
            listOf(
                "N:OBJECT" to "pc",
                "B:name" to "0",
                "B:PC_num" to "2",
                "W:hpts" to "4",
                "W:hmax" to "6",
                "W:food" to "8",
                "B:PCstat" to "10",
                "W:inventory" to "12",
            ),
        )
        val program = TestLe().u16(14).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        val res = ResFile(testBuildRes(mapOf(
            ResFile.ROED to testDictionary(listOf("pc" to "10")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            10 to program,
            11 to testDictionary(emptyList()),
            12 to exports,
        )))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val inst = vm.objects[32]!!
        vm.memory.setU8(inst.memory + 4, 'A'.code)
        vm.memory.setU8(inst.memory + 5, 0)
        vm.memory.setU16(inst.memory + 4 + 4, 10)
        vm.memory.setU16(inst.memory + 4 + 6, 20)
        vm.memory.setU16(inst.memory + 4 + 8, 30)
        vm.memory.setU16(inst.memory + 4 + 12, 1)
        val inspector = WorldInspector()
        val members = inspector.readPartyMembers(vm)
        assertEquals(1, members.size)
        assertEquals(1, members[0].inventoryCount)
        val inv = inspector.readInventory(vm)
        assertEquals(1, inv.size)
        assertEquals(1, inv[0].items.size)
        assertEquals(0, inv[0].items[0].invSlot)
        assertEquals(1, inv[0].items[0].itemIndex)
    }

    @Test fun `readPartyMembers skips a PC missing a required export`() = runTest {
        val exports = listOf(
            "N:OBJECT" to "pc", "B:name" to "0", "B:PC_num" to "16", "W:inventory" to "17",
            "B:PCstat" to "69", "W:arrows" to "70", "W:hpts" to "72", "W:hmax" to "74", "W:food" to "76",
        )
        for (missing in listOf("B:name", "B:PC_num", "B:PCstat", "W:hpts", "W:hmax", "W:food")) {
            val resources = pcResources().toMutableMap()
            resources[12] = testDictionary(exports.filter { it.first != missing })
            val res = ResFile(testBuildRes(resources))
            val vm = Vm(res, Natives { _, _, _ -> 0 })
            vm.createProgram(ObjectIndex(32), ResourceId(10))
            assertEquals(emptyList(), WorldInspector().readPartyMembers(vm), missing)
        }
    }

    @Test fun `readPartyMembers and readInventory return empty without live PC objects`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        assertEquals(emptyList(), WorldInspector().readPartyMembers(vm))
        assertEquals(emptyList(), WorldInspector().readInventory(vm, null))
    }

    @Test fun `readPartyState returns null without a kernel object`() = runTest {
        val res = ResFile(testBuildRes(kernelResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        assertNull(WorldInspector().readPartyState(vm))
    }

    @Test fun `readPartyState reads the kernel party fields and rejects another object`() = runTest {
        val res = ResFile(testBuildRes(kernelResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(14))
        val kernel = vm.objects[0]!!
        vm.memory.setU8(kernel.memory + 4 + 0, 3)
        vm.memory.setU8(kernel.memory + 4 + 1, 12)
        vm.memory.setU8(kernel.memory + 4 + 2, 34)
        vm.memory.setU8(kernel.memory + 4 + 3, 2)
        assertEquals(PartyState(3, 12, 34, 2), WorldInspector().readPartyState(vm))

        val other = Vm(ResFile(testBuildRes(pcResources())), Natives { _, _, _ -> 0 })
        other.createProgram(ObjectIndex(0), ResourceId(10))
        assertEquals(null, WorldInspector().readPartyState(other))
    }

    @Test fun `readPartyState ignores a party field crossing the static boundary`() = runTest {
        suspend fun stateWithFdir(offset: String): PartyState? {
            val resources = kernelResources().toMutableMap()
            resources[12] = testDictionary(
                listOf("B:party_lvl" to "0", "B:party_x" to "1", "B:party_y" to "2", "B:party_fdir" to offset),
            )
            val res = ResFile(testBuildRes(resources))
            val vm = Vm(res, Natives { _, _, _ -> 0 })
            vm.createProgram(ObjectIndex(0), ResourceId(14))
            return WorldInspector().readPartyState(vm)
        }
        assertNull(stateWithFdir("4"))
        assertEquals(PartyState(0, 0, 0, 0), stateWithFdir("3"))
    }

    @Test fun `readPartyState returns null when the kernel lacks a party field`() = runTest {
        val fields = listOf(
            "B:party_lvl" to "0", "B:party_x" to "1", "B:party_y" to "2", "B:party_fdir" to "3",
        )
        val program = TestLe().u16(4).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        for (missing in fields) {
            val exports = testDictionary(listOf("N:OBJECT" to "kernel") + fields.filter { it.first != missing.first })
            val res = ResFile(testBuildRes(mapOf(
                ResFile.ROED to testDictionary(listOf("kernel" to "14")),
                NATIVE_NAMES_ID to testDictionary(emptyList()),
                14 to program,
                11 to testDictionary(emptyList()),
                12 to exports,
            )))
            val vm = Vm(res, Natives { _, _, _ -> 0 })
            vm.createProgram(ObjectIndex(0), ResourceId(14))
            assertNull(WorldInspector().readPartyState(vm), missing.first)
        }
    }

    @Test fun `a child export overrides a parent export of the same tag`() = runTest {
        val resources = mapOf(
            ResFile.ROED to testDictionary(listOf("root" to "10", "child" to "11")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            10 to TestLe().u16(4).u32(15).u32(16).u32(0xFFFFFFFFL).toByteArray(),
            11 to TestLe().u16(2).u32(17).u32(18).u32(10).toByteArray(),
            15 to testDictionary(emptyList()),
            16 to testDictionary(listOf("B:x" to "0")),
            17 to testDictionary(emptyList()),
            18 to testDictionary(listOf("B:x" to "1")),
        )
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(11))
        val inst = vm.objects[0]!!
        vm.memory.setU8(inst.memory + 4, 11)
        vm.memory.setU8(inst.memory + 9, 22)
        val fields = WorldInspector().readObjectFields(vm, 0)!!
        assertEquals("child", fields.className)
        assertEquals(mapOf("x" to 22), fields.fields)
    }

    @Test fun `export offsets ignore the second part after a comma`() = runTest {
        val resources = entityResources().toMutableMap()
        resources[12] = testDictionary(
            listOf("N:OBJECT" to "grave", "B:x" to "0,99", "B:y" to "1,99", "B:region" to "2,99"),
        )
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(1000), ResourceId(20))
        val inst = vm.objects[1000]!!
        vm.memory.setU8(inst.memory + 4 + 0, 7)
        vm.memory.setU8(inst.memory + 4 + 1, 8)
        vm.memory.setU8(inst.memory + 4 + 2, 9)
        assertEquals(
            mapOf("x" to 7, "y" to 8, "region" to 9),
            WorldInspector().readObjectFields(vm, 1000)!!.fields,
        )
    }

    @Test fun `malformed export tags are ignored`() = runTest {
        val resources = entityResources().toMutableMap()
        resources[12] = testDictionary(
            listOf(
                "N:OBJECT" to "grave",
                "B" to "0", "W" to "1", "B:" to "0", "Bx:y" to "1", "X:y" to "2",
                "B:y" to "1",
            ),
        )
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(1000), ResourceId(20))
        val inst = vm.objects[1000]!!
        vm.memory.setU8(inst.memory + 4 + 1, 8)
        assertEquals(mapOf("y" to 8), WorldInspector().readObjectFields(vm, 1000)!!.fields)
    }

    @Test fun `negative export offsets are ignored`() = runTest {
        val resources = entityResources().toMutableMap()
        resources[12] = testDictionary(
            listOf("N:OBJECT" to "grave", "B:bad" to "-1", "B:y" to "1"),
        )
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(1000), ResourceId(20))
        val inst = vm.objects[1000]!!
        vm.memory.setU8(inst.memory + 4 + 1, 8)
        assertEquals(mapOf("y" to 8), WorldInspector().readObjectFields(vm, 1000)!!.fields)
    }

    @Test fun `export offsets near Int MAX are ignored without overflowing`() = runTest {
        val resources = entityResources().toMutableMap()
        resources[12] = testDictionary(
            listOf(
                "N:OBJECT" to "grave",
                "B:x" to "0",
                "B:huge" to "${Int.MAX_VALUE}",
                "W:edge" to "${Int.MAX_VALUE - 1}",
            ),
        )
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(1000), ResourceId(20))
        val inst = vm.objects[1000]!!
        vm.memory.setU8(inst.memory + 4, 7)
        assertEquals(mapOf("x" to 7), WorldInspector().readObjectFields(vm, 1000)!!.fields)
    }

    @Test fun `word and dword exports crossing the instance end are skipped`() = runTest {
        val resources = entityResources().toMutableMap()
        resources[12] = testDictionary(
            listOf(
                "N:OBJECT" to "grave",
                "B:x" to "0", "B:y" to "1", "W:crossW" to "2", "L:crossL" to "0",
            ),
        )
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(1000), ResourceId(20))
        val inst = vm.objects[1000]!!
        vm.memory.setU8(inst.memory + 4 + 0, 5)
        vm.memory.setU8(inst.memory + 4 + 1, 6)
        assertEquals(mapOf("x" to 5, "y" to 6), WorldInspector().readObjectFields(vm, 1000)!!.fields)
    }

    @Test fun `export fields ending exactly at the static boundary are kept`() = runTest {
        class Case(
            val tag: String,
            val value: String,
            val extra: List<Pair<String, String>>,
            val expected: Int,
            val write: (Vm, dev.pelotasplus.eob3.engine.vm.Instance) -> Unit,
        )
        val cases = listOf(
            Case("B:z", "81", listOf("B:pastB" to "82", "W:x" to "81", "L:y" to "79"), 7) { vm, pc ->
                vm.memory.setU8(pc.memory + 4 + 81, 7)
            },
            Case("W:endW", "80", listOf("W:pastW" to "81"), 0x1234) { vm, pc ->
                vm.memory.setU16(pc.memory + 4 + 80, 0x1234)
            },
            Case("L:endL", "78", listOf("L:pastL" to "79"), 0x12345678) { vm, pc ->
                vm.memory.setU32(pc.memory + 4 + 78, 0x12345678)
            },
        )
        for (case in cases) {
            val resources = pcResources().toMutableMap()
            resources[12] = testDictionary(
                listOf("N:OBJECT" to "pc", case.tag to case.value) + case.extra,
            )
            val res = ResFile(testBuildRes(resources))
            val vm = Vm(res, Natives { _, _, _ -> 0 })
            vm.createProgram(ObjectIndex(32), ResourceId(10))
            case.write(vm, vm.objects[32]!!)
            assertEquals(
                mapOf(case.tag.substringAfter(":") to case.expected),
                WorldInspector().readObjectFields(vm, 32)!!.fields,
            )
        }
    }

    @Test fun `readObjectFields on a class with no exports returns empty fields`() = runTest {
        val program = TestLe().u16(0).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray()
        val res = ResFile(testBuildRes(mapOf(
            ResFile.ROED to testDictionary(listOf("empty" to "14")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            14 to program,
            11 to testDictionary(emptyList()),
            12 to testDictionary(emptyList()),
        )))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(14))
        assertEquals(ObjectFields(0, "empty", null, emptyMap()), WorldInspector().readObjectFields(vm, 0))
    }

    @Test fun `readInventory skips a PC without an inventory export`() = runTest {
        val resources = pcResources().toMutableMap()
        resources[12] = testDictionary(listOf("N:OBJECT" to "pc", "B:name" to "0", "B:PC_num" to "16"))
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        assertEquals(emptyList(), WorldInspector().readInventory(vm, null))
    }

    @Test fun `readInventory scans pc slots 32 to 47 only`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val pcNumOffset = res.table(12).first { it.first == "B:PC_num" }.second.toInt()
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        for ((index, slot) in listOf(31 to 3, 32 to 0, 47 to 1, 48 to 4)) {
            vm.createProgram(ObjectIndex(index), ResourceId(10))
            vm.memory.setU8(vm.objects[index]!!.memory + 4 + pcNumOffset, slot)
        }
        assertEquals(
            listOf(PcInventory(0, "", emptyList()), PcInventory(1, "", emptyList())),
            WorldInspector().readInventory(vm, null),
        )
    }

    @Test fun `readInventory accepts slot 5 and skips slot 6`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val pcNumOffset = res.table(12).first { it.first == "B:PC_num" }.second.toInt()
        for ((slot, expectedCount) in listOf(5 to 1, 6 to 0)) {
            val vm = Vm(res, Natives { _, _, _ -> 0 })
            vm.createProgram(ObjectIndex(32), ResourceId(10))
            vm.memory.setU8(vm.objects[32]!!.memory + 4 + pcNumOffset, slot)
            assertEquals(expectedCount, WorldInspector().readInventory(vm, null).size, "slot $slot")
        }
    }

    @Test fun `readInventory skips a PC without a name or PC number export`() = runTest {
        for (missing in listOf("B:name", "B:PC_num")) {
            val res = ResFile(testBuildRes(pcResources(missing)))
            val vm = Vm(res, Natives { _, _, _ -> 0 })
            vm.createProgram(ObjectIndex(32), ResourceId(10))
            assertEquals(emptyList(), WorldInspector().readInventory(vm, null), missing)
        }
    }

    @Test fun `readInventory sorts PCs by slot`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        vm.createProgram(ObjectIndex(33), ResourceId(10))
        val second = vm.objects[32]!!
        for ((i, c) in "Second".withIndex()) vm.memory.setU8(second.memory + 4 + i, c.code)
        vm.memory.setU8(second.memory + 4 + 16, 1)
        for (s in 0 until 26) vm.memory.setU16(second.memory + 4 + 17 + s * 2, 0)
        val first = vm.objects[33]!!
        for ((i, c) in "First".withIndex()) vm.memory.setU8(first.memory + 4 + i, c.code)
        vm.memory.setU8(first.memory + 4 + 16, 0)
        for (s in 0 until 26) vm.memory.setU16(first.memory + 4 + 17 + s * 2, 0)
        assertEquals(
            listOf(PcInventory(0, "First", emptyList()), PcInventory(1, "Second", emptyList())),
            WorldInspector().readInventory(vm, null),
        )
    }

    @Test fun `readInventory skips zero and negative item slots`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(15), ResourceId(10))
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val pc = vm.objects[32]!!
        vm.memory.setU8(pc.memory + 4 + 16, 0)
        vm.memory.setU16(pc.memory + 4 + 17, 0xFFFF)
        vm.memory.setU16(pc.memory + 4 + 17 + 2, 0)
        vm.memory.setU16(pc.memory + 4 + 17 + 4, 15)
        vm.memory.setU16(pc.memory + 4 + 17 + 6, 0x8000)

        assertEquals(
            listOf(PcInventory(0, "", listOf(InventoryItem(2, 15, "pc")))),
            WorldInspector().readInventory(vm, 0),
        )
    }

    @Test fun `readInventory names a missing item index instead of crashing`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(15), ResourceId(10))
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val pc = vm.objects[32]!!
        for ((i, c) in "Hero".withIndex()) vm.memory.setU8(pc.memory + 4 + i, c.code)
        vm.memory.setU8(pc.memory + 4 + 4, 0)
        vm.memory.setU8(pc.memory + 4 + 16, 0)
        for (s in 0 until 26) vm.memory.setU16(pc.memory + 4 + 17 + s * 2, 0)
        vm.memory.setU16(pc.memory + 4 + 17, 5000)
        vm.memory.setU16(pc.memory + 4 + 17 + 2, 15)

        vm.createProgram(ObjectIndex(33), ResourceId(10))
        val mage = vm.objects[33]!!
        for ((i, c) in "Mage".withIndex()) vm.memory.setU8(mage.memory + 4 + i, c.code)
        vm.memory.setU8(mage.memory + 4 + 4, 0)
        vm.memory.setU8(mage.memory + 4 + 16, 1)
        for (s in 0 until 26) vm.memory.setU16(mage.memory + 4 + 17 + s * 2, 0)
        vm.memory.setU16(mage.memory + 4 + 17, 33)

        val inspector = WorldInspector()
        val hero = PcInventory(
            0,
            "Hero",
            listOf(InventoryItem(0, 5000, "obj#5000"), InventoryItem(1, 15, "pc")),
        )
        val mageInv = PcInventory(1, "Mage", listOf(InventoryItem(0, 33, "pc")))
        assertEquals(listOf(hero), inspector.readInventory(vm, 0))
        assertEquals(listOf(mageInv), inspector.readInventory(vm, 1))
        assertEquals(listOf(hero, mageInv), inspector.readInventory(vm, null))
        assertEquals(emptyList(), inspector.readInventory(vm, 5))
        assertEquals(emptyList(), inspector.readInventory(vm, -1))
    }

    @Test fun `a name export past the instance reads as null`() = runTest {
        val resources = pcResources().toMutableMap()
        resources[12] = testDictionary(listOf(
            "N:OBJECT" to "pc",
            "B:name" to "200", "B:PC_num" to "16",
        ))
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        assertNull(WorldInspector().readObjectFields(vm, 32)!!.name)
        assertEquals(listOf(ObjectSummary(32, "pc", null)), WorldInspector().listObjects(vm, 32, 32))
    }

    @Test fun `a name export at the instance size reads as null`() = runTest {
        val resources = pcResources().toMutableMap()
        resources[12] = testDictionary(listOf(
            "N:OBJECT" to "pc",
            "B:name" to "82", "B:PC_num" to "16",
        ))
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        assertNull(WorldInspector().readObjectFields(vm, 32)!!.name)
        assertEquals(listOf(ObjectSummary(32, "pc", null)), WorldInspector().listObjects(vm, 32, 32))
    }

    @Test fun `readObjectFields skips exports past the instance and non-numeric offsets`() = runTest {
        val resources = pcResources().toMutableMap()
        resources[12] = testDictionary(listOf(
            "N:OBJECT" to "pc",
            "B:name" to "0", "B:PC_num" to "16", "W:inventory" to "17",
            "B:PCstat" to "69", "W:arrows" to "70", "W:hpts" to "72",
            "W:hmax" to "74", "W:food" to "76", "L:gold" to "78",
            "W:past" to "200", "B:bad" to "notanumber",
            "B:last" to "81", "B:atend" to "82",
        ))
        val res = ResFile(testBuildRes(resources))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val pc = vm.objects[32]!!
        assertEquals(86, pc.cls.instanceSize)
        vm.memory.setU16(pc.memory + 4 + 72, 0x1234)
        val fields = WorldInspector().readObjectFields(vm, 32)!!.fields
        assertEquals(
            mapOf(
                "name" to 0,
                "PC_num" to 0,
                "inventory" to 0,
                "PCstat" to 0,
                "arrows" to 0,
                "hpts" to 0x1234,
                "hmax" to 0,
                "food" to 0,
                "gold" to 0,
                "last" to 0,
            ),
            fields,
        )
    }

    @Test fun `listObjects with reversed or negative bounds returns empty`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(10))
        val inspector = WorldInspector()
        assertEquals(emptyList(), inspector.listObjects(vm, 5, 0))
        assertEquals(emptyList(), inspector.listObjects(vm, 0, -1))
        assertEquals(emptyList(), inspector.listObjects(vm, -5, -1))
    }

    @Test fun `listObjects with extreme bounds returns live objects`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(10))
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val inspector = WorldInspector()
        assertEquals(
            listOf(0, 32),
            inspector.listObjects(vm, Int.MIN_VALUE, Int.MAX_VALUE).map { it.index },
        )
        assertEquals(emptyList(), inspector.listObjects(vm, Int.MAX_VALUE, Int.MIN_VALUE))
    }

    @Test fun `readObjectFields outside the object list returns null`() = runTest {
        val vm = Vm(ResFile(testBuildRes(pcResources())), Natives { _, _, _ -> 0 })
        assertNull(WorldInspector().readObjectFields(vm, -1))
        assertNull(WorldInspector().readObjectFields(vm, vm.objects.size))
    }

    @Test fun `listObjects without objects returns empty`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        assertEquals(emptyList<ObjectSummary>(), WorldInspector().listObjects(vm, 0, 63))
        assertEquals(
            emptyList<ObjectSummary>(),
            WorldInspector().listObjects(vm, ObjectIndex.NUM_OBJECTS, ObjectIndex.NUM_OBJECTS + 5),
        )
    }

    @Test fun `readObjectFields reads a negative dword export`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val pc = vm.objects[32]!!
        vm.memory.setU32(pc.memory + 4 + 78, -1)
        assertEquals(-1, WorldInspector().readObjectFields(vm, 32)!!.fields["gold"])
    }

    @Test fun `readObjectFields sign-extends word exports`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val exports = res.table(12)
            .filter { it.first.isNotEmpty() && it.first[0] in "BWL" }
            .associate { (tag, value) -> tag to value.substringBefore(',').toInt() }
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        val pc = vm.objects[32]!!
        vm.memory.setU16(pc.memory + 4 + exports.getValue("W:hpts"), 0xFFFF)
        vm.memory.setU16(pc.memory + 4 + exports.getValue("W:arrows"), 0x8000)
        vm.memory.setU16(pc.memory + 4 + exports.getValue("W:food"), 0x7FFF)
        val fields = WorldInspector().readObjectFields(vm, 32)!!.fields
        assertEquals(-1, fields["hpts"])
        assertEquals(-32768, fields["arrows"])
        assertEquals(32767, fields["food"])
    }

    @Test fun `readObjectFields and listObjects expose exported values and names`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(10))
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        vm.createProgram(ObjectIndex(2047), ResourceId(10))
        val pc = vm.objects[32]!!
        for ((i, c) in "Hero".withIndex()) vm.memory.setU8(pc.memory + 4 + i, c.code)
        vm.memory.setU8(pc.memory + 4 + 4, 0)
        vm.memory.setU8(pc.memory + 4 + 16, 1)
        vm.memory.setU16(pc.memory + 4 + 17, 0x1234)
        vm.memory.setU32(pc.memory + 4 + 78, 0x12345678)
        val unnamed = vm.objects[0]!!
        vm.memory.setU8(unnamed.memory + 4, ' '.code)
        vm.memory.setU8(unnamed.memory + 5, ' '.code)

        val inspector = WorldInspector()
        val fields = inspector.readObjectFields(vm, 32)!!
        assertEquals("pc", fields.className)
        assertEquals("Hero", fields.name)
        assertEquals(
            mapOf(
                "name" to 'H'.code,
                "PC_num" to 1,
                "inventory" to 0x1234,
                "PCstat" to 0,
                "arrows" to 0,
                "hpts" to 0,
                "hmax" to 0,
                "food" to 0,
                "gold" to 0x12345678,
            ),
            fields.fields,
        )
        assertEquals(
            listOf("name", "PC_num", "inventory", "PCstat", "arrows", "hpts", "hmax", "food", "gold"),
            fields.fields.keys.toList(),
        )
        assertEquals("  ", inspector.readObjectFields(vm, 0)!!.name)
        assertEquals("", inspector.readObjectFields(vm, 2047)!!.name)
        assertEquals(null, inspector.readObjectFields(vm, -1))
        assertEquals(null, inspector.readObjectFields(vm, 2048))

        val listed = inspector.listObjects(vm, -5, 99999)
        assertEquals(listOf(0, 32, 2047), listed.map { it.index })
        assertEquals(ObjectSummary(0, "pc", null), listed[0])
        assertEquals(ObjectSummary(32, "pc", "Hero"), listed.single { it.index == 32 })
        assertEquals(ObjectSummary(2047, "pc", null), listed[2])
        assertEquals(listOf(ObjectSummary(32, "pc", "Hero")), inspector.listObjects(vm, 32, 32))
        assertEquals(emptyList(), inspector.listObjects(vm, 5000, 6000))
        assertEquals(emptyList(), inspector.listObjects(vm, -10, -5))
        assertEquals(emptyList(), inspector.listObjects(vm, 50, 10))
    }

    @Test fun `renderAsciiMap radius one has three rows`() {
        val lines = WorldInspector().renderAsciiMap(PartyState(1, 5, 5, 0), emptyList(), 1).lines()
        assertEquals("Level 1 party=(5,5) facing=^ radius=1", lines.first())
        val rows = lines.drop(1).filter { it.isNotEmpty() }
        assertEquals(3, rows.size)
        for (row in rows) assertEquals(6, row.length)
    }

    @Test fun `entity order breaks equal distances by index`() {
        val a = EntityInfo(1, "a", 0, 0, 0, 3)
        val b = EntityInfo(2, "b", 0, 0, 0, 3)
        assertEquals(-1, ENTITY_ORDER.compare(a, b).coerceIn(-1, 1))
        assertEquals(1, ENTITY_ORDER.compare(b, a).coerceIn(-1, 1))
    }

    @Test fun `entity order compares equal items as equal`() {
        val a = EntityInfo(1, "a", 0, 0, 0, 2)
        val b = EntityInfo(1, "b", 5, 6, 1, 2)
        assertEquals(0, ENTITY_ORDER.compare(a, b))
    }

    @Test fun `listObjects single index returns that object only`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(10))
        vm.createProgram(ObjectIndex(32), ResourceId(10))
        assertEquals(listOf(32), WorldInspector().listObjects(vm, 32, 32).map { it.index })
    }

    @Test fun `entity order is antisymmetric for distance and index`() {
        val near = EntityInfo(1, "a", 0, 0, 0, 2)
        val far = EntityInfo(2, "b", 0, 0, 0, 3)
        assertEquals(-1, ENTITY_ORDER.compare(near, far).coerceIn(-1, 1))
        assertEquals(1, ENTITY_ORDER.compare(far, near).coerceIn(-1, 1))
        val first = EntityInfo(1, "a", 0, 0, 0, 2)
        val second = EntityInfo(2, "b", 0, 0, 0, 2)
        assertEquals(-1, ENTITY_ORDER.compare(first, second).coerceIn(-1, 1))
        assertEquals(1, ENTITY_ORDER.compare(second, first).coerceIn(-1, 1))
    }

    @Test fun `renderAsciiMap header includes level and party position`() {
        val lines = WorldInspector().renderAsciiMap(PartyState(2, 1, 2, 3), emptyList(), 1).lines()
        assertEquals("Level 2 party=(1,2) facing=< radius=1", lines.first())
    }

    @Test fun `listObjects reports empty and blank names as null`() = runTest {
        val res = ResFile(testBuildRes(pcResources()))
        for (name in listOf("", "  ")) {
            val vm = Vm(res, Natives { _, _, _ -> 0 })
            vm.createProgram(ObjectIndex(32), ResourceId(10))
            val inst = vm.objects[32]!!
            for ((i, c) in name.withIndex()) vm.memory.setU8(inst.memory + 4 + i, c.code)
            assertEquals(listOf(ObjectSummary(32, "pc", null)), WorldInspector().listObjects(vm, 32, 32), name)
        }
    }

    @Test fun `renderAsciiMap shows entity at party square as party glyph`() {
        val lines = WorldInspector().renderAsciiMap(
            PartyState(1, 5, 5, 2),
            listOf(EntityInfo(1001, "goblin", 5, 5, 0, 0)),
            1,
        ).lines()
        assertEquals(" 5 .v.", lines[2])
    }

    @Test fun `renderAsciiMap header shows level zero`() {
        val header = WorldInspector().renderAsciiMap(PartyState(0, 0, 0, 0), emptyList(), 1).lines().first()
        assertEquals("Level 0 party=(0,0) facing=^ radius=1", header)
    }

    private suspend fun cellVm(): Vm {
        val resources = mapOf(
            ResFile.ROED to testDictionary(listOf("dungeon" to "21", "grave" to "20")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            21 to TestLe().u16(6144).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray(),
            20 to TestLe().u16(5).u32(11).u32(13).u32(0xFFFFFFFFL).toByteArray(),
            11 to testDictionary(emptyList()),
            12 to testDictionary(listOf("N:OBJECT" to "dungeon", "W:lvlobj" to "0,3072")),
            13 to testDictionary(listOf("N:OBJECT" to "grave", "B:x" to "0", "B:y" to "1", "W:next" to "3")),
        )
        val vm = Vm(ResFile(testBuildRes(resources)), Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(2001), ResourceId(21))
        for (cell in 0 until 3072) vm.memory.setU16(vm.objects[2001]!!.memory + 4 + cell * 2, 0xFFFF)
        return vm
    }

    private suspend fun Vm.grave(index: Int, next: Int) {
        createProgram(ObjectIndex(index), ResourceId(20))
        memory.setU16(objects[index]!!.memory + 4 + 3, next and 0xFFFF)
    }

    private fun Vm.setCellHead(x: Int, y: Int, index: Int, layer: Int = 0) =
        memory.setU16(objects[2001]!!.memory + 4 + layer * 2048 + (y * LevelGrid.SIZE + x) * 2, index and 0xFFFF)

    @Test fun `readCellChain follows lvlobj from the square through each object's next`() = runTest {
        val vm = cellVm()
        vm.grave(1001, next = 1002)
        vm.grave(1002, next = -1)
        vm.setCellHead(11, 7, 1001)
        val inspector = WorldInspector()
        assertEquals(
            listOf(CellObject(0, 1001, "grave"), CellObject(0, 1002, "grave")),
            inspector.readCellChain(vm, 11, 7),
        )
        assertEquals(emptyList(), inspector.readCellChain(vm, 0, 0))
    }

    @Test fun `readCellChain walks all three lvlobj layers in order`() = runTest {
        val vm = cellVm()
        vm.grave(1001, next = -1)
        vm.grave(1002, next = -1)
        vm.grave(1003, next = -1)
        vm.setCellHead(11, 7, 1002, layer = 1)
        vm.setCellHead(11, 7, 1003, layer = 2)
        vm.setCellHead(11, 7, 1001)
        assertEquals(
            listOf(CellObject(0, 1001, "grave"), CellObject(1, 1002, "grave"), CellObject(2, 1003, "grave")),
            WorldInspector().readCellChain(vm, 11, 7),
        )
    }

    @Test fun `readCellChain stops at an empty slot and at a loop`() = runTest {
        val vm = cellVm()
        vm.grave(1001, next = 1500)
        vm.setCellHead(1, 1, 1001)
        vm.grave(1003, next = 1003)
        vm.setCellHead(2, 2, 1003)
        val inspector = WorldInspector()
        assertEquals(listOf(CellObject(0, 1001, "grave"), CellObject(0, 1500, null)), inspector.readCellChain(vm, 1, 1))
        assertEquals(listOf(CellObject(0, 1003, "grave")), inspector.readCellChain(vm, 2, 2))
    }

    @Test fun `readCellChain is null without a dungeon or off the level`() = runTest {
        val vm = Vm(ResFile(testBuildRes(dungeonResources())), Natives { _, _, _ -> 0 })
        assertNull(WorldInspector().readCellChain(vm, 0, 0))
        assertNull(WorldInspector().readCellChain(cellVm(), 32, 0))
        assertNull(WorldInspector().readCellChain(cellVm(), 0, -1))
    }

    @Test fun `readCellChain is null when the lvlobj layers do not fit the dungeon`() = runTest {
        val resources = mapOf(
            ResFile.ROED to testDictionary(listOf("dungeon" to "21")),
            NATIVE_NAMES_ID to testDictionary(emptyList()),
            21 to TestLe().u16(2048).u32(11).u32(12).u32(0xFFFFFFFFL).toByteArray(),
            11 to testDictionary(emptyList()),
            12 to testDictionary(listOf("N:OBJECT" to "dungeon", "W:lvlobj" to "0,1024")),
        )
        val vm = Vm(ResFile(testBuildRes(resources)), Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(2001), ResourceId(21))
        assertNull(WorldInspector().readCellChain(vm, 0, 0))
    }

    @Test fun `readPartyState reads facing bytes`() = runTest {
        val res = ResFile(testBuildRes(kernelResources()))
        val vm = Vm(res, Natives { _, _, _ -> 0 })
        vm.createProgram(ObjectIndex(0), ResourceId(14))
        for (facing in listOf(0, 3, 128, 255)) {
            vm.memory.setU8(vm.objects[0]!!.memory + 4 + 3, facing)
            assertEquals(facing, WorldInspector().readPartyState(vm)!!.facing, "facing $facing")
        }
    }
}
