package com.sextant.app

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import com.sextant.app.agent.*
import com.sextant.app.data.*
import com.sextant.app.nsh.AgentPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class AgentQueueAndroidTest {
  @Test fun steeringAndQueuedRunsKeepTheirModelsAndPauseBeforeDraftApproval() = runBlocking {
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as SextantApplication
    val dir = Files.createTempDirectory(app.cacheDir.toPath(), "queue-test").toFile()
    val starts = Channel<Intent>(Channel.UNLIMITED)
    val context = object : ContextWrapper(app) {
      override fun getNoBackupFilesDir() = dir
      override fun startForegroundService(service: Intent): ComponentName {
        starts.trySend(service).getOrThrow()
        return requireNotNull(service.component)
      }
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val requests = mutableListOf<JsonObject>()
    val firstRequest = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    fun model(config: AgentSettings) = AgentModelAccess(config.apiKey, HttpClient(OkHttp) {
      engine {
        addInterceptor { chain ->
          val buffer = Buffer()
          chain.request().body!!.writeTo(buffer)
          val body = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
          val response = if (body["stream"] != JsonPrimitive(true)) {
            """{"choices":[{"message":{"content":"测试对话"}}]}""".toResponseBody("application/json".toMediaType())
          } else {
            requests += body
            if (requests.size == 1) {
              firstRequest.complete(Unit)
              runBlocking { withTimeout(10_000) { release.await() } }
            }
            val choice = if (requests.size == 3) {
              val draft = toolCall("d", "prepare_transaction_change",
                """{"action":"create","amountCents":2600,"type":"expense","date":"2026-01-01"}""")
              val call = JsonObject(draft + ("index" to JsonPrimitive(0)))
              """{"delta":{"tool_calls":[$call]},"finish_reason":"tool_calls"}"""
            } else """{"delta":{"content":"回答${requests.size}"},"finish_reason":"stop"}"""
            "data: {\"choices\":[$choice]}\n\ndata: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType())
          }
          Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").body(response).build()
        }
      }
    })
    try {
      withTimeout(25_000) {
        val agent = AgentCoordinator(context, app.repository, scope, models = ::model)
        agent.ready.first { it }
        agent.settings.save(AgentSettings(apiKey = "test-only"))
        val preferences = AgentPreferences(agent)
        suspend fun select(model: String) {
          preferences.call(buildJsonObject { put("op", "selectModel"); put("model", model) })
        }
        suspend fun executeNext() {
          val intent = starts.receive()
          agent.execute(requireNotNull(intent.getStringExtra("runId")), intent.getStringExtra("attemptId"))
        }
        agent.send("分析支出")
        val first = launch(Dispatchers.Default) { executeNext() }
        firstRequest.await()
        val owner = requireNotNull(agent.state.value.runId)
        suspend fun enqueue(text: String, steer: Boolean) {
          val accepted = CompletableDeferred<Unit>()
          agent.enqueue(owner, text, steer) { accepted.complete(Unit) }
          accepted.await()
        }
        select("deepseek-v4-pro")
        enqueue("排除房租", true)
        enqueue("准备一笔草稿", false)
        select("deepseek-flash")
        enqueue("再看预算", false)
        release.complete(Unit)
        first.join()
        executeNext()
        val paused = agent.state.value
        assertEquals("awaiting_confirmation", paused.status)
        assertEquals("再看预算", paused.queue.single().text)
        assertTrue(starts.tryReceive().isFailure)
        val draft = paused.drafts.single()
        assertNull(app.repository.findTransaction(draft.transactionId))
        agent.decide(draft.id, false)
        agent.state.first { it.drafts.none { draft -> draft.awaitingInput } }
        agent.resumeQueue(paused.queue.single().id)
        executeNext()
        assertEquals("completed", agent.state.value.status)
        assertTrue(agent.state.value.queue.isEmpty())
        assertEquals(listOf("deepseek-flash", "deepseek-flash", "deepseek-v4-pro", "deepseek-v4-pro", "deepseek-flash"),
          requests.map { it.textField("model") })
        val history = requests.last().getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals(1, history.count { it.textField("content") == "排除房租" })
        assertEquals("再看预算", history.last { it.textField("role") == "user" }.textField("content"))
        assertNull(app.repository.findTransaction(draft.transactionId))
      }
    } finally {
      release.complete(Unit)
      scope.coroutineContext.job.cancelAndJoin()
      dir.deleteRecursively()
    }
  }
}
