package dev.pelotasplus.eob3.engine.cine

import dev.pelotasplus.eob3.engine.audio.parseXmi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** When an XMIDI sequence's frame callbacks fire, counted from its start; a cinematic keeps time by them. */
fun beatsOf(xmi: ByteArray): List<Duration> =
    parseXmi(xmi).firstOrNull()?.events.orEmpty()
        .filter { it.status and 0xF0 == 0xB0 && it.data1 == CALLBACK_CONTROLLER && it.data2 == FRAME_CALLBACK }
        .map { (it.tick.toDouble() / TICKS_PER_SECOND).seconds }

private const val CALLBACK_CONTROLLER = 119
private const val FRAME_CALLBACK = 127
private const val TICKS_PER_SECOND = 120
