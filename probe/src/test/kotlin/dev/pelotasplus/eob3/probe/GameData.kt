package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.ResFile
import java.io.File

/** The owner's copy of the game, read in place; tests skip when it is not there. */
object GameData {
    val eyeRes = File("../EOB3/EYE.RES")

    val res: ResFile? by lazy { if (eyeRes.exists()) ResFile(eyeRes.readBytes()) else null }
}
