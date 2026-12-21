package dev.pelotasplus.eob3.app

expect object SavePersistence {
    fun loadOverlay(): Map<String, ByteArray>
    /** False when the save could not be kept. */
    fun persist(name: String, data: ByteArray): Boolean
}
