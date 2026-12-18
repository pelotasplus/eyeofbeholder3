package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.host.Clock
import dev.pelotasplus.eob3.engine.host.Host
import dev.pelotasplus.eob3.engine.host.HostNatives
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.boot
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class SaveReloadTest {
    private fun click(host: Host, x: Int, y: Int) {
        host.input.move(x, y)
        host.input.button(left = true, right = false)
        host.input.button(left = false, right = false)
    }

    @Test fun `Camp saves slot 1, Exit Game finishes cleanly, and reloading slot 1 restores the stepped position`() {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")

        val saves = GameData.saveStore()
        val origItems01 = saves.read("ITEMS_01.BIN")
        val origLvl0301 = saves.read("LVL03_01.BIN")
        assertNotNull(origItems01)
        assertNotNull(origLvl0301)

        // Pass 1: boot -> Continue -> Quick Start -> step forward -> Camp -> Save slot 1 -> Exit -> Yes
        var flushed = false
        var stage = 0
        lateinit var host: Host
        host = Host(
            res = res!!,
            clock = Clock {},
            idle = {
                if (!flushed) return@Host
                when (stage++) {
                    0 -> click(host, 159, 121) // Continue the Quest
                    1 -> click(host, 70, 21) // Quick Start Party (slot 0)
                    in 2..5 -> { host.input.tick(); host.input.tick() }
                    6 -> click(host, 146, 132) // Step forward
                    in 7..10 -> { host.input.tick(); host.input.tick() }
                    11 -> click(host, 303 * 319 / 320, 188 * 199 / 200) // Camp
                    in 12..14 -> { host.input.tick(); host.input.tick() }
                    15 -> click(host, 95 * 319 / 320, 73 * 199 / 200) // Save Game
                    in 16..18 -> { host.input.tick(); host.input.tick() }
                    19 -> click(host, 70 * 319 / 320, 22 * 199 / 200) // Slot 1 (select)
                    in 20..22 -> { host.input.tick(); host.input.tick() }
                    23 -> host.input.key(0x1C0D) // Enter confirms the locked save-title buffer
                    in 24..26 -> { host.input.tick(); host.input.tick() }
                    27 -> click(host, 86 * 319 / 320, 108 * 199 / 200) // Exit Game
                    in 28..30 -> { host.input.tick(); host.input.tick() }
                    31 -> click(host, 90 * 319 / 320, 91 * 199 / 200) // Yes
                    in 32..35 -> { host.input.tick(); host.input.tick() }
                    else -> throw StopRun(stage)
                }
            },
            saves = saves,
        )
        val natives = HostNatives(host)
        val trackFlush = Natives { call, name, args ->
            if (name == "flush_input_events") flushed = true
            natives.call(call, name, args)
        }
        val end = runBlocking {
            boot(res, trackFlush, onDestroyed = host::objectDestroyed)
        }
        assertEquals(1, end.launched.size, "only the intro launch happened before normal exit")

        val savedItems01 = saves.read("ITEMS_01.BIN")
        val savedLvl0301 = saves.read("LVL03_01.BIN")
        assertNotNull(savedItems01)
        assertNotNull(savedLvl0301)
        assertEquals(20407, savedItems01.size, "ITEMS_01.BIN size")
        assertEquals(13436, savedLvl0301.size, "LVL03_01.BIN size")
        assertNotEquals(sha256(origItems01), sha256(savedItems01), "ITEMS_01.BIN updated")
        assertNotEquals(sha256(origLvl0301), sha256(savedLvl0301), "LVL03_01.BIN updated")

        // Pass 2: reload slot 1 on a fresh Host and verify we land at the stepped-forward view
        var flushed2 = false
        var stage2 = 0
        lateinit var host2: Host
        host2 = Host(
            res = res,
            clock = Clock {},
            idle = {
                if (!flushed2) return@Host
                when (stage2++) {
                    0 -> click(host2, 159, 121) // Continue the Quest
                    1 -> click(host2, 70, 21) // Slot 1 ("Quick Start Party", overwritten with stepped save)
                    in 2..6 -> { host2.input.tick(); host2.input.tick() }
                    else -> throw StopRun(stage2)
                }
            },
            saves = saves,
        )
        val natives2 = HostNatives(host2)
        val trackFlush2 = Natives { call, name, args ->
            if (name == "flush_input_events") flushed2 = true
            natives2.call(call, name, args)
        }
        runBlocking {
            assertFailsWith<StopRun> {
                boot(res, trackFlush2, onDestroyed = host2::objectDestroyed)
            }
        }

        val oneStep = readManifest().fixtures.find { it.name == "one-step" }
        val quickStart = readManifest().fixtures.find { it.name == "quick-start-loaded" }
        assertNotNull(oneStep)
        assertNotNull(quickStart)
        assertEquals(oneStep.palette.sha256, sha256(host2.dac.rgb), "reloaded palette matches level 1")
        // Verify reloaded viewport differs from starting square (quick-start-loaded)
        assertNotEquals(
            quickStart.frame.sha256,
            sha256(host2.pointer.composite(host2.screen.page1, 70, 21).pixels),
            "reloaded save is past the starting square",
        )
    }
}
