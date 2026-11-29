package com.sextant.app

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.streaming.toMessageResponse
import com.sextant.app.agent.AgentModelAccess
import com.sextant.app.agent.AgentTranscriptCodec
import com.sextant.app.agent.PUBLIC_WEB_FETCH
import com.sextant.app.agent.PUBLIC_WEB_SEARCH
import com.sextant.app.agent.deepSeekChatParams
import com.sextant.app.agent.generateConversationTitle
import com.sextant.app.data.AgentReasoning
import com.sextant.app.data.AgentSettings
import com.sextant.app.data.AgentTurnTranscript
import com.sextant.app.data.AgentWebMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Protocol
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentModelAccessTest {
  @Test
  fun chatRequestSendsSelectedReasoningWithoutDisablingWebTools() = runBlocking {
    val expected = mapOf(
      AgentReasoning.DEFAULT to (null to null),
      AgentReasoning.DISABLED to ("disabled" to null),
      AgentReasoning.LOW to ("enabled" to "low"),
      AgentReasoning.HIGH to ("enabled" to "high"),
      AgentReasoning.MAX to ("enabled" to "max"),
    )
    for ((reasoning, flags) in expected) {
      val request = captureRequest { access ->
        access.executor.executeStreaming(
          prompt("test", params = deepSeekChatParams(reasoning)) { user("Search for public news") },
          AgentModelAccess.model("deepseek-flash"),
          emptyList(),
        ).toList()
      }
      assertEquals(flags.first, request["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
      assertEquals(flags.second, request["reasoning_effort"]?.jsonPrimitive?.content)
      assertEquals(listOf("deepseek_web_search", "deepseek_read_url"),
        request["tools"]?.jsonArray?.map { it.jsonObject.getValue("type").jsonPrimitive.content })
    }
  }

  @Test
  fun previouslySavedSettingsUseTheModelDefault() {
    val settings = Json.decodeFromString<AgentSettings>("""{"model":"deepseek-v4-pro"}""")
    assertEquals("deepseek-v4-pro", settings.model)
    assertEquals(AgentReasoning.DEFAULT, settings.reasoning)
    assertEquals(AgentWebMode.BUILT_IN, settings.webMode)
  }

  @Test
  fun standaloneModeUsesSeparateEndpointsAndDoesNotDeclareBuiltInTools() = runBlocking {
    val bodies = mutableMapOf<String, JsonObject>()
    val http = HttpClient(OkHttp) {
      engine {
        addInterceptor { chain ->
          val request = chain.request()
          assertEquals("Bearer test-key", request.header("Authorization"))
          val path = request.url.encodedPath
          val buffer = Buffer()
          request.body?.writeTo(buffer)
          bodies[path] = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
          val payload = when (path) {
            "/v1/tools/search" -> """{"results":[{"url":"https://example.com","title":"Example","summary":"Public summary"}]}"""
            "/v1/tools/fetch" -> """{"title":"Example","content":"Public article"}"""
            else -> null
          }
          Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(if (payload == null) 400 else 200).message("Test response")
            .body(payload.orEmpty().toResponseBody("application/json".toMediaType())).build()
        }
      }
    }
    AgentModelAccess("test-key", http, standaloneSearch = true).use { access ->
      val web = requireNotNull(access.standaloneWeb)
      val search = Json.parseToJsonElement(web.search("example")).jsonObject
      val result = search.getValue("results").jsonArray.single().jsonObject
      assertEquals("Public summary", result.getValue("summary").jsonPrimitive.content)
      val page = Json.parseToJsonElement(web.fetch("https://example.com")).jsonObject
      assertEquals("Public article", page.getValue("content").jsonPrimitive.content)
      assertEquals("example", bodies.getValue("/v1/tools/search").getValue("query").jsonPrimitive.content)
      assertEquals("https://example.com", bodies.getValue("/v1/tools/fetch").getValue("url").jsonPrimitive.content)
      val tools = listOf(ToolDescriptor(PUBLIC_WEB_SEARCH, "Search"), ToolDescriptor(PUBLIC_WEB_FETCH, "Fetch"))
      runCatching {
        access.executor.executeStreaming(prompt("test") { user("Search for example") },
          AgentModelAccess.model("deepseek-flash"), tools).toList()
      }
      val chat = bodies.entries.single { it.key.endsWith("/chat/completions") }.value
      assertEquals(listOf(PUBLIC_WEB_SEARCH, PUBLIC_WEB_FETCH), chat.getValue("tools").jsonArray.map {
        it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
      })
    }
  }

  @Test
  fun flashStreamingRequestDeclaresWebTools() = runBlocking {
    val request = captureRequest { access ->
      access.executor.executeStreaming(
        prompt("test") { user("Search for public news") },
        AgentModelAccess.model("deepseek-flash"),
        listOf(ToolDescriptor("query_ledger", "Query the ledger")),
      ).toList()
    }
    assertEquals(
      listOf("function", "deepseek_web_search", "deepseek_read_url"),
      request["tools"]?.jsonArray?.map { it.jsonObject.getValue("type").jsonPrimitive.content },
    )
    check(request["tool_choice"]?.toString() != "\"none\"")
  }

  @Test
  fun flashFollowUpStillDeclaresWebToolsAndReplaysServerCalls() = runBlocking {
    val calls = Json.parseToJsonElement("""[{"index":0,"reasoning_content":"Search first","calls":[{"index":0,"id":"test-search","type":"deepseek_web_search","kind":"deep_search","action":{"type":"search","queries":["public news"]},"status":"completed"}]}]""")
    val request = captureRequest(firstStream = """
      data: {"id":"test","object":"chat.completion.chunk","created":1,"model":"deepseek-flash","system_fingerprint":"","choices":[{"index":0,"delta":{"role":"assistant","reasoning_content":"Search first"},"finish_reason":null}]}

      data: {"id":"test","object":"chat.completion.chunk","created":1,"model":"deepseek-flash","system_fingerprint":"","choices":[{"index":0,"delta":{},"server_tool_event":{"type":"step_reasoning_done","step":0},"finish_reason":null}]}

      data: {"id":"test","object":"chat.completion.chunk","created":1,"model":"deepseek-flash","system_fingerprint":"","choices":[{"index":0,"delta":{"role":"assistant","reasoning_content":"Final reasoning"},"finish_reason":null}]}

      data: {"id":"test","object":"chat.completion.chunk","created":1,"model":"deepseek-flash","system_fingerprint":"","choices":[{"index":0,"delta":{"content":"Here are the results."},"finish_reason":null}]}

      data: {"id":"test","object":"chat.completion.chunk","created":1,"model":"deepseek-flash","system_fingerprint":"","choices":[{"index":0,"delta":{"server_tool_calls":$calls},"finish_reason":"stop"}]}

      data: [DONE]

    """.trimIndent()) { access ->
      val model = AgentModelAccess.model("deepseek-flash")
      val tools = listOf(ToolDescriptor("query_ledger", "Query the ledger"))
      val initial = prompt("test") { user("Search for public news") }
      access.prepareRequest(initial.messages)
      val reply = access.completeResponse(access.executor.executeStreaming(initial, model, tools).toList().toMessageResponse())
      val savedReply = AgentTranscriptCodec.decode(AgentTurnTranscript(
        userMessageId = "first-user", runId = "first-run", messages = AgentTranscriptCodec.encode(listOf(reply)),
      )).single()
      val followUp = prompt("test", params = deepSeekChatParams(AgentReasoning.HIGH)) {
        initial.messages.forEach { message(it) }
        message(savedReply)
        user("Search again for a second source")
        system("Application run context")
      }
      access.prepareRequest(followUp.messages)
      access.executor.executeStreaming(followUp, model, tools).toList()
    }
    assertEquals(listOf("function", "deepseek_web_search", "deepseek_read_url"),
      request["tools"]?.jsonArray?.map { it.jsonObject.getValue("type").jsonPrimitive.content })
    check(request["tool_choice"]?.toString() != "\"none\"")
    assertEquals("enabled", request["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
    val assistant = request.getValue("messages").jsonArray.map { it.jsonObject }
      .single { it["role"]?.jsonPrimitive?.content == "assistant" }
    assertEquals(calls, assistant["server_tool_calls"])
    assertEquals("Final reasoning", assistant["reasoning_content"]?.jsonPrimitive?.content)
  }

  @Test
  fun conversationTitleRequestDisablesThinking() = runBlocking {
    val request = captureRequest { access ->
      generateConversationTitle(access.client, "deepseek-flash", "今天买了菜", "了解")
    }
    assertEquals("disabled", request["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
  }

  private suspend fun captureRequest(
    firstStream: String? = null,
    send: suspend (AgentModelAccess) -> Unit,
  ): JsonObject {
    val requestBodies = mutableListOf<String>()
    val http = HttpClient(OkHttp) {
      engine {
        addInterceptor { chain ->
          val buffer = Buffer()
          chain.request().body?.writeTo(buffer)
          requestBodies += buffer.readUtf8()
          val response = Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
          if (firstStream != null && requestBodies.size == 1) {
            response.code(200).message("OK").header("Content-Type", "text/event-stream")
              .body(firstStream.toResponseBody("text/event-stream".toMediaType())).build()
          } else {
            response.code(400).message("Test response").body("".toResponseBody()).build()
          }
        }
      }
    }
    return AgentModelAccess("test-key", http).use { access ->
      val result = runCatching { send(access) }
      val expectedRequests = if (firstStream == null) 1 else 2
      if (requestBodies.size < expectedRequests) result.getOrThrow()
      assertEquals(expectedRequests, requestBodies.size)
      Json.parseToJsonElement(requestBodies.last()).jsonObject
    }
  }
}
