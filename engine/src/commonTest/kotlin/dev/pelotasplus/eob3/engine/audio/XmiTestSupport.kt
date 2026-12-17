package dev.pelotasplus.eob3.engine.audio

internal fun be32(v: Int): ByteArray = byteArrayOf(
    (v ushr 24).toByte(),
    (v ushr 16).toByte(),
    (v ushr 8).toByte(),
    v.toByte(),
)

internal fun chunk(tag: String, payload: ByteArray): ByteArray {
    val pad = if (payload.size % 2 == 1) byteArrayOf(0) else byteArrayOf()
    return tag.encodeToByteArray() + be32(payload.size) + payload + pad
}

internal fun form(type: String, vararg children: ByteArray): ByteArray {
    var body = type.encodeToByteArray()
    for (c in children) body += c
    return chunk("FORM", body)
}

internal fun cat(type: String, vararg children: ByteArray): ByteArray {
    var body = type.encodeToByteArray()
    for (c in children) body += c
    return chunk("CAT ", body)
}
