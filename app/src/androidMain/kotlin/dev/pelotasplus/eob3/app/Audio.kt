package dev.pelotasplus.eob3.app

import dev.pelotasplus.eob3.engine.audio.SoundSink

actual fun createSoundSink(): SoundSink = SoundSink.Silent
