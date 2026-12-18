package dev.pelotasplus.eob3.agentserver

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class McpServerRunningTest {
    @Test fun `mcp look combines synthetic state party and entities`() {
        withPartyGame(running = true) { driver ->
            driver.start()
            val server = McpServer(driver)
            val json = Json { ignoreUnknownKeys = true }
            val reply = json.parseToJsonElement(
                server.handle(
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"look","arguments":{"radius":6}}}""",
                )!!,
            ).jsonObject["result"]!!.jsonObject
            val text = reply["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val body = json.parseToJsonElement(text).jsonObject
            assertEquals("running", body["state"]!!.jsonObject["status"]!!.jsonPrimitive.content)
            val party = body["state"]!!.jsonObject["party"]!!.jsonObject
            assertEquals(0, party["x"]!!.jsonPrimitive.int)
            assertEquals(0, party["y"]!!.jsonPrimitive.int)
            assertEquals(emptyList(), body["members"]!!.jsonArray)
            assertEquals(
                listOf(1001, 1002),
                body["entities"]!!.jsonArray.map { it.jsonObject["index"]!!.jsonPrimitive.int },
            )
        }
    }
}
