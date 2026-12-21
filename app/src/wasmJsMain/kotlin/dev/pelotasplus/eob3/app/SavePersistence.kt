package dev.pelotasplus.eob3.app

import kotlinx.browser.window
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

@OptIn(ExperimentalEncodingApi::class)
actual object SavePersistence {
    private const val PREFIX = "eob3.save."

    actual fun loadOverlay(): Map<String, ByteArray> {
        val storage = window.localStorage
        val out = mutableMapOf<String, ByteArray>()
        for (i in 0 until storage.length) {
            val key = storage.key(i) ?: continue
            if (!key.startsWith(PREFIX)) continue
            val encoded = storage.getItem(key) ?: continue
            val name = key.removePrefix(PREFIX)
            try {
                out[name] = Base64.decode(encoded)
            } catch (_: Throwable) {
                // Ignore corrupt entry
            }
        }
        return out
    }

    actual fun persist(name: String, data: ByteArray): Boolean {
        if (name.endsWith(".TMP", ignoreCase = true)) return true
        return try {
            window.localStorage.setItem(PREFIX + name, Base64.encode(data))
            true
        } catch (_: Throwable) {
            false // quota or private browsing
        }
    }
}
