package com.sextant.app

import androidx.test.platform.app.InstrumentationRegistry
import com.sextant.app.agent.*
import com.sextant.app.data.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class PiAndroidTest {
  @Test fun packagedPiQueriesSnapshotAndResumesCompletedTranscript() = runBlocking {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as SextantApplication
    val dir = Files.createTempDirectory(app.cacheDir.toPath(), "pi-test").toFile()
    try {
      val store = AgentConversationStore(dir, "test.json")
      store.update { it.copy(runId = "run", attemptId = "try", status = "running",
        messages = listOf(AgentMessage("user", "user", "查询测试值", "run"))) }
      val bodies = mutableListOf<JsonObject>()
      val http = HttpClient(OkHttp) {
        engine {
          addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            bodies += Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            val choice = if (bodies.size == 1) {
              val query = toolCall("q", "query_ledger", """{"sql":"SELECT 42 AS answer"}""")
              val draft = toolCall("d", "prepare_transaction_change",
                """{"action":"create","amountCents":4200,"type":"expense","description":"测试草稿","date":"2026-01-01"}""")
              val calls = listOf(query, draft).mapIndexed { index, call ->
                JsonObject(call + ("index" to JsonPrimitive(index)))
              }
              """{"delta":{"tool_calls":${JsonArray(calls)}},"finish_reason":"tool_calls"}"""
            } else {
              """{"delta":{"content":"查询完成"},"finish_reason":"stop"}"""
            }
            val payload = "data: {\"choices\":[$choice]}\n\ndata: [DONE]\n\n"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
              .code(200).message("OK").body(payload.toResponseBody("text/event-stream".toMediaType())).build()
          }
        }
      }
      val settings = AgentSettings(apiKey = "test-only")
      val result = LedgerAgent(app, app.repository, store, models = { AgentModelAccess(it.apiKey, http) })
        .run("run", settings, "try")
      assertEquals("查询完成", result)
      assertEquals(2, bodies.size)
      val results = bodies.last().getValue("messages").jsonArray.map { it.jsonObject }.takeLast(2)
      assertEquals(listOf("q", "d"), results.map { it.textField("tool_call_id") })
      assertTrue(results.first().textField("content")!!.contains("42"))
      assertTrue(results.last().textField("content")!!.contains("awaiting_confirmation"))
      val restarted = AgentConversationStore(dir, "test.json")
      val state = restarted.load()
      val draft = state.drafts.single()
      assertTrue(state.transcript.single().completed)
      assertEquals(listOf(draft.id), state.transcript.single().draftIds)
      assertEquals("pending", draft.status)
      assertEquals(4200L, draft.amountCents)
      assertNull(app.repository.findTransaction(draft.transactionId))
      assertEquals(result, LedgerAgent(app, app.repository, restarted, models = { error("重复请求") })
        .run("run", settings, "try"))
    } finally {
      dir.deleteRecursively()
    }
  }
}
