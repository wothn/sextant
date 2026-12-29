package com.sextant.app.nsh

import com.sextant.app.agent.AgentTraceRecorder
import com.sextant.app.agent.DeepSeekStream
import com.sextant.app.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentPresentationTest {
  @get:Rule val folder = TemporaryFolder()

  private fun Map<String, Any?>.process(message: String): Map<*, *>? =
    (get("messages") as List<*>).filterIsInstance<Map<*, *>>().single { it["id"] == message }["process"] as? Map<*, *>

  @Test fun modelDeltasFollowTheAnswerFromStreamingToReopenedHistory() = runBlocking {
    fun store() = AgentConversationStore(folder.root, "chat.json")
    val saved = store()
    saved.update { it.copy(runId = "run", status = "running", messages = listOf(
      AgentMessage("q", "user", "哪天支出最多？", "run"), AgentMessage("s", "steering", "只看本周", "run"))) }
    var now = 1000L
    val recorder = AgentTraceRecorder(saved, "run", clock = { now })
    val stream = DeepSeekStream(recorder) {}
    recorder.startModel()
    assertNull(saved.state.value.presentation(10).process("s"))
    stream.accept(Json.parseToJsonElement("""{"choices":[{"delta":{"reasoning_content":"本周"}}]}""").jsonObject)
    val active = saved.state.value.presentation(10)
    assertNull(active.process("q"))
    assertTrue(active.process("s")!!["steps"].toString().contains("本周"))
    assertNull(saved.state.value.presentation(10, mapOf("run" to false)).process("s")!!["steps"])
    stream.accept(Json.parseToJsonElement("""{"choices":[{"delta":{"reasoning_content":"按日汇总"}}]}""").jsonObject)
    now += 250
    stream.accept(Json.parseToJsonElement("""{"choices":[{"delta":{"content":"周一。"}}]}""").jsonObject)
    assertEquals("周一。", saved.state.value.presentation(10)["stream"])
    assertNull(saved.state.value.trace.single().totalTokens)
    stream.accept(Json.parseToJsonElement(
      """{"choices":[],"usage":{"prompt_tokens":88,"completion_tokens":12,"total_tokens":100}}""").jsonObject)
    recorder.finishModel()
    saved.update { it.copy(status = "completed", messages = it.messages + AgentMessage("a", "assistant", "周一。", "run")) }
    val reopened = store().load()
    assertNull(reopened.presentation(10).process("s"))
    assertNull(reopened.presentation(10).process("a")!!["steps"])
    val answer = reopened.presentation(1, mapOf("run" to true)).process("a")!!
    assertEquals(true, answer["thinking"])
    assertEquals(250L, answer["elapsed"])
    val step = (answer["steps"] as List<*>).single() as Map<*, *>
    assertEquals("本周按日汇总", step["reasoning"])
    assertEquals(88L, step["inputTokens"])
    assertEquals(12L, step["outputTokens"])
    assertEquals(100L, step["totalTokens"])
    assertFalse(step.containsKey("text"))
  }

  @Test fun processDetailsBelongToOneVisibleTurnAndOmitRawToolData() {
    val conversation = AgentConversation(runId = "last", status = "completed",
      messages = listOf(AgentMessage("q", "user", "按类别汇总", "first"), AgentMessage("a", "assistant", "共两类", "first"),
        AgentMessage("r", "receipt", "hidden-receipt", "first"), AgentMessage("b", "assistant", "好的", "last")),
      trace = listOf(
        AgentTraceEntry("1", "first", "model", "模型", reasoning = "按类别分组", elapsedMillis = 400),
        AgentTraceEntry("2", "first", "tool", "query_ledger", summary = "查询到两类", arguments = "hidden-sql",
          result = "hidden-result", reasoning = "hidden-tool", elapsedMillis = 100),
        AgentTraceEntry("3", "first", "model", "模型", reasoning = "汇总结果", truncated = true),
        AgentTraceEntry("4", "last", "model", "模型", text = "好的", reasoning = "  "),
        AgentTraceEntry("5", "missing", "model", "模型", reasoning = "hidden-orphan")))
    val expanded = mapOf("first" to true, "last" to true, "missing" to true)
    val state = conversation.presentation(10, expanded)
    assertNull(state.process("q"))
    assertNull(state.process("b"))
    val process = state.process("a")!!
    assertEquals("first", process["id"])
    assertEquals(500L, process["elapsed"])
    val steps = (process["steps"] as List<*>).filterIsInstance<Map<*, *>>()
    assertEquals(listOf("1", "2", "3"), steps.map { it["id"] })
    assertEquals("query_ledger", steps[1]["tool"])
    assertEquals("查询到两类", steps[1]["summary"])
    assertEquals(true, steps.last()["truncated"])
    assertFalse(state.toString().contains("hidden-"))
    assertFalse(conversation.presentation(1, expanded).toString().contains("汇总结果"))
  }

  @Test fun changingRemoteServerDoesNotSendTheOldTokenToANewEndpoint() {
    val original = AgentSettings(apiKey = "api-test-value", mcpServers = listOf(
      AgentMcpServer("stored", "测试服务", "https://a.example.org/tools", "old-bearer", true)))
    fun change(host: String) = original.changeServer(Json.parseToJsonElement(
      """{"op":"server","id":"stored","name":"测试服务","endpoint":"https://$host.example.org/tools",
        "enabled":true,"token":"","removeToken":false}""").jsonObject)
    assertEquals("old-bearer", change("a").remoteServers.single().token)
    assertEquals("", change("b").remoteServers.single().token)
    assertFalse(original.publicSettings().toString().contains("old-bearer"))
    assertFalse(original.publicSettings().toString().contains("api-test-value"))
  }

  @Test fun visibleRepliesRetainMarkdownAndTheirDraftWhileInternalReceiptsStayPrivate() {
    val conversation = AgentConversation(runId = "run", status = "cancelled",
      messages = listOf(AgentMessage("q", "user", "查看流水", "run"),
        AgentMessage("receipt", "receipt", "hidden-receipt", "run")),
      drafts = listOf(AgentDraft("draft", "run", "create", "txn", amountCents = 100, managementSnapshot = "hidden-state")),
      trace = listOf(AgentTraceEntry("trace", "run", "model", "生成", text = "## 小结\n\n**结余**",
        arguments = "hidden-tools", reasoning = "hidden-reasoning")))
    val state = conversation.presentation(20)
    assertEquals(1, state["total"])
    assertEquals("## 小结\n\n**结余**", state["stream"])
    assertFalse(state.toString().contains("hidden-"))
    val message = (state["messages"] as List<*>).single() as Map<*, *>
    val card = (message["drafts"] as List<*>).single() as Map<*, *>
    assertEquals("pending", card["status"])
    assertEquals("draft", card["id"])
  }
}
