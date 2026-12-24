package com.shamia.assistant

import com.shamia.assistant.engine.AgentLoop
import com.shamia.assistant.engine.AgentToolRegistry
import com.shamia.assistant.engine.ToolCallRequest
import com.shamia.assistant.engine.ToolCallResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentLoopAndRegistryTest {

    @Test
    fun validatesToolJsonSchemaAndAllowlist() = runTest {
        val badJson = AgentToolRegistry.invokeTool(
            request = ToolCallRequest("set_alarm", "{not-json"),
            notesProvider = { emptyList() },
            onCreateNote = {},
            webSearchEnabled = false
        )
        assertFalse(badJson.succeeded)

        val missingField = AgentToolRegistry.invokeTool(
            request = ToolCallRequest("open_dialer", "{}"),
            notesProvider = { emptyList() },
            onCreateNote = {},
            webSearchEnabled = false
        )
        assertFalse(missingField.succeeded)

        val disallowedApp = AgentToolRegistry.invokeTool(
            request = ToolCallRequest("open_app", "{\"target\":\"evil_app\"}"),
            notesProvider = { emptyList() },
            onCreateNote = {},
            webSearchEnabled = false
        )
        assertFalse(disallowedApp.succeeded)
    }

    @Test
    fun evaluatesArithmeticSafelyWithoutCodeExecution() {
        assertEquals(20.0, AgentToolRegistry.evaluateArithmetic("(2 + 3) * 4")!!, 0.0001)
        assertEquals(8.0, AgentToolRegistry.evaluateArithmetic("2 ^ 3")!!, 0.0001)
        assertNull(AgentToolRegistry.evaluateArithmetic("1/0"))
        assertNull(AgentToolRegistry.evaluateArithmetic("Runtime.exec('id')"))
    }

    @Test
    fun capsToolCallsAtFivePerTurnAndPerformsSingleRetryReflection() = runTest {
        val sevenCalls = (1..7).map { ToolCallRequest("calculate", "{\"expression\":\"$it+$it\"}") }
        val capResult = AgentLoop.executeLoop(
            planSteps = listOf("Run batch calculations"),
            initialCalls = sevenCalls,
            notesProvider = { emptyList() },
            onCreateNote = {},
            webSearchEnabled = false
        )
        assertEquals(AgentLoop.MAX_TOOL_CALLS_PER_TURN, capResult.trace.totalToolCalls)
        assertTrue(capResult.trace.steps.any { it.phase == "REFLECT" && !it.succeeded })

        var attempts = 0
        val retryResult = AgentLoop.executeLoop(
            planSteps = listOf("Test single retry"),
            initialCalls = listOf(ToolCallRequest("calculate", "{\"expression\":\"bad\"}")),
            notesProvider = { emptyList() },
            onCreateNote = {},
            webSearchEnabled = false,
            retryRepairFn = { _, _ -> ToolCallRequest("calculate", "{\"expression\":\"6*7\"}") },
            toolInvoker = { req ->
                attempts++
                if (attempts == 1) ToolCallResult(req.toolName, false, "syntax error")
                else ToolCallResult(req.toolName, true, "6*7 = 42")
            }
        )
        assertEquals(2, attempts)
        assertEquals(listOf("6*7 = 42"), retryResult.observations)
        assertTrue(retryResult.trace.steps.any { it.phase == "REFLECT" && it.isRetry })
    }

    @Test
    fun rejectsOverflowingAlarmMinutes() = runTest {
        val overflow = AgentToolRegistry.invokeTool(
            request = ToolCallRequest("set_alarm", "{\"minutes\":4294967297}"),
            notesProvider = { emptyList() },
            onCreateNote = {},
            webSearchEnabled = false
        )
        assertFalse(overflow.succeeded)
    }

    @Test
    fun parsesTimerWithoutInOrForAndSeparatesRememberRouting() {
        val parsed = com.shamia.assistant.engine.IntentEngine.parseAlarmRequest("set a 10 minute timer", 1_000_000L)
        assertEquals(10, parsed.minutesFromNow)
        assertEquals(600_000L, parsed.durationMillis)

        val hyphenParsed = com.shamia.assistant.engine.IntentEngine.parseAlarmRequest("set a 15-minute alarm", 1_000_000L)
        assertEquals(15, hyphenParsed.minutesFromNow)

        val taskRes = com.shamia.assistant.engine.IntentEngine.matchLocalIntent(
            input = "remember to buy milk",
            addressAs = "",
            controls = com.shamia.assistant.model.DeviceControlState(),
            telemetry = com.shamia.assistant.model.DeviceTelemetry(),
            tasks = emptyList(),
            alarms = emptyList(),
            routine = emptyList(),
            syllabus = emptyList()
        )
        assertTrue(taskRes.handled)
        assertTrue(taskRes.memoryMutation is com.shamia.assistant.engine.IntentEngine.MemoryMutation.AddTask)

        val factRes = com.shamia.assistant.engine.IntentEngine.matchLocalIntent(
            input = "remember that my exam is Friday",
            addressAs = "",
            controls = com.shamia.assistant.model.DeviceControlState(),
            telemetry = com.shamia.assistant.model.DeviceTelemetry(),
            tasks = emptyList(),
            alarms = emptyList(),
            routine = emptyList(),
            syllabus = emptyList()
        )
        assertFalse(factRes.handled)
        val (plan, calls) = AgentLoop.planFromPrompt("remember that my exam is Friday", webSearchEnabled = false)
        assertTrue(plan.isNotEmpty())
        assertEquals("create_note", calls.single().toolName)
    }

    @Test
    fun builtInKnowledgeResolvesPythonKotlinAndSqlBeforeGenericChecklist() {
        val py = com.shamia.assistant.engine.OfflineCompanion.generateReply(
            input = "What is Python?",
            addressAs = "",
            fullName = "",
            routine = emptyList(),
            syllabus = emptyList()
        )
        assertTrue(py.text.contains("high-level, dynamically typed", ignoreCase = true))

        val kt = com.shamia.assistant.engine.OfflineCompanion.generateReply(
            input = "Tell me about Kotlin",
            addressAs = "",
            fullName = "",
            routine = emptyList(),
            syllabus = emptyList()
        )
        assertTrue(kt.text.contains("JetBrains", ignoreCase = true))

        val sql = com.shamia.assistant.engine.OfflineCompanion.generateReply(
            input = "SQL vs NoSQL",
            addressAs = "",
            fullName = "",
            routine = emptyList(),
            syllabus = emptyList()
        )
        assertTrue(sql.text.contains("Relational", ignoreCase = true))
    }
}
