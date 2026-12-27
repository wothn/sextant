package com.sextant.app

import com.sextant.app.agent.*
import com.sextant.app.data.*
import com.sextant.app.nsh.presentation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentQueueTest {
  @get:Rule val folder = TemporaryFolder()
  private fun store() = AgentConversationStore(folder.root, "queue.json")
  private val original = AgentConversation(
    messages = listOf(AgentMessage("u", "user", "分析本月支出", "r", model = "deepseek-flash")),
    runId = "r", attemptId = "a", status = "running",
  )

  @Test fun piSteersAfterNaturalReplyAndKeepsFollowUpForANewRun() = runBlocking {
    val store = store()
    store.update { original }
    val session = AgentRunSession(store, "r", "a", "u", emptyList())
    var turns = 0
    val runtime = PiRuntime(PiTools {}, null, session::checkpoint, session::takeSteering) { messages ->
      if (++turns == 1) {
        store.update { it.enqueue("r", "下个月预算", false, "deepseek-v4-pro")
          .enqueue("r", "排除房租", true, "deepseek-v4-pro") }
        chatMessage("assistant", "含房租")
      } else {
        check(turns == 2)
        assertEquals("排除房租", messages.last().textField("content"))
        assertEquals("user", messages.last().textField("role"))
        val snapshot = store().load()
        assertFalse(snapshot.transcript.single().completed)
        assertEquals(messages, AgentTranscriptCodec.decode(snapshot.transcript.single()))
        assertEquals("deepseek-flash", snapshot.messages.last().model)
        assertEquals("steering", snapshot.messages.last().role)
        assertNull(snapshot.presentation(10)["lastUser"])
        chatMessage("assistant", "已排除房租")
      }
    }
    assertEquals("已排除房租", runtime.run("deepseek-flash", "context", emptyList()))
    val snapshot = store().load()
    assertTrue(snapshot.transcript.single().completed)
    assertEquals("下个月预算", snapshot.queue.single().text)
    assertEquals("deepseek-v4-pro", snapshot.queue.single().model)
    assertTrue(runCatching { snapshot.enqueue("r", "太晚了", true, "new") }.isFailure)
  }

  @Test fun steeringNeverSeparatesToolCallsFromTheirResults() = runBlocking {
    val store = store()
    store.update { original }
    val session = AgentRunSession(store, "r", "a", "u", emptyList())
    val tools = PiTools {
      tool(object : PiTool<QueryArgs>(QueryArgs.serializer(), "query", "查询") {
        override suspend fun execute(args: QueryArgs): String {
          if (args.sql == "first") store.update { it.enqueue("r", "补充要求", true, "model") }
          else assertEquals("补充要求", store.load().queue.single().text)
          return args.sql
        }
      })
    }
    var turns = 0
    val runtime = PiRuntime(tools, null, session::checkpoint, session::takeSteering) { messages ->
      if (++turns == 1) buildJsonObject {
        put("role", "assistant")
        putJsonArray("tool_calls") {
          add(toolCall("1", "query", """{"sql":"first"}"""))
          add(toolCall("2", "query", """{"sql":"second"}"""))
        }
      } else {
        assertEquals(listOf("system", "assistant", "tool", "tool", "user"), messages.map { it.textField("role") })
        assertEquals("补充要求", messages.last().textField("content"))
        chatMessage("assistant", "完成")
      }
    }
    assertEquals("完成", runtime.run("model", "context", emptyList()))
    assertEquals(2, turns)
    assertTrue(store().load().queue.isEmpty())
  }

  @Test fun queueKeepsOrderAndPausesOnStopFailureOrUnconfirmedDraft() {
    val state = original.enqueue("r", "first", false, "model-a").enqueue("r", "second", false, "model-b")
    for (status in listOf("cancelled", "failed", "interrupted", "running", "awaiting_confirmation")) {
      assertNull(state.copy(status = status).nextQueued("r"))
    }
    val done = state.copy(status = "completed")
    val first = requireNotNull(done.nextQueued("r"))
    assertEquals("first", first.text)
    assertNull(done.nextQueued("another"))
    val remaining = done.advanceQueue(first, "next", resume = false)
    val second = requireNotNull(done.copy(runId = "next", queue = remaining).nextQueued("next"))
    assertEquals("second", second.text)
    assertEquals("model-b", second.model)
    val blocked = done.copy(drafts = listOf(AgentDraft("draft", "r", "create", "t")))
    assertNull(blocked.nextQueued("r"))
    assertTrue(runCatching { blocked.advanceQueue(first, "next", resume = true) }.isFailure)
    val paused = done.copy(runId = "unrelated", status = "cancelled")
    assertNull(paused.nextQueued("unrelated"))
    assertEquals("new", paused.advanceQueue(first, "new", resume = true).single().owner)
  }

  @Test fun staleAndIncompatibleInputsNeverEnterTheQueue() {
    assertTrue(runCatching { original.enqueue("stale", "消息", false, "model") }.isFailure)
    assertTrue(runCatching { original.enqueue("r", "   ", true, "model") }.isFailure)
    val images = original.copy(messages = listOf(original.messages.single().copy(images = listOf("file"))))
    assertTrue(runCatching { images.enqueue("r", "追问", false, "deepseek-v4-pro") }.isFailure)
    assertEquals("deepseek-flash", images.enqueue("r", "追问", true, "deepseek-v4-pro").queue.single().model)
  }
}
