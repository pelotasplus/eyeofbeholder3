package dev.pelotasplus.eob3.app

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual object SavePersistence {
    private fun saveDir(): String? {
        val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String ?: return null
        return "$docs/eob3-saves"
    }

    actual fun loadOverlay(): Map<String, ByteArray> {
        val dir = saveDir() ?: return emptyMap()
        val fm = NSFileManager.defaultManager
        val entries = fm.contentsOfDirectoryAtPath(dir, error = null) ?: return emptyMap()
        val out = mutableMapOf<String, ByteArray>()
        for (entry in entries) {
            val name = entry as? String ?: continue
            if (name.endsWith(".TMP", ignoreCase = true)) continue
            val data = NSData.dataWithContentsOfFile("$dir/$name") ?: continue
            val len = data.length.toInt()
            val bytes = ByteArray(len)
            if (len > 0) {
                bytes.usePinned { pinned ->
                    memcpy(pinned.addressOf(0), data.bytes, data.length)
                }
            }
            out[name.uppercase()] = bytes
        }
        return out
    }

    actual fun persist(name: String, data: ByteArray): Boolean {
        if (name.endsWith(".TMP", ignoreCase = true)) return true
        val dir = saveDir() ?: return false
        val fm = NSFileManager.defaultManager
        fm.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
        val nsData = if (data.isEmpty()) {
            NSData()
        } else {
            data.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = data.size.toULong())
            }
        }
        return nsData.writeToFile("$dir/$name", atomically = true)
    }
}
