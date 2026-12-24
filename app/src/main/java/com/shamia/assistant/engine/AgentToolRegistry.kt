package com.shamia.assistant.engine

import com.shamia.assistant.model.DeviceActionType
import com.shamia.assistant.model.NoteItem
import com.shamia.assistant.model.PendingAction
import com.shamia.assistant.model.PermissionCapability
import org.json.JSONObject
import kotlin.math.pow

data class ToolSchemaField(
    val name: String,
    val type: String, // "string", "integer", "boolean"
    val required: Boolean = true,
    val description: String = ""
)

data class AgentToolDefinition(
    val name: String,
    val description: String,
    val fields: List<ToolSchemaField>,
    val capability: PermissionCapability? = null
)

data class ToolCallRequest(
    val toolName: String,
    val argsJson: String
)

data class ToolCallResult(
    val toolName: String,
    val succeeded: Boolean,
    val output: String,
    val proposedAction: PendingAction? = null
)

/**
 * Typed, JSON-schema-validated tool registry for the S.H.A.M.I.A. agent loop.
 * Rejects malformed JSON or missing/out-of-range fields rather than guessing from free text.
 */
object AgentToolRegistry {

    private val allowlistedApps: Map<String, Pair<String, String>> = mapOf(
        "spotify" to ("Spotify" to "https://open.spotify.com"),
        "maps" to ("Google Maps" to "https://maps.google.com"),
        "calendar" to ("Google Calendar" to "https://calendar.google.com"),
        "gmail" to ("Gmail" to "https://mail.google.com"),
        "youtube" to ("YouTube" to "https://www.youtube.com"),
        "wikipedia" to ("Wikipedia" to "https://en.wikipedia.org")
    )

    val TOOLS: List<AgentToolDefinition> = listOf(
        AgentToolDefinition(
            name = "open_dialer",
            description = "Open the phone dialer with a validated phone number.",
            fields = listOf(ToolSchemaField("phone", "string", true, "3 to 15 phone digits")),
            capability = PermissionCapability.DIAL_CONTACT
        ),
        AgentToolDefinition(
            name = "toggle_flashlight",
            description = "Turn device flashlight LED (or screen torch fallback) on or off.",
            fields = listOf(ToolSchemaField("enabled", "boolean", true, "true = on, false = off")),
            capability = PermissionCapability.DEVICE_CONTROL
        ),
        AgentToolDefinition(
            name = "set_alarm",
            description = "Set a countdown focus timer/alarm in minutes.",
            fields = listOf(
                ToolSchemaField("minutes", "integer", true, "Duration from 1 to 1440 minutes"),
                ToolSchemaField("label", "string", false, "Optional timer label")
            ),
            capability = PermissionCapability.SET_ALARM
        ),
        AgentToolDefinition(
            name = "create_note",
            description = "Save a short note into local memory storage.",
            fields = listOf(ToolSchemaField("content", "string", true, "Note text (1-1000 chars)")),
            capability = PermissionCapability.MANAGE_MEMORY
        ),
        AgentToolDefinition(
            name = "read_notes",
            description = "Read saved local notes.",
            fields = emptyList(),
            capability = PermissionCapability.MANAGE_MEMORY
        ),
        AgentToolDefinition(
            name = "web_search",
            description = "Search Wikipedia/DuckDuckGo when web search is enabled.",
            fields = listOf(ToolSchemaField("query", "string", true, "Search query (2-200 chars)"))
        ),
        AgentToolDefinition(
            name = "calculate",
            description = "Evaluate a basic arithmetic expression (+, -, *, /, ^, parentheses).",
            fields = listOf(ToolSchemaField("expression", "string", true, "Numeric math expression"))
        ),
        AgentToolDefinition(
            name = "open_app",
            description = "Open an allowlisted external app URL.",
            fields = listOf(ToolSchemaField("target", "string", true, "One of: ${allowlistedApps.keys.joinToString(", ")}")),
            capability = PermissionCapability.OPEN_APP
        )
    )

    fun findTool(name: String): AgentToolDefinition? = TOOLS.firstOrNull { it.name == name }

