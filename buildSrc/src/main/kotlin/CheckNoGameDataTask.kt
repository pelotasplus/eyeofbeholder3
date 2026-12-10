import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File

/**
 * Fails when git tracks anything that is game data, a working run's output, or simply too big to be
 * source. `.gitignore` keeps these out by habit; a `git add -f` gets past it, this does not.
 */
@DisableCachingByDefault(because = "reads the git index, which Gradle cannot fingerprint")
abstract class CheckNoGameDataTask : DefaultTask() {

    @get:Internal
    abstract val repoRoot: DirectoryProperty

    init {
        group = "verification"
        description = "Fails if game data or run output is tracked by git."
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun check() {
        val root = repoRoot.get().asFile
        val offending = trackedFiles(root).mapNotNull { path ->
            val reason = reasonToRefuse(path, File(root, path))
            reason?.let { "$path ($it)" }
        }
        if (offending.isNotEmpty()) {
            throw GradleException(
                "Tracked files that must not be in this public repository:\n" +
                    offending.joinToString("\n") { "  $it" },
            )
        }
    }

    private fun trackedFiles(root: File): List<String> {
        val process = ProcessBuilder("git", "ls-files", "-z")
            .directory(root)
            .redirectErrorStream(false)
            .start()
        val out = process.inputStream.readBytes().toString(Charsets.UTF_8)
        val err = process.errorStream.readBytes().toString(Charsets.UTF_8)
        if (process.waitFor() != 0) throw GradleException("git ls-files failed: $err")
        return out.split('\u0000').filter { it.isNotEmpty() }
    }

    // Compared lowercased: the game's names are upper case, a copy made on macOS may not be, and
    // the file system there does not care which.
    private fun reasonToRefuse(path: String, file: File): String? {
        val lowerPath = path.lowercase()
        val segments = lowerPath.split('/')
        val directories = segments.dropLast(1)
        val name = segments.last()

        FORBIDDEN_DIRECTORIES.firstOrNull { it in directories }?.let { return "inside $it/" }
        FORBIDDEN_PATHS.firstOrNull { "/$lowerPath".contains("/$it") }?.let { return "staged game assets" }
        FORBIDDEN_EXTENSIONS.firstOrNull { name.endsWith(it) }?.let { return "$it file" }
        if (name.startsWith("spice86dump")) return "emulator dump"
        if (name.startsWith("cpu") && name.endsWith(".log")) return "CPU log"
        if (name in FORBIDDEN_NAMES) return "local file"
        if (file.isFile && file.length() > MAX_TRACKED_BYTES) return "${file.length()} bytes, over the 2 MB limit"
        return null
    }

    private companion object {
        const val MAX_TRACKED_BYTES = 2L * 1024 * 1024
        val FORBIDDEN_DIRECTORIES = listOf(".spice86", "captures", "savegame", ".gradle", "build")
        val FORBIDDEN_PATHS = listOf("composeresources/files/", "files/eob3/")

        // .idx and .rgb are raw captured frames and palettes
        val FORBIDDEN_EXTENSIONS = listOf(
            ".tmp", ".bin", ".res", ".gff", ".snd", ".xmi", ".jsonl", ".idx", ".rgb",
        )
        val FORBIDDEN_NAMES = setOf("local.properties", ".ds_store")
    }
}
