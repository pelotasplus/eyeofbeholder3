package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.*
import dev.pelotasplus.eob3.engine.vm.Program
import dev.pelotasplus.eob3.engine.vm.ResourceId
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.system.exitProcess

@Serializable
private class CensusReport(
    val objectCount: Int,
    val distinctCalls: Int,
    val callCounts: Map<String, Int>,
    val objects: List<ObjectInfo>,
)

private val prettyJson = Json { prettyPrint = true }

fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "census" -> writeCensus(args.drop(1))
        "render" -> render(args.drop(1))
        "natives" -> writeNatives(args.drop(1))
        "exports" -> printExports(args.drop(1))
        else -> usage()
    }
}

fun classExports(res: ResFile, className: String): List<Pair<String, String>> {
    val names = res.nameToId()
    val codeId = names[className]
        ?: throw IllegalArgumentException("no class named \"$className\"")
    val program = Program(ResourceId(codeId), res.bytesOf(codeId))
    return res.table(program.exports.value)
}

private fun printExports(args: List<String>) {
    if (args.size != 2) usage()
    val res = ResFile(File(args[0]).readBytes())
    for ((k, v) in classExports(res, args[1])) {
        println("$k = $v")
    }
}

private fun writeNatives(args: List<String>) {
    if (args.size != 2) usage()
    val table = nativeTable(ResFile(File(args[0]).readBytes()))
    val out = File(args[1])
    out.absoluteFile.parentFile.mkdirs()
    out.writeText(prettyJson.encodeToString(table.mapKeys { it.key.toString() }))
    println("${table.size} natives → ${out.path}")
}

private fun writeCensus(args: List<String>) {
    if (args.size != 2) usage()
    val res = ResFile(File(args[0]).readBytes())
    val objects = census(res)
    val counts = callCounts(objects)
    val report = CensusReport(objects.size, counts.size, counts, objects)
    val out = File(args[1])
    out.absoluteFile.parentFile.mkdirs()
    out.writeText(prettyJson.encodeToString(report))
    println("${objects.size} objects, ${counts.size} distinct runtime calls → ${out.path}")
}

/** Writes every frame of a bitmap resource as a PNG, coloured by a palette resource. */
private fun render(args: List<String>) {
    if (args.size != 4) usage()
    val res = ResFile(File(args[0]).readBytes())
    val frames = decodeFrames(res.bytesOf(args[1].toInt()))
    val palette = decodePalette(res.bytesOf(args[2].toInt()))
    val rgb = palette.colours.map { c ->
        (expandVga6Bit(c shr 16 and 0xFF) shl 16) or (expandVga6Bit(c shr 8 and 0xFF) shl 8) or expandVga6Bit(c and 0xFF)
    }
    val dir = File(args[3]).also { it.mkdirs() }
    frames.forEachIndexed { i, f ->
        val image = BufferedImage(f.width, f.height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until f.height) for (x in 0 until f.width) {
            image.setRGB(x, y, rgb[f.pixels[y * f.width + x].toInt() and 0xFF])
        }
        val file = File(dir, "res${args[1]}-$i.png")
        ImageIO.write(image, "png", file)
        println("${f.width}x${f.height} → ${file.path}")
    }
}

private fun usage(): Nothing {
    System.err.println(
        """
        usage:
          census <EYE.RES> <out.json>
          render <EYE.RES> <bitmap id> <palette id> <out dir>
          natives <EYE.RES> <out.json>
          exports <EYE.RES> <className>
        """.trimIndent(),
    )
    exitProcess(2)
}
