package dev.pelotasplus.eob3.agentserver

import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.gfx.Dac
import dev.pelotasplus.eob3.engine.host.Clock
import dev.pelotasplus.eob3.engine.host.Host
import dev.pelotasplus.eob3.engine.host.HostNatives
import dev.pelotasplus.eob3.engine.host.SessionEnd
import dev.pelotasplus.eob3.engine.host.UnimplementedNative
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.save.SaveSlot
import dev.pelotasplus.eob3.engine.vm.Natives
import dev.pelotasplus.eob3.engine.vm.Vm
import dev.pelotasplus.eob3.engine.vm.VmFault
import dev.pelotasplus.eob3.engine.vm.boot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors

data class PartyState(
    val level: Int,
    val x: Int,
    val y: Int,
    val facing: Int,
)

data class AudioEvent(
    val kind: String,
    val bytes: Int,
    val sampleRate: Int? = null,
)

data class WalkResult(
    val completed: Int,
    val blocked: Boolean,
    val state: DriverState,
)

data class DriverState(
    val status: String,
    val detail: String? = null,
    val pointerX: Int,
    val pointerY: Int,
    val pointerVisible: Boolean,
    val screenVersion: Long,
    val party: PartyState? = null,
)

class GameDriver(
    private val gameDir: File,
    private val saveOverlay: File? = null,
) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "eob3-agent-vm").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(dispatcher)

    private sealed interface Action {
        class Inspect(val reply: CompletableDeferred<DriverState>) : Action
        class Screenshot(val reply: CompletableDeferred<ByteArray>) : Action
        class Move(val x: Int, val y: Int, val reply: CompletableDeferred<DriverState>) : Action
        class Click(val x: Int, val y: Int, val right: Boolean, val reply: CompletableDeferred<DriverState>) : Action
        class Key(val biosCode: Int, val reply: CompletableDeferred<DriverState>) : Action
        class Tick(val count: Int, val reply: CompletableDeferred<DriverState>) : Action
        class SaveTitles(val reply: CompletableDeferred<List<String>>) : Action
        class Party(val reply: CompletableDeferred<List<PcInfo>>) : Action
        class Entities(val radius: Int, val reply: CompletableDeferred<List<EntityInfo>>) : Action
        class Inventory(val slot: Int?, val reply: CompletableDeferred<List<PcInventory>>) : Action
        class AsciiMap(val radius: Int, val reply: CompletableDeferred<String>) : Action
        class InspectObject(val index: Int, val reply: CompletableDeferred<ObjectFields?>) : Action
        class CellObjects(val x: Int, val y: Int, val reply: CompletableDeferred<List<CellObject>?>) : Action
        class ListObjects(val from: Int, val to: Int, val reply: CompletableDeferred<List<ObjectSummary>>) : Action
    }

    private var job: Job? = null
    private var actions = Channel<Action>(Channel.UNLIMITED)
    private var host: Host? = null
    private var latestVm: Vm? = null
    private var end: SessionEnd? = null
    private val inspector = WorldInspector()
    private val audioEventsLock = Any()
    private val audioEvents = ArrayDeque<AudioEvent>()

    internal fun recordAudio(ev: AudioEvent) {
        synchronized(audioEventsLock) {
            if (audioEvents.size >= 64) audioEvents.removeFirst()
            audioEvents.addLast(ev)
        }
    }

    fun audioLog(clear: Boolean = false): List<AudioEvent> = synchronized(audioEventsLock) {
        val copy = audioEvents.toList()
        if (clear) audioEvents.clear()
        copy
    }

    fun loadSave(slot: Int = 1): DriverState {
        require(slot in 1..SaveSlot.NUM_SAVEGAMES) { "slot must be in 1..${SaveSlot.NUM_SAVEGAMES}" }
        click(159, 121)
        val rowY = 21 + (slot - 1) * 7
        return click(70, rowY)
    }

    fun start(): DriverState = runBlocking {
        stopInternal()
        val eyeRes = File(gameDir, "EYE.RES")
        require(eyeRes.isFile) { "EYE.RES not found at ${eyeRes.absolutePath}" }
        val res = ResFile(eyeRes.readBytes())
        val saves = openSaveStore(gameDir, saveOverlay)
        runCatching { saves.readDirectory() }

        actions = Channel(Channel.UNLIMITED)
        end = null
        latestVm = null
        synchronized(audioEventsLock) { audioEvents.clear() }
        val transferFiles = buildMap {
            for (name in listOf("CHARGEN/CREATE.SAV", "TRANSFER.SAV")) {
                val file = File(gameDir, name)
                if (file.isFile) put(name, file.readBytes())
            }
        }

        val audioSink = object : SoundSink {
            override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) {
                recordAudio(AudioEvent("sample", pcmUnsigned8.size, sampleRate))
            }

            override fun playSequence(xmi: ByteArray) {
                recordAudio(AudioEvent("sequence", xmi.size))
            }

            override fun stopSequence() {
                recordAudio(AudioEvent("stop_sequence", 0))
            }

            override fun stopAll() {
                recordAudio(AudioEvent("stop", 0))
            }
        }

        val ready = CompletableDeferred<DriverState>()
        var flushed = false
        var pendingReply: CompletableDeferred<DriverState>? = null
        var remainingTicks = 0

        lateinit var currentHost: Host
        currentHost = Host(
            res = res,
            clock = Clock { yield() },
            idle = {
                if (!flushed) return@Host
                if (!ready.isCompleted) {
                    ready.complete(snapshot(currentHost))
                }
                if (remainingTicks > 0) {
                    remainingTicks--
                    currentHost.input.tick()
                    currentHost.input.tick()
                    return@Host
                }
                pendingReply?.let {
                    pendingReply = null
                    it.complete(snapshot(currentHost))
                }
                while (true) {
                    when (val action = actions.receive()) {
                        is Action.Inspect -> action.reply.complete(snapshot(currentHost))
                        is Action.Screenshot -> {
                            val img = currentHost.pointer.composite(
                                currentHost.screen.page1,
                                currentHost.input.x,
                                currentHost.input.y,
                            )
                            val pal = IntArray(Dac.COLOURS) { currentHost.dac.argb(it) }
                            action.reply.complete(encodePng(img, pal))
                        }
                        is Action.SaveTitles -> {
                            runCatching { currentHost.saves.readDirectory() }
                            val titles = (0 until SaveSlot.NUM_SAVEGAMES).map { currentHost.saves.title(SaveSlot(it)) }
                            action.reply.complete(titles)
                        }
                        is Action.Party -> {
                            val list = latestVm?.let { inspector.readPartyMembers(it) }.orEmpty()
                            action.reply.complete(list)
                        }
                        is Action.Entities -> {
                            val vm = latestVm
                            val party = vm?.let { inspector.readPartyState(it) }
                            val list = if (vm != null && party != null) {
                                inspector.readNearbyEntities(vm, party, action.radius)
                            } else {
                                emptyList()
                            }
                            action.reply.complete(list)
                        }
                        is Action.Inventory -> {
                            val list = latestVm?.let { inspector.readInventory(it, action.slot) }.orEmpty()
                            action.reply.complete(list)
                        }
                        is Action.AsciiMap -> {
                            val vm = latestVm
                            val party = vm?.let { inspector.readPartyState(it) }
                            val text = if (vm != null && party != null) {
                                val nearby = inspector.readNearbyEntities(vm, party, action.radius)
                                inspector.renderAsciiMap(party, nearby, action.radius, inspector.readLevelGrid(vm))
                            } else {
                                "no active party"
                            }
                            action.reply.complete(text)
                        }
                        is Action.InspectObject -> {
                            val fields = latestVm?.let { inspector.readObjectFields(it, action.index) }
                            action.reply.complete(fields)
                        }
                        is Action.CellObjects -> {
                            action.reply.complete(latestVm?.let { inspector.readCellChain(it, action.x, action.y) })
                        }
                        is Action.ListObjects -> {
                            val list = latestVm?.let { inspector.listObjects(it, action.from, action.to) }.orEmpty()
                            action.reply.complete(list)
                        }
                        is Action.Move -> {
                            currentHost.input.move(action.x.coerceIn(0, 319), action.y.coerceIn(0, 199))
                            pendingReply = action.reply
                            return@Host
                        }
                        is Action.Click -> {
                            val x = action.x.coerceIn(0, 319)
                            val y = action.y.coerceIn(0, 199)
                            currentHost.input.move(x, y)
                            if (action.right) {
                                currentHost.input.button(left = false, right = true)
                                currentHost.input.button(left = false, right = false)
                            } else {
                                currentHost.input.button(left = true, right = false)
                                currentHost.input.button(left = false, right = false)
                            }
                            remainingTicks = 2
                            pendingReply = action.reply
                            return@Host
                        }
                        is Action.Key -> {
                            currentHost.input.key(action.biosCode)
                            remainingTicks = 4
                            pendingReply = action.reply
                            return@Host
                        }
                        is Action.Tick -> {
                            remainingTicks = action.count.coerceIn(1, 120) - 1
                            currentHost.input.tick()
                            currentHost.input.tick()
                            pendingReply = action.reply
                            return@Host
                        }
                    }
                }
            },
            saves = saves,
            soundSink = audioSink,
            transferFiles = transferFiles,
        )
        host = currentHost

        val natives = HostNatives(currentHost)
        val tracking = Natives { call, name, args ->
            latestVm = call.vm
            if (name == "flush_input_events") flushed = true
            natives.call(call, name, args)
        }

        job = scope.launch {
            val finished: SessionEnd = try {
                boot(
                    res,
                    tracking,
                    onDestroyed = currentHost::objectDestroyed,
                    onLaunch = { command ->
                        currentHost.playLaunched(command, ::readCinematic) { false }
                    },
                )
                SessionEnd.Quit
            } catch (e: UnimplementedNative) {
                SessionEnd.Stopped(e)
            } catch (e: VmFault) {
                SessionEnd.Faulted(e)
            }
            end = finished
            val snap = snapshot(currentHost)
            if (!ready.isCompleted) ready.complete(snap)
            pendingReply?.let {
                pendingReply = null
                it.complete(snap)
            }
            while (true) {
                val action = actions.tryReceive().getOrNull() ?: break
                completeEnded(action, currentHost, snap)
            }
        }
        ready.await()
    }

    fun state(): DriverState = runBlocking {
        val h = host ?: return@runBlocking DriverState("idle", "call start first", 0, 0, false, 0)
        if (end != null) return@runBlocking snapshot(h)
        val reply = CompletableDeferred<DriverState>()
        actions.send(Action.Inspect(reply))
        reply.await()
    }

    fun screenshotPng(): ByteArray = runBlocking {
        val h = requireNotNull(host) { "game not started; call start first" }
        if (end != null) {
            val img = h.pointer.composite(h.screen.page1, h.input.x, h.input.y)
            val pal = IntArray(Dac.COLOURS) { h.dac.argb(it) }
            return@runBlocking encodePng(img, pal)
        }
        val reply = CompletableDeferred<ByteArray>()
        actions.send(Action.Screenshot(reply))
        reply.await()
    }

    fun frameHash(): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(screenshotPng())
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun move(x: Int, y: Int): DriverState = runBlocking {
        val h = requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking snapshot(h)
        val reply = CompletableDeferred<DriverState>()
        actions.send(Action.Move(x, y, reply))
        reply.await()
    }

    fun click(x: Int, y: Int, right: Boolean = false): DriverState = runBlocking {
        val h = requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking snapshot(h)
        val reply = CompletableDeferred<DriverState>()
        actions.send(Action.Click(x, y, right, reply))
        reply.await()
    }

    fun key(nameOrChar: String): DriverState = runBlocking {
        val h = requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking snapshot(h)
        val code = parseBiosKey(nameOrChar)
            ?: throw IllegalArgumentException("unknown key: $nameOrChar")
        val reply = CompletableDeferred<DriverState>()
        actions.send(Action.Key(code, reply))
        reply.await()
    }

    fun keys(sequence: List<String>): DriverState {
        var latest = state()
        for (k in sequence) {
            if (latest.status != "running") break
            latest = key(k)
        }
        return latest
    }

    fun tick(count: Int = 2): DriverState = runBlocking {
        val h = requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking snapshot(h)
        val reply = CompletableDeferred<DriverState>()
        actions.send(Action.Tick(count, reply))
        reply.await()
    }

    fun saveTitles(): List<String> = runBlocking {
        val h = requireNotNull(host) { "game not started; call start first" }
        if (end != null) {
            runCatching { h.saves.readDirectory() }
            return@runBlocking (0 until SaveSlot.NUM_SAVEGAMES).map { h.saves.title(SaveSlot(it)) }
        }
        val reply = CompletableDeferred<List<String>>()
        actions.send(Action.SaveTitles(reply))
        reply.await()
    }

    fun party(): List<PcInfo> = runBlocking {
        requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking latestVm?.let { inspector.readPartyMembers(it) }.orEmpty()
        val reply = CompletableDeferred<List<PcInfo>>()
        actions.send(Action.Party(reply))
        reply.await()
    }

    fun entities(radius: Int = 5): List<EntityInfo> = runBlocking {
        requireNotNull(host) { "game not started; call start first" }
        val r = radius.coerceIn(0, 32)
        if (end != null) {
            val vm = latestVm ?: return@runBlocking emptyList()
            val p = inspector.readPartyState(vm) ?: return@runBlocking emptyList()
            return@runBlocking inspector.readNearbyEntities(vm, p, r)
        }
        val reply = CompletableDeferred<List<EntityInfo>>()
        actions.send(Action.Entities(r, reply))
        reply.await()
    }

    fun inventory(slot: Int? = null): List<PcInventory> = runBlocking {
        requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking latestVm?.let { inspector.readInventory(it, slot) }.orEmpty()
        val reply = CompletableDeferred<List<PcInventory>>()
        actions.send(Action.Inventory(slot, reply))
        reply.await()
    }

    fun asciiMap(radius: Int = 6): String = runBlocking {
        requireNotNull(host) { "game not started; call start first" }
        val r = radius.coerceIn(1, MAX_MAP_RADIUS)
        if (end != null) {
            val vm = latestVm ?: return@runBlocking "no active party"
            val p = inspector.readPartyState(vm) ?: return@runBlocking "no active party"
            return@runBlocking inspector.renderAsciiMap(p, inspector.readNearbyEntities(vm, p, r), r, inspector.readLevelGrid(vm))
        }
        val reply = CompletableDeferred<String>()
        actions.send(Action.AsciiMap(r, reply))
        reply.await()
    }

    fun inspectObject(index: Int): ObjectFields? = runBlocking {
        requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking latestVm?.let { inspector.readObjectFields(it, index) }
        val reply = CompletableDeferred<ObjectFields?>()
        actions.send(Action.InspectObject(index, reply))
        reply.await()
    }

    fun cellObjects(x: Int, y: Int): List<CellObject>? = runBlocking {
        requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking latestVm?.let { inspector.readCellChain(it, x, y) }
        val reply = CompletableDeferred<List<CellObject>?>()
        actions.send(Action.CellObjects(x, y, reply))
        reply.await()
    }

    fun listObjects(from: Int = 0, to: Int = 63): List<ObjectSummary> = runBlocking {
        requireNotNull(host) { "game not started; call start first" }
        if (end != null) return@runBlocking latestVm?.let { inspector.listObjects(it, from, to) }.orEmpty()
        val reply = CompletableDeferred<List<ObjectSummary>>()
        actions.send(Action.ListObjects(from, to, reply))
        reply.await()
    }

    fun step(direction: String): DriverState = key(directionKey(direction))

    fun walkPath(directions: List<String>): WalkResult {
        var current = state()
        var completed = 0
        for (dir in directions) {
            if (current.status != "running") return WalkResult(completed, blocked = true, state = current)
            val prevParty = current.party ?: return WalkResult(completed, blocked = true, state = current)
            val next = step(dir)
            val nextParty = next.party
            val isTurn = dir.lowercase() in setOf("turn_left", "tl", "turn_right", "tr")
            val moved = nextParty != null && if (isTurn) {
                nextParty.facing != prevParty.facing
            } else {
                nextParty.x != prevParty.x || nextParty.y != prevParty.y || nextParty.level != prevParty.level
            }
            current = next
            if (!moved) return WalkResult(completed, blocked = true, state = current)
            completed++
        }
        return WalkResult(completed, blocked = false, state = current)
    }

    private fun readCinematic(name: String): ByteArray? = try {
        File(gameDir, name).takeIf { it.isFile }?.readBytes()
    } catch (e: IOException) {
        System.err.println("cinematic $name unreadable, skipped: ${e.message}")
        null
    }

    private fun completeEnded(action: Action, h: Host, snap: DriverState) {
        when (action) {
            is Action.Inspect -> action.reply.complete(snap)
            is Action.Move -> action.reply.complete(snap)
            is Action.Click -> action.reply.complete(snap)
            is Action.Key -> action.reply.complete(snap)
            is Action.Tick -> action.reply.complete(snap)
            is Action.Screenshot -> {
                val img = h.pointer.composite(h.screen.page1, h.input.x, h.input.y)
                val pal = IntArray(Dac.COLOURS) { h.dac.argb(it) }
                action.reply.complete(encodePng(img, pal))
            }
            is Action.SaveTitles -> {
                val titles = (0 until SaveSlot.NUM_SAVEGAMES).map { h.saves.title(SaveSlot(it)) }
                action.reply.complete(titles)
            }
            is Action.Party -> action.reply.complete(latestVm?.let { inspector.readPartyMembers(it) }.orEmpty())
            is Action.Entities -> action.reply.complete(emptyList())
            is Action.Inventory -> action.reply.complete(latestVm?.let { inspector.readInventory(it, action.slot) }.orEmpty())
            is Action.AsciiMap -> action.reply.complete("no active party")
            is Action.InspectObject -> action.reply.complete(latestVm?.let { inspector.readObjectFields(it, action.index) })
            is Action.ListObjects -> action.reply.complete(latestVm?.let { inspector.listObjects(it, action.from, action.to) }.orEmpty())
            is Action.CellObjects -> action.reply.complete(latestVm?.let { inspector.readCellChain(it, action.x, action.y) })
        }
    }

    private fun snapshot(h: Host): DriverState {
        val (status, detail) = when (val e = end) {
            null -> "running" to null
            SessionEnd.Quit -> "quit" to null
            is SessionEnd.Stopped -> "stopped" to e.reason.name
            is SessionEnd.Faulted -> "faulted" to e.fault.message
        }
        return DriverState(
            status = status,
            detail = detail,
            pointerX = h.input.x,
            pointerY = h.input.y,
            pointerVisible = h.pointer.visible,
            screenVersion = h.screen.version,
            party = latestVm?.let { inspector.readPartyState(it) },
        )
    }

    private suspend fun stopInternal() {
        job?.cancelAndJoin()
        job = null
        actions.close()
    }

    override fun close() {
        runBlocking { stopInternal() }
        dispatcher.close()
        executor.shutdownNow()
    }

    companion object {
        internal fun directionKey(direction: String): String = when (direction.lowercase()) {
            "forward", "f", "up" -> "up"
            "back", "backward", "b", "down" -> "down"
            "left", "strafe_left", "l" -> "left"
            "right", "strafe_right", "r" -> "right"
            "turn_left", "tl" -> "home"
            "turn_right", "tr" -> "pageup"
            else -> throw IllegalArgumentException("unknown direction: $direction")
        }

        fun parseBiosKey(name: String): Int? = when (name.lowercase()) {
            "enter", "return" -> 0x1C0D
            "escape", "esc" -> 0x011B
            "backspace" -> 0x0E08
            "tab" -> 0x0F09
            "space" -> 0x3920
            "up" -> 0x4800
            "down" -> 0x5000
            "left" -> 0x4B00
            "right" -> 0x4D00
            "home" -> 0x4700
            "end" -> 0x4F00
            "pageup", "pgup" -> 0x4900
            "pagedown", "pgdn" -> 0x5100
            "f1" -> 0x3B00
            "f2" -> 0x3C00
            "f3" -> 0x3D00
            "f4" -> 0x3E00
            "f5" -> 0x3F00
            "f6" -> 0x4000
            "f7" -> 0x4100
            "f8" -> 0x4200
            "f9" -> 0x4300
            "f10" -> 0x4400
            else -> if (name.length == 1 && name[0].code in 0x20..0x7E) {
                name[0].code
            } else {
                null
            }
        }
    }
}