    /**
     * Validates raw JSON args against the tool schema. Returns parsed JSONObject or error message.
     */
    fun validateArgs(tool: AgentToolDefinition, argsJson: String): Result<JSONObject> {
        val obj = runCatching {
            JSONObject(argsJson.ifBlank { "{}" })
        }.getOrElse {
            return Result.failure(IllegalArgumentException("Invalid JSON arguments for tool '${tool.name}': ${it.message}"))
        }

        for (field in tool.fields) {
            if (field.required && (!obj.has(field.name) || obj.isNull(field.name))) {
                return Result.failure(IllegalArgumentException("Missing required field '${field.name}' for tool '${tool.name}'."))
            }
            if (!obj.has(field.name) || obj.isNull(field.name)) continue
            val raw = obj.get(field.name)
            val ok = when (field.type) {
                "string" -> raw is String && raw.isNotBlank()
                "integer" -> raw is Int || raw is Long || (raw is Double && raw % 1.0 == 0.0)
                "boolean" -> raw is Boolean
                else -> false
            }
            if (!ok) {
                return Result.failure(
                    IllegalArgumentException("Field '${field.name}' for tool '${tool.name}' must be ${field.type}.")
                )
            }
        }
        return Result.success(obj)
    }

    /**
     * Safe recursive-descent arithmetic evaluator (+, -, *, /, ^, parentheses). Zero eval/scripting.
     */
    fun evaluateArithmetic(rawExpr: String): Double? {
        val expr = rawExpr.replace(" ", "").replace("×", "*").replace("÷", "/")
        if (expr.isEmpty() || !expr.all { it.isDigit() || it in "+-*/.^()" }) return null

        var pos = 0
        fun peek(): Char? = if (pos < expr.length) expr[pos] else null
        fun consume(): Char = expr[pos++]

        lateinit var parseExpr: () -> Double
        lateinit var parseTerm: () -> Double
        lateinit var parsePower: () -> Double
        lateinit var parseFactor: () -> Double

        parseFactor = {
            val ch = peek() ?: throw IllegalArgumentException("Unexpected end of expression")
            when {
                ch == '+' -> { consume(); parseFactor() }
                ch == '-' -> { consume(); -parseFactor() }
                ch == '(' -> {
                    consume()
                    val v = parseExpr()
                    if (peek() != ')') throw IllegalArgumentException("Unmatched parenthesis")
                    consume()
                    v
                }
                ch.isDigit() || ch == '.' -> {
                    val start = pos
                    while (peek()?.let { it.isDigit() || it == '.' } == true) consume()
                    expr.substring(start, pos).toDouble()
                }
                else -> throw IllegalArgumentException("Unexpected token '$ch'")
            }
        }

        parsePower = {
            val base = parseFactor()
            if (peek() == '^') {
                consume()
                val exp = parsePower()
                base.pow(exp)
            } else base
        }

        parseTerm = {
            var left = parsePower()
            while (peek() == '*' || peek() == '/') {
                val op = consume()
                val right = parsePower()
                if (op == '/' && right == 0.0) throw ArithmeticException("Division by zero")
                left = if (op == '*') left * right else left / right
            }
            left
        }

        parseExpr = {
            var left = parseTerm()
            while (peek() == '+' || peek() == '-') {
                val op = consume()
                val right = parseTerm()
                left = if (op == '+') left + right else left - right
            }
            left
        }

        return runCatching {
            val result = parseExpr()
            if (pos != expr.length || result.isNaN() || result.isInfinite()) null else result
        }.getOrNull()
    }

