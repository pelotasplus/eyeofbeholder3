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
import kotlin.test.assertNotNull

class QuickStartTest {
    @Test fun `Quick Start Party loads level 1 and steps forward matching both fixtures pixel-exact`() {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")

        val manifest = readManifest()
        val quickStart = manifest.fixtures.find { it.name == "quick-start-loaded" }
        val oneStep = manifest.fixtures.find { it.name == "one-step" }
        assertNotNull(quickStart, "quick-start-loaded fixture missing from manifest")
        assertNotNull(oneStep, "one-step fixture missing from manifest")

        var flushed = false
        var stage = 0
        var loadedHash: String? = null
        var loadedPalHash: String? = null
        lateinit var host: Host
        host = Host(
            res = res!!,
            clock = Clock {},
            idle = {
                if (!flushed) return@Host
                when (stage++) {
                    0 -> {
                        // Click "Continue the Quest" on the title menu
                        host.input.move(159, 121)
                        host.input.button(left = true, right = false)
                        host.input.button(left = false, right = false)
                    }
                    1 -> {
                        // Click "Quick Start Party" (slot 0) on the Restore Game menu
                        host.input.move(70, 21)
                        host.input.button(left = true, right = false)
                        host.input.button(left = false, right = false)
                    }
                    in 2..5 -> {
                        host.input.tick()
                        host.input.tick()
                    }
                    6 -> {
                        val img = host.pointer.composite(host.screen.page1, 70, 21)
                        loadedHash = sha256(img.pixels)
                        loadedPalHash = sha256(host.dac.rgb)
                        // Click the forward arrow (capture.py: click_at(216M, 146, 133))
                        host.input.move(146, 132)
                        host.input.button(left = true, right = false)
                        host.input.button(left = false, right = false)
                    }
                    in 7..12 -> {
                        host.input.tick()
                        host.input.tick()
                    }
                    else -> throw StopRun(0)
                }
            },
            saves = GameData.saveStore(),
        )
        val natives = HostNatives(host)
        val trackFlush = Natives { call, name, args ->
            if (name == "flush_input_events") flushed = true
            natives.call(call, name, args)
        }
        runBlocking {
            assertFailsWith<StopRun> {
                boot(res, trackFlush, onDestroyed = host::objectDestroyed)
            }
        }

        assertEquals(quickStart.frame.sha256, loadedHash, "quick-start-loaded frame sha256")
        assertEquals(quickStart.palette.sha256, loadedPalHash, "quick-start-loaded palette sha256")

        val stepImg = host.pointer.composite(host.screen.page1, 146, 132)
        assertEquals(oneStep.frame.sha256, sha256(stepImg.pixels), "one-step frame sha256")
        assertEquals(oneStep.palette.sha256, sha256(host.dac.rgb), "one-step palette sha256")
    }
}
