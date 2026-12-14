package dev.pelotasplus.eob3.probe

import dev.pelotasplus.eob3.engine.res.ResFile
import dev.pelotasplus.eob3.engine.save.SaveStore
import java.io.File

/** The owner's copy of the game, read in place; tests skip when it is not there. */
object GameData {
    val eyeRes = File("../EOB3/EYE.RES")
    val saveDir = File("../EOB3/SAVEGAME")

    val res: ResFile? by lazy { if (eyeRes.exists()) ResFile(eyeRes.readBytes()) else null }

    fun saveStore(): SaveStore {
        val files = saveDir.listFiles()?.filter { it.isFile }?.associate { it.name to it.readBytes() }.orEmpty()
        return SaveStore(files)
    }
}