    suspend fun invokeTool(
        request: ToolCallRequest,
        notesProvider: () -> List<NoteItem>,
        onCreateNote: (String) -> Unit,
        webSearchEnabled: Boolean,
        webSearchFn: suspend (String) -> Pair<String, List<com.shamia.assistant.model.GroundingLink>> = WebSearchClient::searchGoogleAndOpenWeb
    ): ToolCallResult {
        val tool = findTool(request.toolName)
            ?: return ToolCallResult(request.toolName, false, "Unknown tool '${request.toolName}'.")

        val args = validateArgs(tool, request.argsJson).getOrElse { err ->
            return ToolCallResult(tool.name, false, err.message ?: "Schema validation failed.")
        }

        return when (tool.name) {
            "open_dialer" -> {
                val phone = IntentEngine.validatePhoneNumber(args.getString("phone"))
                    ?: return ToolCallResult(tool.name, false, "Invalid phone number: must be 3-15 digits.")
                val action = PendingAction(
                    id = IntentEngine.nextActionId("tool-dial"),
                    type = DeviceActionType.DIAL_CONTACT,
                    capability = PermissionCapability.DIAL_CONTACT,
                    title = "Dial $phone",
                    detail = "Open Android Phone Dialer for $phone.",
                    targetValue = phone
                )
                ToolCallResult(tool.name, true, "Prepared dialer action for $phone.", proposedAction = action)
            }

            "toggle_flashlight" -> {
                val enabled = args.getBoolean("enabled")
                val action = PendingAction(
                    id = IntentEngine.nextActionId("tool-torch"),
                    type = DeviceActionType.TOGGLE_FLASHLIGHT,
                    capability = PermissionCapability.DEVICE_CONTROL,
                    title = if (enabled) "Turn Flashlight ON" else "Turn Flashlight OFF",
                    detail = "Toggle rear LED torch (or screen torch fallback).",
                    toggleState = enabled
                )
                ToolCallResult(tool.name, true, "Prepared flashlight ${if (enabled) "ON" else "OFF"}.", proposedAction = action)
            }

            "set_alarm" -> {
                val minsLong = when (val raw = args.get("minutes")) {
                    is Long -> raw
                    is Int -> raw.toLong()
                    is Double -> if (raw % 1.0 == 0.0 && raw >= 1.0 && raw <= 1440.0) raw.toLong() else -1L
                    else -> -1L
                }
                if (minsLong !in 1L..1440L) {
                    return ToolCallResult(tool.name, false, "Alarm minutes must be between 1 and 1440.")
                }
                val mins = minsLong.toInt()
                val label = args.optString("label", "S.H.A.M.I.A. Timer").ifBlank { "S.H.A.M.I.A. Timer" }
                val action = PendingAction(
                    id = IntentEngine.nextActionId("tool-alarm"),
                    type = DeviceActionType.SET_ALARM,
                    capability = PermissionCapability.SET_ALARM,
                    title = "Set $label",
                    detail = "Countdown timer for $mins minute(s).",
                    targetValue = "$mins min",
                    numericValue = mins,
                    durationMillis = mins * 60_000L
                )
                ToolCallResult(tool.name, true, "Prepared alarm '$label' for $mins min.", proposedAction = action)
            }

            "create_note" -> {
                val content = args.getString("content").trim()
                if (content.length > 1000) {
                    return ToolCallResult(tool.name, false, "Note exceeds 1000 character limit.")
                }
                onCreateNote(content)
                ToolCallResult(tool.name, true, "Saved note: \"$content\".")
            }

            "read_notes" -> {
                val notes = notesProvider()
                val text = if (notes.isEmpty()) "No notes saved locally."
                else notes.take(10).mapIndexed { i, n -> "${i + 1}. ${n.content}" }.joinToString("\n")
                ToolCallResult(tool.name, true, text)
            }

            "web_search" -> {
                if (!webSearchEnabled) {
                    return ToolCallResult(tool.name, false, "Web search is disabled (offline mode is active).")
                }
                val query = args.getString("query").trim()
                if (query.length < 2 || query.length > 200) {
                    return ToolCallResult(tool.name, false, "Query must be between 2 and 200 characters.")
                }
                val (summary, links) = webSearchFn(query)
                if (summary.isBlank()) {
                    ToolCallResult(tool.name, false, "No relevant search results found for '$query'.")
                } else {
                    ToolCallResult(tool.name, true, "$summary\nSources: ${links.size}")
                }
            }

            "calculate" -> {
                val expr = args.getString("expression").trim()
                val value = evaluateArithmetic(expr)
                    ?: return ToolCallResult(tool.name, false, "Could not safely evaluate expression '$expr'.")
                val formatted = if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e15) {
                    value.toLong().toString()
                } else {
                    "%.6f".format(java.util.Locale.US, value).trimEnd('0').trimEnd('.')
                }
                ToolCallResult(tool.name, true, "$expr = $formatted")
            }

            "open_app" -> {
                val key = args.getString("target").trim().lowercase()
                val dest = allowlistedApps[key]
                    ?: return ToolCallResult(
                        tool.name,
                        false,
                        "App '$key' is not allowlisted. Allowed: ${allowlistedApps.keys.joinToString(", ")}."
                    )
                val action = PendingAction(
                    id = IntentEngine.nextActionId("tool-app"),
                    type = DeviceActionType.OPEN_APP,
                    capability = PermissionCapability.OPEN_APP,
                    title = "Open ${dest.first}",
                    detail = "Launch ${dest.second} in your browser or app.",
                    targetValue = dest.second
                )
                ToolCallResult(tool.name, true, "Prepared launch action for ${dest.first}.", proposedAction = action)
            }

            else -> ToolCallResult(tool.name, false, "Tool '${tool.name}' not implemented.")
        }
    }
}
