package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * What a reference run captured. Only hashes and work-area paths are committed; the raw screens stay
 * in the work area, since they are pictures of the game.
 */
@Serializable
data class FixtureManifest(val source: FixtureSource, val fixtures: List<FixtureEntry> = emptyList())

/** A degraded manifest records that no live run was possible, and names no screens. */
@Serializable
enum class FixtureSource {
    @SerialName("reference") REFERENCE,
    @SerialName("degraded") DEGRADED,
}

@Serializable
data class FixtureEntry(val name: String, val cycle: Long, val frame: FileEntry, val palette: FileEntry)

/** [path] is relative to the work area, and must stay inside it. */
@Serializable
data class FileEntry(val path: String, val sha256: String)

/** One captured screen: 320×200 colour indices and the 256 6-bit colours they were shown in. */
class Fixture(val name: String, val frame: Frame, val palette: Palette)

private val json = Json { ignoreUnknownKeys = true }

fun readManifest(file: File = File("fixtures/eob3/fixture-manifest.json")): FixtureManifest =
    json.decodeFromString(file.readText())

fun workArea(): File = File(System.getenv("EOB3_WORK")?.takeIf { it.isNotBlank() } ?: "../eob3-work")

/**
 * Null when the manifest has no such screen or this machine never captured it. A capture with one of
 * its two files, or files that differ from their recorded size or hash, is a different run, and
 * fails rather than stands in for it.
 */
fun loadFixture(name: String, manifest: FixtureManifest = readManifest(), work: File = workArea()): Fixture? {
    val entry = manifest.fixtures.find { it.name == name } ?: return null
    val frameFile = inside(work, entry.frame)
    val paletteFile = inside(work, entry.palette)
    if (!frameFile.exists() && !paletteFile.exists()) return null
    val pixels = verified(frameFile, entry.frame, WIDTH * HEIGHT)
    val rgb = verified(paletteFile, entry.palette, COLOURS * 3)
    val colours = (0 until COLOURS).map { i ->
        val (r, g, b) = (0..2).map { rgb[i * 3 + it].toInt() and 0xFF }
        if (maxOf(r, g, b) > 63) throw ResFormatException("${entry.palette.path} colour $i is past 6 bits")
        (r shl 16) or (g shl 8) or b
    }
    return Fixture(name, Frame(WIDTH, HEIGHT, pixels), Palette(colours))
}

private fun inside(work: File, entry: FileEntry): File {
    val root = work.toPath().toAbsolutePath().normalize()
    val path = root.resolve(entry.path).normalize()
    if (File(entry.path).isAbsolute || !path.startsWith(root)) {
        throw ResFormatException("${entry.path} is outside the work area")
    }
    val realRoot = runCatching { work.canonicalFile.toPath() }.getOrElse {
        throw ResFormatException("${entry.path} is outside the work area")
    }
    val realPath = runCatching { path.toFile().canonicalFile.toPath() }.getOrElse {
        throw ResFormatException("${entry.path} is outside the work area")
    }
    if (!realPath.startsWith(realRoot)) throw ResFormatException("${entry.path} is outside the work area")
    return realPath.toFile()
}

private fun verified(file: File, entry: FileEntry, size: Int): ByteArray {
    if (!file.isFile) throw ResFormatException("${entry.path} is missing")
    if (file.length() != size.toLong()) throw ResFormatException("${entry.path} holds ${file.length()} bytes, not $size")
    val bytes = file.readBytes()
    val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    if (sha != entry.sha256) throw ResFormatException("${entry.path} is not the captured file: sha256 $sha")
    return bytes
}

private const val WIDTH = 320
private const val HEIGHT = 200
private const val COLOURS = 256
