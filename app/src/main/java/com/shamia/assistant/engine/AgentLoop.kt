package com.shamia.assistant.engine

import com.shamia.assistant.model.AgentTrace
import com.shamia.assistant.model.AgentTraceStep
import com.shamia.assistant.model.NoteItem
import com.shamia.assistant.model.PendingAction
import org.json.JSONObject

data class AgentLoopResult(
    val trace: AgentTrace,
    val observations: List<String>,
    val proposedActions: List<PendingAction>
)

/**
 * Explicit Plan -> Act -> Observe -> Reflect agent loop.
 * Caps execution at [MAX_TOOL_CALLS_PER_TURN] (5) tool invocations per turn,
 * and allows a single structured reflection retry when a tool fails.
 */
object AgentLoop {

    const val MAX_TOOL_CALLS_PER_TURN = 5
    const val MAX_RETRIES_PER_TOOL = 1

    /**
     * Derives an explicit structured plan from the user prompt for deterministic local tool routing
     * and populates the collapsed "Show plan" UI trace.
     */
    fun planFromPrompt(prompt: String, webSearchEnabled: Boolean): Pair<List<String>, List<ToolCallRequest>> {
        val trimmed = prompt.trim()
        val lower = trimmed.lowercase()
        val plan = mutableListOf<String>()
        val calls = mutableListOf<ToolCallRequest>()

        // Math expression detection (e.g., "calculate 12 * 8", "what is (45 + 15) / 3")
        val calcMatch = Regex("(?:calculate|compute|solve|eval|what\\s+is)\\s+([0-9()+\\-*/^.\\s]+)", RegexOption.IGNORE_CASE)
            .find(trimmed)
        if (calcMatch != null) {
            val expr = calcMatch.groupValues[1].trim()
            if (expr.any { it in "+-*/^" }) {
                plan.add("Evaluate arithmetic expression using calculate tool")
                calls.add(ToolCallRequest("calculate", JSONObject().put("expression", expr).toString()))
            }
        }

        // Read notes request
        if (Regex("\\b(read|show|list)\\s+(?:my\\s+)?notes\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
            plan.add("Retrieve saved local notes via read_notes")
            calls.add(ToolCallRequest("read_notes", "{}"))
        }

        // Remember / note request
        val rememberMatch = Regex("^(?:remember(?:\\s+that)?|save\\s+note|note\\s*:)\\s+(.+)$", RegexOption.IGNORE_CASE)
            .find(trimmed)
        if (rememberMatch != null) {
            val noteText = rememberMatch.groupValues[1].trim()
            plan.add("Persist user note via create_note")
            calls.add(ToolCallRequest("create_note", JSONObject().put("content", noteText).toString()))
        }

        // Optional web search step
        if (webSearchEnabled && calls.isEmpty() && lower.length >= 6) {
            plan.add("Ground answer with Wikipedia/DuckDuckGo via web_search")
            calls.add(ToolCallRequest("web_search", JSONObject().put("query", trimmed.take(180)).toString()))
        }

        if (plan.isEmpty()) {
            plan.add("Process request with active local engine (no device tool required)")
        }

        return plan to calls.take(MAX_TOOL_CALLS_PER_TURN)
    }

    /**
     * Executes a sequence of tool calls with strict max-5-tool-calls cap and 1-retry reflection.
     */
    suspend fun executeLoop(
        planSteps: List<String>,
        initialCalls: List<ToolCallRequest>,
        notesProvider: () -> List<NoteItem>,
        onCreateNote: (String) -> Unit,
        webSearchEnabled: Boolean,
        retryRepairFn: ((failedRequest: ToolCallRequest, errorOutput: String) -> ToolCallRequest?)? = null,
        toolInvoker: suspend (ToolCallRequest) -> ToolCallResult = { req ->
            AgentToolRegistry.invokeTool(
                request = req,
                notesProvider = notesProvider,
                onCreateNote = onCreateNote,
                webSearchEnabled = webSearchEnabled
            )
        }
    ): AgentLoopResult {
        val traceSteps = mutableListOf<AgentTraceStep>()
        val observations = mutableListOf<String>()
        val actions = mutableListOf<PendingAction>()
        var stepIdx = 1
        var toolCallCount = 0

        planSteps.forEach { p ->
            traceSteps.add(AgentTraceStep(index = stepIdx++, phase = "PLAN", detail = p, succeeded = true))
        }

        for (req in initialCalls) {
            if (toolCallCount >= MAX_TOOL_CALLS_PER_TURN) {
                traceSteps.add(
                    AgentTraceStep(
                        index = stepIdx++,
                        phase = "REFLECT",
                        detail = "Reached max tool call limit ($MAX_TOOL_CALLS_PER_TURN per turn).",
                        succeeded = false
                    )
                )
                break
            }

            toolCallCount++
            traceSteps.add(
                AgentTraceStep(
                    index = stepIdx++,
                    phase = "ACT",
                    toolName = req.toolName,
                    detail = "Call ${req.toolName}(${req.argsJson.take(100)})",
                    succeeded = true
                )
            )

            var result = toolInvoker(req)
            traceSteps.add(
                AgentTraceStep(
                    index = stepIdx++,
                    phase = "OBSERVE",
                    toolName = req.toolName,
                    detail = result.output.take(180),
                    succeeded = result.succeeded
                )
            )

            // Single reflection retry on failure if budget allows and repair is provided
            if (!result.succeeded && toolCallCount < MAX_TOOL_CALLS_PER_TURN && retryRepairFn != null) {
                val repaired = retryRepairFn(req, result.output)
                if (repaired != null) {
                    traceSteps.add(
                        AgentTraceStep(
                            index = stepIdx++,
                            phase = "REFLECT",
                            toolName = req.toolName,
                            detail = "Retrying once after failure: ${result.output.take(100)}",
                            succeeded = true,
                            isRetry = true
                        )
                    )
                    toolCallCount++
                    result = toolInvoker(repaired)
                    traceSteps.add(
                        AgentTraceStep(
                            index = stepIdx++,
                            phase = "OBSERVE",
                            toolName = repaired.toolName,
                            detail = result.output.take(180),
                            succeeded = result.succeeded,
                            isRetry = true
                        )
                    )
                }
            }

            if (result.succeeded) {
                observations.add(result.output)
                result.proposedAction?.let { actions.add(it) }
            }
        }

        return AgentLoopResult(
            trace = AgentTrace(
                plan = planSteps,
                steps = traceSteps,
                totalToolCalls = toolCallCount
            ),
            observations = observations,
            proposedActions = actions
        )
    }
}
