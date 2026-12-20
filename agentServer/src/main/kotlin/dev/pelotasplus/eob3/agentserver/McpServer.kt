package dev.pelotasplus.eob3.agentserver

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

class McpServer(private val driver: GameDriver) {
    private val json = Json { ignoreUnknownKeys = true }

    fun handle(line: String): String? {
        if (line.isBlank()) return null
        val message = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull()
            ?: return response(JsonNull, error = rpcError(PARSE_ERROR, "not JSON"))

        val id = message["id"] ?: return null
        val method = (message["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when (method) {
            "initialize" -> {
                val params = message["params"] as? JsonObject
                val requested = (params?.get("protocolVersion") as? JsonPrimitive)
                    ?.takeIf { it.isString }?.content
                response(
                    id,
                    result = buildJsonObject {
                        put("protocolVersion", if (requested in SUPPORTED_PROTOCOLS) requested else PROTOCOL)
                        putJsonObject("capabilities") {
                            putJsonObject("tools") { put("listChanged", false) }
                        }
                        putJsonObject("serverInfo") {
                            put("name", "eob3-agent")
                            put("version", "0.1")
                        }
                        put("instructions", INSTRUCTIONS)
                    },
                )
            }
            "ping" -> response(id, result = JsonObject(emptyMap()))
            "tools/list" -> response(id, result = buildJsonObject { put("tools", TOOLS) })
            "tools/call" -> {
                val params = message["params"] as? JsonObject
                    ?: return response(id, error = rpcError(INVALID_PARAMS, "params must be an object"))
                val name = (params["name"] as? JsonPrimitive)?.content.orEmpty()
                val args = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
                response(id, result = callTool(name, args))
            }
            else -> response(id, error = rpcError(METHOD_NOT_FOUND, "no such method"))
        }
    }

    private fun callTool(name: String, args: JsonObject): JsonObject = try {
        when (name) {
            "start" -> textResult(formatState(driver.start()))
            "state" -> textResult(formatState(driver.state()))
            "screenshot" -> {
                val png = driver.screenshotPng()
                val b64 = Base64.getEncoder().encodeToString(png)
                buildJsonObject {
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "image")
                            put("data", b64)
                            put("mimeType", "image/png")
                        }
                    }
                }
            }
            "frame_hash" -> textResult(buildJsonObject { put("sha256", driver.frameHash()) }.toString())
            "move" -> {
                val x = args.requiredInt("x")
                val y = args.requiredInt("y")
                textResult(formatState(driver.move(x, y)))
            }
            "click" -> {
                val x = args.requiredInt("x")
                val y = args.requiredInt("y")
                val right = args.optionalString("button")?.equals("right", ignoreCase = true) == true
                textResult(formatState(driver.click(x, y, right)))
            }
            "key" -> textResult(formatState(driver.key(args.requiredString("key"))))
            "keys" -> textResult(formatState(driver.keys(args.stringList("keys"))))
            "tick" -> textResult(formatState(driver.tick(args.optionalInt("count", 2))))
            "save_list" -> {
                val titles = driver.saveTitles()
                val body = buildJsonObject {
                    putJsonArray("slots") {
                        titles.forEachIndexed { idx, title ->
                            addJsonObject {
                                put("slot", idx + 1)
                                put("title", title)
                            }
                        }
                    }
                }
                textResult(body.toString())
            }
            "party" -> textResult(formatParty(driver.party()).toString())
            "entities" -> {
                val radius = args.optionalInt("radius", 5)
                textResult(formatEntities(driver.entities(radius)).toString())
            }
            "look" -> {
                val radius = args.optionalInt("radius", 5)
                val st = driver.state()
                val members = driver.party()
                val nearby = driver.entities(radius)
                val body = buildJsonObject {
                    put("state", stateJson(st))
                    put("members", formatParty(members))
                    put("entities", formatEntities(nearby))
                }
                textResult(body.toString())
            }
            "step" -> textResult(formatState(driver.step(args.requiredString("direction"))))
            "walk_path" -> {
                val res = driver.walkPath(args.stringList("steps"))
                val body = buildJsonObject {
                    put("completed", res.completed)
                    put("blocked", res.blocked)
                    put("state", stateJson(res.state))
                }
                textResult(body.toString())
            }
            "inventory" -> {
                val inv = driver.inventory(args.optionalIntOrNull("slot"))
                val body = buildJsonArray {
                    for (pc in inv) {
                        addJsonObject {
                            put("slot", pc.slot)
                            put("name", pc.name)
                            putJsonArray("items") {
                                for (it in pc.items) {
                                    addJsonObject {
                                        put("invSlot", it.invSlot)
                                        put("itemIndex", it.itemIndex)
                                        put("className", it.className)
                                    }
                                }
                            }
                        }
                    }
                }
                textResult(body.toString())
            }
            "ascii_map" -> textResult(driver.asciiMap(args.optionalInt("radius", 6)))
            "audio_log" -> {
                val events = driver.audioLog(args.optionalBoolean("clear", false))
                val body = buildJsonArray {
                    for (ev in events) {
                        addJsonObject {
                            put("kind", ev.kind)
                            put("bytes", ev.bytes)
                            if (ev.sampleRate != null) put("sampleRate", ev.sampleRate)
                        }
                    }
                }
                textResult(body.toString())
            }
            "load_save" -> textResult(formatState(driver.loadSave(args.optionalInt("slot", 1))))
            "inspect_object" -> {
                val index = args.requiredInt("index")
                val obj = driver.inspectObject(index) ?: error("no live object at index $index")
                val body = buildJsonObject {
                    put("index", obj.index)
                    put("className", obj.className)
                    if (obj.name != null) put("name", obj.name)
                    putJsonObject("fields") {
                        for ((k, v) in obj.fields) put(k, v)
                    }
                }
                textResult(body.toString())
            }
            "cell_objects" -> {
                val x = args.requiredInt("x")
                val y = args.requiredInt("y")
                val chain = driver.cellObjects(x, y) ?: error("no dungeon square at ($x,$y)")
                val body = buildJsonArray {
                    for (o in chain) {
                        addJsonObject {
                            put("layer", o.layer)
                            put("index", o.index)
                            if (o.className != null) put("className", o.className)
                        }
                    }
                }
                textResult(body.toString())
            }
            "list_objects" -> {
                val list = driver.listObjects(args.optionalInt("from", 0), args.optionalInt("to", 63))
                val body = buildJsonArray {
                    for (o in list) {
                        addJsonObject {
                            put("index", o.index)
                            put("className", o.className)
                            if (o.name != null) put("name", o.name)
                        }
                    }
                }
                textResult(body.toString())
            }
            else -> errorResult("unknown tool: $name")
        }
    } catch (t: Throwable) {
        errorResult(t.message ?: t::class.simpleName ?: "error")
    }

    private fun JsonPrimitive.nonStringIntOrNull(): Int? = if (isString) null else intOrNull

    private fun JsonObject.requiredInt(name: String): Int =
        (this[name] as? JsonPrimitive)?.nonStringIntOrNull() ?: error("missing integer $name")

    private fun JsonObject.optionalInt(name: String, default: Int): Int =
        (this[name] as? JsonPrimitive)?.nonStringIntOrNull() ?: default

    private fun JsonObject.optionalIntOrNull(name: String): Int? =
        (this[name] as? JsonPrimitive)?.nonStringIntOrNull()

    private fun JsonObject.optionalBoolean(name: String, default: Boolean): Boolean =
        (this[name] as? JsonPrimitive)?.booleanOrNull ?: default

    private fun JsonObject.optionalString(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.requiredString(name: String): String =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("missing string $name")

    private fun JsonObject.stringList(name: String): List<String> {
        val array = this[name] as? JsonArray ?: error("missing string array $name")
        return array.map {
            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
                ?: error("$name must be strings")
        }
    }

    private fun formatState(s: DriverState): String = stateJson(s).toString()

    private fun stateJson(s: DriverState): JsonObject = buildJsonObject {
        put("status", s.status)
        if (s.detail != null) put("detail", s.detail)
        putJsonObject("pointer") {
            put("x", s.pointerX)
            put("y", s.pointerY)
            put("visible", s.pointerVisible)
        }
        put("screenVersion", s.screenVersion)
        s.party?.let { p ->
            putJsonObject("party") {
                put("level", p.level)
                put("x", p.x)
                put("y", p.y)
                put("facing", FACING_NAMES.getOrElse(p.facing) { p.facing.toString() })
            }
        }
    }

    private fun formatParty(members: List<PcInfo>) = buildJsonArray {
        for (m in members) {
            addJsonObject {
                put("index", m.index)
                put("slot", m.slot)
                put("name", m.name)
                put("hp", m.hp)
                put("maxHp", m.maxHp)
                put("food", m.food)
                put("status", m.status)
                put("arrows", m.arrows)
                put("inventoryCount", m.inventoryCount)
            }
        }
    }

    private fun formatEntities(entities: List<EntityInfo>) = buildJsonArray {
        for (e in entities) {
            addJsonObject {
                put("index", e.index)
                put("name", e.name)
                put("x", e.x)
                put("y", e.y)
                put("region", e.region)
                put("distance", e.distance)
            }
        }
    }

    private fun textResult(text: String) = buildJsonObject {
        putJsonArray("content") {
            addJsonObject {
                put("type", "text")
                put("text", text)
            }
        }
    }

    private fun errorResult(message: String) = buildJsonObject {
        put("isError", true)
        putJsonArray("content") {
            addJsonObject {
                put("type", "text")
                put("text", message)
            }
        }
    }

    private fun response(id: JsonElement, result: JsonElement? = null, error: JsonObject? = null): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            if (error != null) put("error", error) else put("result", result ?: JsonNull)
        }.toString()

    private fun rpcError(code: Int, message: String) = buildJsonObject {
        put("code", code)
        put("message", message)
    }

    companion object {
        private const val PROTOCOL = "2024-11-05"
        private val SUPPORTED_PROTOCOLS = setOf(PROTOCOL)
        private const val PARSE_ERROR = -32700
        private const val INVALID_PARAMS = -32602
        private const val METHOD_NOT_FOUND = -32601
        private val FACING_NAMES = listOf("N", "E", "S", "W")

        private const val INSTRUCTIONS =
            "Control Eye of the Beholder III headlessly. Call `start` first to boot to the title screen, " +
                "`screenshot` to inspect the 320x200 VGA screen, `state` to read live party coordinates/level/facing, " +
                "and `click`, `move`, `key`, `tick` to play."

        private data class Prop(val type: String, val description: String, val itemType: String? = null)

        private fun tool(
            name: String,
            description: String,
            required: List<String> = emptyList(),
            props: Map<String, Prop> = emptyMap(),
        ) = buildJsonObject {
            put("name", name)
            put("description", description)
            putJsonObject("inputSchema") {
                put("type", "object")
                putJsonObject("properties") {
                    for ((k, v) in props) {
                        putJsonObject(k) {
                            put("type", v.type)
                            put("description", v.description)
                            v.itemType?.let { putJsonObject("items") { put("type", it) } }
                        }
                    }
                }
                if (required.isNotEmpty()) {
                    putJsonArray("required") { required.forEach { add(it) } }
                }
            }
        }

        val TOOLS = buildJsonArray {
            add(tool("start", "Boot (or reset) EYE.RES to the title screen."))
            add(tool("state", "Read current status, pointer, screen version, and party level/x/y/facing."))
            add(tool("screenshot", "Return the current 320x200 VGA screen as a PNG image."))
            add(tool("frame_hash", "Return the SHA-256 hex digest of the current composited 320x200 frame PNG."))
            add(
                tool(
                    "move",
                    "Move the mouse pointer to game coordinates (0..319, 0..199).",
                    required = listOf("x", "y"),
                    props = mapOf("x" to Prop("integer", "X (0..319)"), "y" to Prop("integer", "Y (0..199)")),
                ),
            )
            add(
                tool(
                    "click",
                    "Click at game coordinates (0..319, 0..199).",
                    required = listOf("x", "y"),
                    props = mapOf(
                        "x" to Prop("integer", "X (0..319)"),
                        "y" to Prop("integer", "Y (0..199)"),
                        "button" to Prop("string", "left (default) or right"),
                    ),
                ),
            )
            add(
                tool(
                    "key",
                    "Press a key (Up, Down, Left, Right, Enter, Escape, Space, Tab, Backspace, F1-F10, or ASCII char).",
                    required = listOf("key"),
                    props = mapOf("key" to Prop("string", "Key name or character")),
                ),
            )
            add(
                tool(
                    "keys",
                    "Press a sequence of keys in order (returns the final state).",
                    required = listOf("keys"),
                    props = mapOf("keys" to Prop("array", "Array of key names or single ASCII characters", itemType = "string")),
                ),
            )
            add(
                tool(
                    "tick",
                    "Advance timer ticks (each count = 1/30 s game tick).",
                    props = mapOf("count" to Prop("integer", "Number of ticks (1..120, default 2)")),
                ),
            )
            add(tool("save_list", "List the 12 savegame slot titles from SAVEGAME.DIR."))
            add(tool("party", "Inspect all live party members (name, HP/max HP, food, status, arrows, inventory count)."))
            add(
                tool(
                    "entities",
                    "List level entities (monsters, doors, switches, items) within radius squares of the party.",
                    props = mapOf("radius" to Prop("integer", "Chebyshev radius (default 5)")),
                ),
            )
            add(
                tool(
                    "look",
                    "Combined state, party roster, and nearby entities in one call.",
                    props = mapOf("radius" to Prop("integer", "Chebyshev radius (default 5)")),
                ),
            )
            add(
                tool(
                    "step",
                    "Move or turn the party in the dungeon.",
                    required = listOf("direction"),
                    props = mapOf("direction" to Prop("string", "forward, back, left, right, turn_left, or turn_right")),
                ),
            )
            add(
                tool(
                    "walk_path",
                    "Execute a sequence of dungeon movement/turn steps, stopping early if blocked.",
                    required = listOf("steps"),
                    props = mapOf("steps" to Prop("array", "Array of direction strings: forward, back, left, right, turn_left, turn_right", itemType = "string")),
                ),
            )
            add(
                tool(
                    "inventory",
                    "Inspect equipped and backpack items for a party member (or all active PCs).",
                    props = mapOf("slot" to Prop("integer", "Optional PC slot 0..5")),
                ),
            )
            add(
                tool(
                    "ascii_map",
                    "Render an ASCII top-down map around the party showing walls (#), doors (D), facing, and nearby entities.",
                    props = mapOf("radius" to Prop("integer", "Chebyshev radius 1..31 (default 6); 31 shows the whole level")),
                ),
            )
            add(
                tool(
                    "audio_log",
                    "Return recent sound effect and music events triggered by the game.",
                    props = mapOf("clear" to Prop("boolean", "Clear the log after reading (default false)")),
                ),
            )
            add(
                tool(
                    "load_save",
                    "From the title screen, open Continue the Quest and load save slot 1..12 (default 1 = Quick Start Party).",
                    props = mapOf("slot" to Prop("integer", "Save slot 1..12 (default 1)")),
                ),
            )
            add(
                tool(
                    "inspect_object",
                    "Inspect all exported fields of any live VM object by index (PC, monster, item, door, kernel).",
                    required = listOf("index"),
                    props = mapOf("index" to Prop("integer", "VM object index (0..2047)")),
                ),
            )
            add(
                tool(
                    "list_objects",
                    "List live VM objects in an index range (default 0..63; level entities are 1000..1999, programs 2000..2047).",
                    props = mapOf(
                        "from" to Prop("integer", "Start object index (default 0)"),
                        "to" to Prop("integer", "End object index inclusive (default 63)"),
                    ),
                ),
            )
            add(
                tool(
                    "cell_objects",
                    "List the objects the dungeon chains on a square in each of its three lvlobj layers (head, then each object's next); an empty slot has no className.",
                    required = listOf("x", "y"),
                    props = mapOf(
                        "x" to Prop("integer", "Square x (0..31)"),
                        "y" to Prop("integer", "Square y (0..31)"),
                    ),
                ),
            )
        }
    }
}
