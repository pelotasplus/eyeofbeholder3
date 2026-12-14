package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.host.Clock
import dev.pelotasplus.eob3.engine.host.Host
import dev.pelotasplus.eob3.engine.host.HostNatives
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.boot
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

@Serializable
private data class TitleInputTrace(
    val source: String,
    val actions: List<RecordedAction>,
    val calls: List<TraceEntry>,
    val frames: List<RecordedFrame>,
)

@Serializable
private data class RecordedAction(
    @SerialName("after_call") val afterCall: Int,
    @SerialName("do") val kind: String,
    val x: Int? = null,
    val y: Int? = null,
    val key: Int? = null,
)

@Serializable
private data class RecordedFrame(
    @SerialName("after_action") val afterAction: Int,
    @SerialName("frame_sha256") val frameSha256: String,
    @SerialName("palette_sha256") val paletteSha256: String,
)

class TitleInputTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun comparableArgs(name: String, args: List<Long>): List<Int> = when (name) {
        in TAKES_STRINGS -> args.map { (it and 0xFFFF).toInt() }
        // sprint's format/title arguments are host/code pointers; compare the text window id and verify output pixels.
        "sprint" -> listOf(args[0].toInt())
        else -> args.map { it.toInt() }
    }

    @Test fun `the title answers hover, keys and click through to the restore menu`() {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")

        val oracle = json.decodeFromString<TitleInputTrace>(
            File("fixtures/eob3/trace-title-input.json").readText(),
        )
        val framesByAction = oracle.frames.associateBy { it.afterAction }

        val recorder = RecordingNatives()
        var flushed = false
        var actionIndex = 0
        var recordingStart = -1
        val actualActionOffsets = mutableListOf<Int>()
        val frameChecks = mutableListOf<Triple<Int, String, String>>()

        lateinit var host: Host
        host = Host(
            res = res!!,
            clock = Clock {},
            idle = {
                if (!flushed) return@Host
                if (recordingStart == -1) {
                    recordingStart = recorder.calls.size
                } else {
                    val prev = actionIndex - 1
                    if (prev in framesByAction) {
                        val img = host.pointer.composite(host.screen.page1, host.input.x, host.input.y)
                        frameChecks += Triple(prev, sha256(img.pixels), sha256(host.dac.rgb))
                    }
                }
                if (actionIndex >= oracle.actions.size) {
                    throw StopRun(recorder.calls.lastIndex)
                }
                val filteredSoFar = recorder.calls.subList(recordingStart, recorder.calls.size).filterNoOpDispatches()
                actualActionOffsets += filteredSoFar.size

                val action = oracle.actions[actionIndex++]
                when (action.kind) {
                    "hover" -> host.input.move(action.x!! * 319 / 320, action.y!! * 199 / 200)
                    "key" -> host.input.key(action.key!!)
                    "click" -> {
                        host.input.button(left = true, right = false)
                        host.input.button(left = false, right = false)
                    }
                    else -> error("unknown action ${action.kind}")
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
            try {
                boot(res, trackFlush, wrap = recorder::around, onDestroyed = host::objectDestroyed)
                error("expected StopRun")
            } catch (_: StopRun) {
                // expected
            } catch (t: Throwable) {
                val tail = recorder.calls.takeLast(15).joinToString("\n") { "  ${it.name}${it.args} -> ${it.ret}" }
                throw AssertionError("failed with ${t.message} after:\n$tail", t)
            }
        }

        assertEquals(oracle.actions.map { it.afterCall }, actualActionOffsets, "calls per action")

        for ((idx, frameHash, palHash) in frameChecks) {
            val expected = framesByAction.getValue(idx)
            assertEquals(expected.frameSha256, frameHash, "frame sha256 after action $idx")
            assertEquals(expected.paletteSha256, palHash, "palette sha256 after action $idx")
        }
        assertEquals(oracle.frames.size, frameChecks.size, "all non-click frames checked")

        val actual = recorder.calls.subList(recordingStart, recorder.calls.size).filterNoOpDispatches()
        assertEquals(oracle.calls.size, actual.size, "filtered call count")

        for (i in actual.indices) {
            val e = oracle.calls[i]
            val a = actual[i]
            assertEquals(e.name, a.name, "call $i name")
            assertEquals(e.depth, a.depth, "call $i (${e.name}) depth")
            assertEquals(
                comparableArgs(e.name, e.args),
                comparableArgs(a.name, a.args),
                "call $i (${e.name}) args",
            )
            if (e.name in RETURNS_A_VALUE && a.ret != null) {
                assertEquals(e.ret?.toInt(), a.ret.toInt(), "call $i (${e.name}) result")
            }
        }
    }

    @Test fun `clicking Continue the Quest at 159,121 draws the restore-menu fixture pixel-exact`() {
        val res = GameData.res
        assumeTrue(res != null, "game data not staged")

        var flushed = false
        var stage = 0
        lateinit var host: Host
        host = Host(
            res = res!!,
            clock = Clock {},
            idle = {
                if (!flushed) return@Host
                when (stage++) {
                    0 -> {
                        host.input.move(159, 121)
                        host.input.button(left = true, right = false)
                        host.input.button(left = false, right = false)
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

        val restoreMenu = readManifest().fixtures.find { it.name == "restore-menu" }
        assertNotNull(restoreMenu, "restore-menu fixture missing from manifest")
        val restoreImg = host.pointer.composite(host.screen.page1, 159, 121)
        assertEquals(restoreMenu.frame.sha256, sha256(restoreImg.pixels), "restore-menu frame sha256")
        assertEquals(restoreMenu.palette.sha256, sha256(host.dac.rgb), "restore-menu palette sha256")
    }
}
