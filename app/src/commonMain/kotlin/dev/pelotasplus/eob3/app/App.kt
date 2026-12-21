package dev.pelotasplus.eob3.app

import androidx.compose.foundation.background
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.pelotasplus.eob3.app.generated.resources.Res
import dev.pelotasplus.eob3.engine.gfx.Screen
import dev.pelotasplus.eob3.engine.host.Clock
import dev.pelotasplus.eob3.engine.host.Session
import dev.pelotasplus.eob3.engine.host.SessionEnd
import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.save.SaveSlot
import dev.pelotasplus.eob3.engine.save.SaveStore
import org.jetbrains.compose.resources.ExperimentalResourceApi

@OptIn(ExperimentalResourceApi::class)
@Composable
fun App(showTouchControls: Boolean = false, onToggleFullscreen: () -> Unit = {}) {
    var loadError by remember { mutableStateOf<String?>(null) }
    var newSession by remember { mutableStateOf<(() -> Session)?>(null) }
    var session by remember { mutableStateOf<Session?>(null) }
    var end by remember { mutableStateOf<SessionEnd?>(null) }
    var muted by remember { mutableStateOf(false) }
    var debugOpen by remember { mutableStateOf(false) }
    var showingMap by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val bytes = try {
            Res.readBytes("files/eob3/EYE.RES")
        } catch (t: Throwable) {
            loadError = "Game data is not staged.\nRun: ./gradlew :app:stageGameData\n(${t.message})"
            return@LaunchedEffect
        }
        val staged = try {
            Res.readBytes("files/eob3/files.txt").decodeToString()
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        } catch (_: Throwable) {
            null // Older staging without a manifest: try every optional file.
        }
        fun isStaged(path: String): Boolean = staged == null || path in staged
        val saveFiles = mutableMapOf<String, ByteArray>()
        val initialSaves = buildList {
            add(SaveStore.SAVEDIR_NAME)
            for (slot in 0 until SaveSlot.NUM_SAVEGAMES) {
                val s = slot.toString().padStart(2, '0')
                add("ITEMS_$s.BIN")
                for (lvl in 1..14) {
                    add("LVL${lvl.toString().padStart(2, '0')}_$s.BIN")
                }
            }
        }
        for (name in initialSaves) {
            if (!isStaged("SAVEGAME/$name")) continue
            try {
                saveFiles[name] = Res.readBytes("files/eob3/SAVEGAME/$name")
            } catch (_: Throwable) {
                // Optional until staged
            }
        }
        saveFiles.putAll(SavePersistence.loadOverlay())
        val transferFiles = buildMap {
            for (name in listOf("CHARGEN/CREATE.SAV", "TRANSFER.SAV")) {
                if (!isStaged(name)) continue
                try {
                    put(name, Res.readBytes("files/eob3/$name"))
                } catch (_: Throwable) {
                    // Optional until staged
                }
            }
        }
        val res = ResFile(bytes)
        val saves = SaveStore(saveFiles) { name, data ->
            if (!SavePersistence.persist(name, data)) saveFailed = true
        }
        newSession = {
            Session(
                res = res,
                clock = VblankPacer().let { pacer ->
                    Clock { n ->
                        if (!pacer.owe(n)) {
                            while (!withFrameNanos(pacer::frame)) Unit
                        }
                    }
                },
                pause = { withFrameNanos {} },
                saves = saves,
                soundSink = createSoundSink(),
                transferFiles = transferFiles,
                cinematics = { name ->
                    if (!isStaged(name)) {
                        null
                    } else {
                        try {
                            Res.readBytes("files/eob3/$name")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null // Optional until staged
                        }
                    }
                },
            )
        }
        session = newSession?.invoke()
    }

    val currentSession = session
    if (loadError != null) {
        OverlayMessage(loadError!!)
        return
    }
    if (currentSession == null) {
        OverlayMessage("Loading EYE.RES…")
        return
    }

    DisposableEffect(currentSession) {
        onDispose { currentSession.stopAudio() }
    }

    LaunchedEffect(currentSession) {
        when (val ended = currentSession.run()) {
            // "Abandon Quest" quits; with nowhere to quit to, the game starts over.
            SessionEnd.Quit -> session = newSession?.invoke()?.also { it.setMuted(muted) }
            else -> end = ended
        }
    }

    LaunchedEffect(currentSession, end) {
        if (end != null) return@LaunchedEffect
        val ticker = Ticker()
        while (true) {
            withFrameNanos { nanos ->
                repeat(ticker.advance(nanos)) { currentSession.tick() }
            }
        }
    }

    val version by currentSession.frameVersion.collectAsState()
    val image = remember(currentSession, version) {
        currentSession.frame().toImageBitmap(currentSession.palette())
    }

    val dungeonMap = remember(currentSession, version, showingMap, debugOpen) {
        if (showingMap || debugOpen) currentSession.dungeonMap() else null
    }

    val toggleMute = {
        val next = !muted
        muted = next
        currentSession.setMuted(next)
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        GameCanvas(
            image = image,
            session = currentSession,
            onToggleMute = toggleMute,
            onToggleFullscreen = onToggleFullscreen,
            takeFocus = !debugOpen,
        )
        if (showTouchControls) {
            TouchControls(
                session = currentSession,
                muted = muted,
                onToggleMute = toggleMute,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        if (showingMap && dungeonMap != null) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val gameWidth = with(LocalDensity.current) {
                    Viewport(maxWidth.toPx(), maxHeight.toPx()).rect.width.toDp()
                }
                MiniMap(
                    map = dungeonMap,
                    modifier = Modifier.align(Alignment.BottomEnd).size(gameWidth * MAP_SIDE / Screen.WIDTH),
                )
            }
        }
        if (muted) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 56.dp, end = 12.dp)
                    .background(Color(0xAA000000))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(text = "MUTED (F12)", color = Color.White)
            }
        }
        if (saveFailed) {
            LaunchedEffect(Unit) {
                delay(SAVE_FAILED_SHOWN)
                saveFailed = false
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
                    .background(Color(0xCC800000))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(text = "Save failed: there is no room left to store it.", color = Color.White)
            }
        }
        DebugMenu(
            expanded = debugOpen,
            onExpandedChange = { debugOpen = it },
            showingMap = showingMap,
            onShowMap = { showingMap = it },
            whereTheyStand = dungeonMap?.party?.let(::whereTheyStand),
        )
        when (val status = end) {
            is SessionEnd.Stopped -> OverlayBanner("Stopped at unimplemented native: ${status.reason.name}")
            is SessionEnd.Faulted -> OverlayBanner("VM fault: ${status.fault.message}")
            else -> Unit
        }
    }
}

private val SAVE_FAILED_SHOWN = 6.seconds

@Composable
private fun OverlayMessage(text: String) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = Color.White)
    }
}

@Composable
private fun OverlayBanner(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xAA000000))
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = Color.White)
    }
}
