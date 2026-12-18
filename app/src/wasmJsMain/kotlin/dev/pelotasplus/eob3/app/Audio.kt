package dev.pelotasplus.eob3.app

import dev.pelotasplus.eob3.engine.audio.SoundSink
import dev.pelotasplus.eob3.engine.audio.parseXmi
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.math.pow

@OptIn(ExperimentalEncodingApi::class)
actual fun createSoundSink(): SoundSink = WebAudioSoundSink()

@OptIn(ExperimentalEncodingApi::class)
private class WebAudioSoundSink : SoundSink {
    override fun playSample(pcmUnsigned8: ByteArray, sampleRate: Int) {
        if (pcmUnsigned8.isEmpty()) return
        runCatching {
            jsPlayPcmBase64(Base64.encode(pcmUnsigned8), sampleRate)
        }
    }

    override fun playSequence(xmi: ByteArray) {
        val seq = parseXmi(xmi).firstOrNull() ?: return
        val activeNotes = mutableMapOf<Int, Pair<Int, Int>>() // (ch<<8|note) -> (startTick, vel)
        val encoded = StringBuilder()
        for (ev in seq.events) {
            val high = ev.status and 0xF0
            val ch = ev.status and 0x0F
            if (ch == 9) continue // skip percussion channel for tonal synth
            val key = (ch shl 8) or ev.data1
            if (high == 0x90 && ev.data2 > 0) {
                activeNotes[key] = ev.tick to ev.data2
            } else if (high == 0x80 || (high == 0x90 && ev.data2 == 0)) {
                val start = activeNotes.remove(key) ?: continue
                val durTicks = maxOf(6, ev.tick - start.first)
                val startMs = (start.first * 1000) / 120
                val durMs = (durTicks * 1000) / 120
                val freq = (440.0 * 2.0.pow((ev.data1 - 69) / 12.0)).toInt()
                val vel = start.second
                if (encoded.isNotEmpty()) encoded.append(';')
                encoded.append(startMs).append(',').append(durMs).append(',').append(freq).append(',').append(vel)
            }
        }
        if (encoded.isEmpty()) return
        runCatching { jsPlayMidiNotes(encoded.toString()) }
    }

    override fun stopSequence() {
        runCatching { jsStopMusic() }
    }

    override fun stopAll() {
        runCatching { jsStopAllAudio() }
    }
}

private fun jsPlayPcmBase64(b64: String, sampleRate: Int): Unit = js(
    """{
    try {
        var AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
        if (!AudioCtx) return;
        var state = globalThis.__eob3Audio;
        if (!state) {
            state = { ctx: new AudioCtx(), sources: [], musicNodes: [] };
            globalThis.__eob3Audio = state;
        }
        if (state.ctx.state === 'suspended') {
            state.ctx.resume().catch(function() {});
        }
        var bin = atob(b64);
        var len = bin.length;
        if (len === 0) return;
        var buf = state.ctx.createBuffer(1, len, sampleRate);
        var ch = buf.getChannelData(0);
        for (var i = 0; i < len; i++) {
            ch[i] = (bin.charCodeAt(i) - 128) / 128.0;
        }
        var src = state.ctx.createBufferSource();
        src.buffer = buf;
        src.connect(state.ctx.destination);
        state.sources.push(src);
        src.onended = function() {
            var idx = state.sources.indexOf(src);
            if (idx >= 0) state.sources.splice(idx, 1);
        };
        src.start();
    } catch (_) {}
}"""
)

private fun jsPlayMidiNotes(encoded: String): Unit = js(
    """{
    try {
        var AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
        if (!AudioCtx) return;
        var state = globalThis.__eob3Audio;
        if (!state) {
            state = { ctx: new AudioCtx(), sources: [], musicNodes: [] };
            globalThis.__eob3Audio = state;
        }
        if (state.musicNodes) {
            for (var k = 0; k < state.musicNodes.length; k++) {
                try { state.musicNodes[k].stop(); } catch (_) {}
            }
            state.musicNodes.length = 0;
        }
        if (state.ctx.state === 'suspended') {
            state.ctx.resume().catch(function() {});
        }
        var now = state.ctx.currentTime + 0.02;
        var parts = encoded.split(';');
        var limit = Math.min(parts.length, 600);
        for (var i = 0; i < limit; i++) {
            var f = parts[i].split(',');
            if (f.length < 4) continue;
            var t0 = now + (parseInt(f[0], 10) / 1000.0);
            var dur = Math.max(0.03, parseInt(f[1], 10) / 1000.0);
            var freq = parseInt(f[2], 10);
            var gainVal = (parseInt(f[3], 10) / 127.0) * 0.08;
            var osc = state.ctx.createOscillator();
            var gain = state.ctx.createGain();
            osc.type = 'triangle';
            osc.frequency.setValueAtTime(freq, t0);
            gain.gain.setValueAtTime(0.0001, t0);
            gain.gain.linearRampToValueAtTime(gainVal, t0 + 0.01);
            gain.gain.exponentialRampToValueAtTime(0.0001, t0 + dur);
            osc.connect(gain);
            gain.connect(state.ctx.destination);
            osc.start(t0);
            osc.stop(t0 + dur + 0.02);
            state.musicNodes.push(osc);
        }
    } catch (_) {}
}"""
)

private fun jsStopAllAudio(): Unit = js(
    """{
    try {
        var state = globalThis.__eob3Audio;
        if (!state) return;
        var list = state.sources.slice();
        state.sources.length = 0;
        for (var i = 0; i < list.length; i++) {
            try { list[i].stop(); } catch (_) {}
        }
        if (state.musicNodes) {
            var m = state.musicNodes.slice();
            state.musicNodes.length = 0;
            for (var j = 0; j < m.length; j++) {
                try { m[j].stop(); } catch (_) {}
            }
        }
    } catch (_) {}
}"""
)

private fun jsStopMusic(): Unit = js(
    """{
    try {
        var state = globalThis.__eob3Audio;
        if (!state || !state.musicNodes) return;
        var m = state.musicNodes.slice();
        state.musicNodes.length = 0;
        for (var j = 0; j < m.length; j++) {
            try { m[j].stop(); } catch (_) {}
        }
    } catch (_) {}
}"""
)
