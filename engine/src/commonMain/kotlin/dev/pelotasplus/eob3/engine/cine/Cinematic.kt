package dev.pelotasplus.eob3.engine.cine

import kotlin.jvm.JvmInline

/** A cinematic the game hands over to, by its number on the `cine.exe` command line. */
@JvmInline
value class Cinematic(val number: Int) {
    val fileName: String? get() = FILES.getOrNull(number - 1)

    /** The `ACF ` scripts to run, in order; not always by their numbers. */
    val scripts: List<Int> get() = SCRIPTS.getOrNull(number - 1).orEmpty()

    companion object {
        private const val PROGRAM = "cine.exe"
        private val FILES = listOf("INTRO.GFF", "LICH.GFF", "DARK.GFF", "FINALE.GFF")
        private val SCRIPTS = listOf(listOf(1, 2, 3, 4, 5, 7, 6), listOf(1, 2), listOf(1, 2, 3), listOf(1, 2, 3, 4))

        /** [command] is `launch`'s: directory, program, two arguments. */
        fun launchedBy(command: List<String>): Cinematic? {
            if (!command.getOrNull(1).orEmpty().equals(PROGRAM, ignoreCase = true)) return null
            return command.getOrNull(2)?.trim()?.toIntOrNull()?.let(::Cinematic)
        }
    }
}
