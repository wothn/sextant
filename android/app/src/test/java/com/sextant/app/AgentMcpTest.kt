package com.sextant.app

import com.sextant.app.agent.AgentMcp
import com.sextant.app.agent.McpCallArgs
import com.sextant.app.agent.parseMcpEndpoint
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class AgentMcpTest {
  @Test
  fun discoversOnceAndOnlySendsApprovedCall() = runBlocking {
    val methods = mutableListOf<String>()
    val client = OkHttpClient.Builder().addInterceptor { chain ->
      val request = chain.request()
      assertEquals("Bearer test-token", request.header("Authorization"))
      val payload = Json.parseToJsonElement(Buffer().also { request.body!!.writeTo(it) }.readUtf8()).jsonObject
      val method = payload.getValue("method").jsonPrimitive.content
      methods += method
      if (method != "initialize") {
        assertEquals("session-1", request.header("Mcp-Session-Id"))
        assertEquals("2025-11-25", request.header("MCP-Protocol-Version"))
      }
      val result = when (method) {
        "initialize" -> """{"protocolVersion":"2025-11-25","capabilities":{"tools":{}}}"""
        "notifications/initialized" -> ""
        "tools/list" -> """{"tools":[{"name":"verify","inputSchema":{"type":"object","required":["id"]}}]}"""
        "tools/call" -> """{"content":[{"type":"text","text":"verified"}]}"""
        else -> error(method)
      }
      val event = method == "tools/call"
      val envelope = if (result.isBlank()) "" else """{"jsonrpc":"2.0","id":${payload["id"]},"result":$result}"""
      Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(if (result.isEmpty()) 202 else 200).message("OK")
        .header("Mcp-Session-Id", "session-1")
        .body(if (event) "data: $envelope\n\n".toResponseBody("text/event-stream".toMediaType())
          else envelope.toResponseBody("application/json".toMediaType())).build()
    }.build()
    var approved = false
    val reserved = mutableListOf<String>()
    AgentMcp(parseMcpEndpoint("https://example.test/mcp"), "test-token",
      confirm = { destination, name, arguments ->
        assertEquals("https://example.test/mcp", destination)
        assertEquals("verify", name)
        assertEquals("""{"id":7}""", arguments)
        approved
      }, reserveCall = { reserved += it }, client = client).use { mcp ->
      val args = McpCallArgs("verify", buildJsonObject { put("id", 7) })
      assertEquals(setOf("verify"), mcp.discover().keys)
      assertTrue(runCatching { mcp.call(args) }.isFailure)
      assertTrue(reserved.isEmpty())
      assertEquals(listOf("initialize", "notifications/initialized", "tools/list"), methods)
      approved = true
      assertTrue(mcp.call(args).contains("verified"))
      assertEquals(listOf("verify\n{\"id\":7}"), reserved)
      assertEquals("tools/call", methods.last())
      assertEquals(4, methods.size)
    }
  }

  @Test
  fun refusesPlaintextAndCredentialsInAnEndpoint() {
    listOf("http://example.test/mcp", "https://user:secret@example.test/mcp", "https://example.test/mcp?key=secret")
      .forEach { assertTrue(runCatching { parseMcpEndpoint(it) }.isFailure) }
  }
}
