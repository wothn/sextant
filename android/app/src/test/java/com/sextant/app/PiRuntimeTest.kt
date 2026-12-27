package com.sextant.app

import com.sextant.app.agent.*
import com.sextant.app.data.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PiRuntimeTest {
  private fun registry(execute: suspend (String) -> String) = PiTools {
    tool(object : PiTool<QueryArgs>(QueryArgs.serializer(), "query", "测试查询") {
      override suspend fun execute(args: QueryArgs) = execute(args.sql)
    })
  }

  private fun calls(vararg calls: JsonObject) = buildJsonObject {
    put("role", "assistant")
    put("content", "")
    put("tool_calls", JsonArray(calls.toList()))
  }

  private fun call(id: String) = toolCall(id, "query", """{"sql":"SELECT $id"}""")

  @Test fun actualPiRunsToolsSequentiallyAndCheckpointsBeforeNextCall() = runBlocking {
    val events = mutableListOf<String>()
    var count = 0
    val tools = registry { sql -> events += sql; "结果 $sql" }
    val runtime = PiRuntime(tools, null, { messages, done ->
      events += if (done) "done" else messages.last().textField("role")!!
    }) { messages ->
      if (++count == 1) calls(call("1"), call("2"))
      else {
        assertEquals(listOf("结果 SELECT 1", "结果 SELECT 2"), messages.outputs("query"))
        chatMessage("assistant", "两笔")
      }
    }
    assertEquals("两笔", runtime.run("deepseek-flash", "context", emptyList()))
    assertEquals(listOf("system", "assistant", "SELECT 1", "tool", "SELECT 2", "tool", "done"), events)
  }

  @Test fun validationErrorsReturnToModelWithoutNativeExecution() = runBlocking {
    var count = 0
    val runtime = PiRuntime(registry { error("must not run") }, null, { _, _ -> }) { messages ->
      if (++count == 1) calls(toolCall("missing", "query", "{}"), toolCall("unknown", "no_such_tool", "{}"),
        toolCall("malformed", "query", "{"), toolCall("unsafe", "query", """{"sql":9007199254740993}"""))
      else {
        assertEquals(4, messages.count { it.textField("isError") == "true" })
        chatMessage("assistant", "已修正")
      }
    }
    assertEquals("已修正", runtime.run("deepseek-flash", "context", emptyList()))
  }

  @Test fun resumesOnlyUnfinishedCallBeforeAppendingFreshContext() = runBlocking {
    val previous = listOf(calls(call("1"), call("2")), toolResultMessage("1", "query", "ok", false))
    val invoked = mutableListOf<String>()
    val runtime = PiRuntime(registry { invoked += it; "已恢复" }, null, { _, _ -> }) { messages ->
      assertEquals(listOf("tool", "system"), messages.map { it.textField("role") })
      assertEquals("2", messages.first().textField("tool_call_id"))
      chatMessage("assistant", "完成")
    }
    assertEquals("完成", runtime.run("model", "context", AgentTranscriptCodec.pendingCalls(previous)))
    assertEquals(listOf("SELECT 2"), invoked)
  }

  @Test fun failureToSaveFirstResultStopsRemainingTools() = runBlocking {
    val invoked = mutableListOf<String>()
    val runtime = PiRuntime(registry { invoked += it; "ok" }, null, { messages, _ ->
      if (messages.last().textField("role") == "tool") error("disk full")
    }) { calls(call("1"), call("2")) }
    val failure = runCatching { runtime.run("model", "context", emptyList()) }.exceptionOrNull()
    assertEquals("disk full", failure?.message)
    assertEquals(listOf("SELECT 1"), invoked)
  }

  @Test(timeout = 10000) fun cancellingDuringApprovalCancelsNativeWorkAndStopsBatch() = runBlocking {
    val started = CompletableDeferred<Unit>()
    val stopped = CompletableDeferred<Unit>()
    val runtime = PiRuntime(registry {
      started.complete(Unit)
      try { awaitCancellation() } finally { stopped.complete(Unit) }
    }, null, { _, _ -> }) { calls(call("1"), call("2")) }
    val task = launch { runtime.run("model", "context", emptyList()) }
    started.await()
    task.cancelAndJoin()
    assertTrue(stopped.isCompleted)
  }

  @Test fun toolSchemasCoverNestedTargetsManagementEnumsAndMcpObjects() {
    fun properties(schema: JsonObject) = schema.getValue("properties").jsonObject
    val change = properties(ChangeArgs.serializer().descriptor.schema())
    val items = change.getValue("candidates").jsonObject.getValue("items").jsonObject
    assertEquals("integer", properties(items).getValue("expectedUpdatedAt").jsonObject.textField("type"))
    val operation = properties(ManagementChange.serializer().descriptor.schema()).getValue("operation").jsonObject
    assertTrue(JsonPrimitive("SetBudget") in operation.getValue("enum").jsonArray)
    val mcp = properties(McpCallArgs.serializer().descriptor.schema())
    assertEquals("object", mcp.getValue("arguments").jsonObject.textField("type"))
  }
}
