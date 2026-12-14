package dev.pelotasplus.eob3.app

expect object SavePersistence {
    fun loadOverlay(): Map<String, ByteArray>
    fun persist(name: String, data: ByteArray)
}
