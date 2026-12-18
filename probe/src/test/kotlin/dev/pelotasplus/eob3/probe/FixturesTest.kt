package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import kotlinx.serialization.SerializationException
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FixturesTest {
    @TempDir lateinit var temp: File
    private val committed = File("fixtures/eob3")
    private val manifest by lazy { readManifest() }

    @Test fun `the manifest parses and says where it came from`() {
        when (manifest.source) {
            FixtureSource.REFERENCE -> assertEquals(
                listOf("title", "restore-menu", "quick-start-loaded", "one-step"),
                manifest.fixtures.map { it.name },
            )
            FixtureSource.DEGRADED -> assertEquals(emptyList(), manifest.fixtures)
        }
    }

    @Test fun `a manifest ignores unknown fields`() {
        val dir = Files.createTempDirectory("eob3-manifest").toFile()
        try {
            val file = File(dir, "manifest.json")
            file.writeText("""{"source":"degraded","unknown":true,"fixtures":[]}""")
            assertEquals(FixtureSource.DEGRADED, readManifest(file).source)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `malformed manifest JSON is refused`() {
        val file = File(work(), "bad-manifest.json").apply { writeText("{not json") }
        assertFailsWith<SerializationException> { readManifest(file) }
    }

    @Test fun `a manifest from nowhere known is refused`() {
        val file = File(work(), "m.json").apply { writeText("""{"source": "bogus"}""") }
        assertFailsWith<SerializationException> { readManifest(file) }
    }

    @Test fun `the checksums are exactly the files the manifest names`() {
        val lines = File(committed, "CHECKSUMS").readLines().filter { it.isNotEmpty() }
        assertTrue(lines.all { Regex("[0-9a-f]{64}  \\S+").matches(it) }, lines.toString())
        val named = manifest.fixtures.flatMap { listOf(it.frame, it.palette) }.map { "${it.sha256}  ${it.path}" }
        assertEquals(named.sorted(), lines.sorted())
    }

    @Test fun `a path that leaves the work area is refused`() {
        val work = work()
        for (path in listOf("../outside.idx", "/etc/hosts", "r/../../outside.idx")) {
            val entry = FixtureEntry("x", 0, FileEntry(path, "0"), FileEntry("r/x.rgb", "0"))
            val err = assertFailsWith<ResFormatException>(path) {
                loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
            }
            assertEquals("$path is outside the work area", err.message, path)
        }
    }

    @Test fun `a palette path that leaves the work area is refused`() {
        val work = work()
        val entry = FixtureEntry("x", 0, FileEntry("r/x.idx", "0"), FileEntry("../outside.rgb", "0"))
        assertEquals(
            "../outside.rgb is outside the work area",
            assertFailsWith<ResFormatException> {
                loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
            }.message,
        )
    }

    @Test fun `a symlink inside the work area that points outside is refused`() {
        val work = work()
        val outside = Files.createTempDirectory("eob3-outside").toFile()
        try {
            File(outside, "x.idx").writeBytes(ByteArray(64000))
            File(outside, "x.rgb").writeBytes(ByteArray(768))
            Files.createSymbolicLink(File(work, "r").toPath(), outside.toPath())
            val entry = FixtureEntry(
                "x", 0,
                FileEntry("r/x.idx", sha256(ByteArray(64000))),
                FileEntry("r/x.rgb", sha256(ByteArray(768))),
            )
            assertEquals(
                "r/x.idx is outside the work area",
                assertFailsWith<ResFormatException> {
                    loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
                }.message,
            )
        } finally {
            outside.deleteRecursively()
        }
    }

    @Test fun `a capture with one of its two files missing fails rather than reads as absent`() {
        val work = work()
        File(work, "r").mkdirs()
        File(work, "r/x.idx").writeBytes(ByteArray(64000))
        val entry = FixtureEntry("x", 0, FileEntry("r/x.idx", sha256(ByteArray(64000))), FileEntry("r/x.rgb", "0"))
        assertEquals(
            "r/x.rgb is missing",
            assertFailsWith<ResFormatException> {
                loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
            }.message,
        )
    }

    @Test fun `a capture with only the palette present is refused`() {
        val work = work()
        File(work, "r").mkdirs()
        File(work, "r/x.rgb").writeBytes(ByteArray(768))
        val entry = FixtureEntry("x", 0, FileEntry("r/x.idx", "0"), FileEntry("r/x.rgb", "0"))
        assertEquals(
            "r/x.idx is missing",
            assertFailsWith<ResFormatException> {
                loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
            }.message,
        )
    }

    @Test fun `a file of the wrong size is refused before it is read`() {
        val work = work()
        File(work, "r").mkdirs()
        File(work, "r/x.idx").writeBytes(ByteArray(64001))
        File(work, "r/x.rgb").writeBytes(ByteArray(768))
        val entry = FixtureEntry("x", 0, FileEntry("r/x.idx", "0"), FileEntry("r/x.rgb", "0"))
        assertEquals(
            "r/x.idx holds 64001 bytes, not 64000",
            assertFailsWith<ResFormatException> {
                loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
            }.message,
        )
    }

    @Test fun `a palette file of the wrong size is refused`() {
        val work = work()
        File(work, "r").mkdirs()
        File(work, "r/x.idx").writeBytes(ByteArray(64000))
        File(work, "r/x.rgb").writeBytes(ByteArray(767))
        val entry = FixtureEntry(
            "x", 0,
            FileEntry("r/x.idx", sha256(ByteArray(64000))),
            FileEntry("r/x.rgb", "0"),
        )
        val err = assertFailsWith<ResFormatException> {
            loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
        }
        assertEquals("r/x.rgb holds 767 bytes, not 768", err.message)
    }

    @Test fun `a fixture loads from the work area when its files are there`() {
        val first = manifest.fixtures.firstOrNull()
        assumeTrue(first != null && File(workArea(), first.frame.path).exists(), "no captured run here")
        val f = assertNotNull(loadFixture(first!!.name))
        assertEquals(320, f.frame.width)
        assertEquals(200, f.frame.height)
        assertEquals(256, f.palette.colours.size)
    }

    @Test fun `a fixture whose files are absent is null`() {
        val first = manifest.fixtures.firstOrNull()
        assumeTrue(first != null, "a degraded manifest names no screens")
        assertNull(loadFixture(first!!.name, manifest, work()))
    }

    @Test fun `an unknown fixture is null`() {
        assertNull(loadFixture("no such screen", manifest))
    }

    @Test fun `a raw file that does not match its checksum fails loudly`() {
        val work = work()
        val entry = FixtureEntry("x", 0, FileEntry("r/x.idx", sha256(ByteArray(64000))), FileEntry("r/x.rgb", sha256(ByteArray(768))))
        File(work, "r").mkdirs()
        File(work, "r/x.idx").writeBytes(ByteArray(64000) { 1 })
        File(work, "r/x.rgb").writeBytes(ByteArray(768))
        assertEquals(
            "r/x.idx is not the captured file: sha256 ${sha256(ByteArray(64000) { 1 })}",
            assertFailsWith<ResFormatException> {
                loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
            }.message,
        )
    }

    @Test fun `a palette channel past six bits fails loudly`() {
        val work = work()
        val pixels = ByteArray(64000)
        val rgb = ByteArray(768).also { it[1] = 64 }
        File(work, "r").mkdirs()
        File(work, "r/x.idx").writeBytes(pixels)
        File(work, "r/x.rgb").writeBytes(rgb)
        val entry = FixtureEntry("x", 0, FileEntry("r/x.idx", sha256(pixels)), FileEntry("r/x.rgb", sha256(rgb)))
        assertEquals(
            "r/x.rgb colour 0 is past 6 bits",
            assertFailsWith<ResFormatException> {
                loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
            }.message,
        )
    }

    @Test fun `a raw palette that does not match its checksum fails loudly`() {
        val work = work()
        val pixels = ByteArray(64000)
        File(work, "r").mkdirs()
        File(work, "r/x.idx").writeBytes(pixels)
        File(work, "r/x.rgb").writeBytes(ByteArray(768))
        val entry = FixtureEntry("x", 0, FileEntry("r/x.idx", sha256(pixels)), FileEntry("r/x.rgb", sha256(ByteArray(768) { 1 })))
        assertEquals(
            "r/x.rgb is not the captured file: sha256 ${sha256(ByteArray(768))}",
            assertFailsWith<ResFormatException> {
                loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work)
            }.message,
        )
    }

    @Test fun `a captured screen decodes index by index and colour by colour`() {
        val work = work()
        val pixels = ByteArray(64000) { (it % 7).toByte() }
        val rgb = ByteArray(768) { (it % 64).toByte() }
        File(work, "r").mkdirs()
        File(work, "r/x.idx").writeBytes(pixels)
        File(work, "r/x.rgb").writeBytes(rgb)
        val entry = FixtureEntry("x", 0, FileEntry("r/x.idx", sha256(pixels)), FileEntry("r/x.rgb", sha256(rgb)))
        val f = assertNotNull(loadFixture("x", FixtureManifest(FixtureSource.REFERENCE, listOf(entry)), work))
        assertEquals(pixels.toList(), f.frame.pixels.toList())
        assertEquals(0x000102, f.palette.colours[0])
        assertEquals(0x030405, f.palette.colours[1])
    }

    @Test fun `the committed fixtures hold no raw screens, saves or game files`() {
        assertTrue(committed.isDirectory, "${committed.path} is missing")
        val forbidden = setOf("idx", "rgb", "tmp", "res", "gff", "bin")
        val bad = committed.walkTopDown().filter { it.isFile && it.extension.lowercase() in forbidden }.toList()
        assertEquals(emptyList(), bad)
    }

    private fun work(): File = Files.createTempDirectory(temp.toPath(), "work").toFile()

    private fun sha256(b: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
