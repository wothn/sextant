package com.sextant.app.nsh

import com.sextant.app.data.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class AgentPresentationTest {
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
