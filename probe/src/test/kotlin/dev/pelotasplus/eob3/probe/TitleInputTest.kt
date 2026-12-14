package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.host.Clock
import dev.pelotasplus.eob3.engine.host.Host
import dev.pelotasplus.eob3.engine.host.HostNatives
import dev.pelotasplus.eob3.engine.host.UnimplementedNative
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
import kotlin.test.assertTrue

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

    private fun comparable(name: String, arg: Long): Int =
        if (name in TAKES_STRINGS) (arg and 0xFFFF).toInt() else arg.toInt()

    @Test fun `the title answers hover, keys and click like the recording up to the 1b frontier`() {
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
                        host.input.move(action.x!! + 1, action.y!!)
                    }
                    else -> error("unknown action ${action.kind}")
                }
            },
        )

        val natives = HostNatives(host)
        val trackFlush = Natives { call, name, args ->
            if (name == "flush_input_events") flushed = true
            natives.call(call, name, args)
        }

        val frontier = runBlocking {
            assertFailsWith<UnimplementedNative> {
                boot(res, trackFlush, wrap = recorder::around, onDestroyed = host::objectDestroyed)
            }
        }

        assertEquals(FRONTIER_NATIVE, frontier.name, "1b frontier native")
        assertEquals(oracle.actions.map { it.afterCall }, actualActionOffsets, "calls per action")

        for ((idx, frameHash, palHash) in frameChecks) {
            val expected = framesByAction.getValue(idx)
            assertEquals(expected.frameSha256, frameHash, "frame sha256 after action $idx")
            assertEquals(expected.paletteSha256, palHash, "palette sha256 after action $idx")
        }
        assertEquals(oracle.frames.size, frameChecks.size, "all non-click frames checked")

        // Compare every recorded call up to (and including) the frontier call
        val actual = recorder.calls.subList(recordingStart, recorder.calls.size).filterNoOpDispatches()
        assertTrue(actual.isNotEmpty())
        assertEquals(FRONTIER_NATIVE, actual.last().name)
        assertTrue(actual.size <= oracle.calls.size)

        for (i in actual.indices) {
            val e = oracle.calls[i]
            val a = actual[i]
            assertEquals(e.name, a.name, "call $i name")
            assertEquals(e.depth, a.depth, "call $i (${e.name}) depth")
            assertEquals(
                e.args.map { comparable(e.name, it) },
                a.args.map { comparable(a.name, it) },
                "call $i (${e.name}) args",
            )
            if (e.name in RETURNS_A_VALUE && a.ret != null) {
                assertEquals(e.ret?.toInt(), a.ret.toInt(), "call $i (${e.name}) result")
            }
        }
    }

    companion object {
        const val FRONTIER_NATIVE = "load_sound_block"
    }
}
