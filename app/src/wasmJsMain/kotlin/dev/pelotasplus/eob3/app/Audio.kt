package dev.pelotasplus.eob3.app

import dev.pelotasplus.eob3.engine.audio.SoundSink
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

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
            state = { ctx: new AudioCtx(), sources: [] };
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
    } catch (_) {}
}"""
)
