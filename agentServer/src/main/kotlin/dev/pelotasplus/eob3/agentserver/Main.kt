package dev.pelotasplus.eob3.agentserver

import java.io.File

fun main(args: Array<String>) {
    val gameDir = File(
        args.firstOrNull()
            ?: System.getenv("EOB3_GAME")
            ?: "../EOB3",
    )
    val saveOverlay = saveOverlayDir(args.toList(), System.getenv())
    GameDriver(gameDir, saveOverlay).use { driver ->
        val server = McpServer(driver)
        while (true) {
            val line = readlnOrNull() ?: break
            val reply = server.handle(line) ?: continue
            synchronized(System.out) {
                println(reply)
                System.out.flush()
            }
        }
    }
}
