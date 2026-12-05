package com.sextant.app.agent

import ai.koog.agents.core.tools.SimpleTool
import ai.koog.serialization.typeToken
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

@Serializable
internal data class McpCallArgs(val name: String, val arguments: JsonObject)

internal fun parseMcpEndpoint(value: String): HttpUrl {
  val url = value.toHttpUrlOrNull()
  require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
    url.fragment == null && url.query == null && value.length <= 1024) {
    "远程 MCP 需要不含凭证、查询参数或片段的 HTTPS 地址"
  }
  return url
}

/** A single configured remote server, with a tool catalog fixed after discovery for this run. */
internal class AgentMcp(
  private val endpoint: HttpUrl?,
  private val token: String,
  private val confirm: suspend (String, String, String) -> Boolean,
  private val reserveCall: suspend (String) -> Unit,
  private val client: OkHttpClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).callTimeout(30, TimeUnit.SECONDS).build(),
) : Closeable {
  private var session: String? = null
  private var version: String? = null
  private var catalog: Map<String, JsonObject>? = null
  private var sequence = 0

  val enabled get() = endpoint != null

  fun tools(trace: AgentTraceRecorder): List<SimpleTool<*>> = if (!enabled) emptyList() else listOf(
    object : SimpleTool<SchemaArgs>(typeToken<SchemaArgs>(), "list_mcp_tools",
      "读取用户配置的远程服务的本轮工具列表和输入 schema。只有用户要求使用远程服务时才调用。") {
      override suspend fun execute(args: SchemaArgs) = trace.tool("list_mcp_tools", "", "正在读取远程工具列表…") {
        toolResult({ "已读取远程工具列表" }) { redacted(JsonArray(discover().values.toList()).toString()) }
      }
    },
    object : SimpleTool<McpCallArgs>(typeToken<McpCallArgs>(), "call_mcp_tool",
      "调用本轮目录中的远程工具。用户会看到服务地址、工具名和将发送的全部参数，并逐次确认。") {
      override suspend fun execute(args: McpCallArgs) =
        trace.tool("call_mcp_tool", args.name.take(128), "远程工具需要确认…") {
          toolResult({ "远程工具已返回结果" }) { call(args) }
        }
    },
  )

  internal suspend fun call(args: McpCallArgs): String {
    val definition = discover()[args.name] ?: error("远程工具不在本轮目录中")
    val required = (definition["inputSchema"] as? JsonObject)?.get("required") as? JsonArray
    require(required.orEmpty().all { it.jsonPrimitive.content in args.arguments }) { "远程工具缺少必填参数" }
    val arguments = args.arguments.toString()
    require(arguments.toByteArray().size <= 8192) { "远程调用参数超过 8 KiB" }
    require(token.isBlank() || !arguments.contains(token)) { "远程参数中不能包含连接凭证" }
    check(confirm(requireNotNull(endpoint).toString(), args.name, arguments)) { "用户未批准本次远程调用" }
    // This reservation is durable. An interrupted network write is never retried implicitly.
    reserveCall(args.name + "\n" + canonicalJson(args.arguments))
    val result = rpc("tools/call", buildJsonObject {
      put("name", args.name)
      put("arguments", args.arguments)
    })
    check(result["isError"]?.jsonPrimitive?.booleanOrNull != true) { "远程工具返回执行错误" }
    return redacted(result.toString()).takeIf { it.toByteArray().size <= 24_576 }
      ?: error("远程结果超过 24 KiB")
  }

  internal suspend fun discover(): Map<String, JsonObject> {
    catalog?.let { return it }
    if (version == null) {
      val result = rpc("initialize", buildJsonObject {
        put("protocolVersion", "2025-11-25")
        putJsonObject("capabilities") {}
        putJsonObject("clientInfo") { put("name", "Sextant"); put("version", "1") }
      })
      val negotiated = result["protocolVersion"]?.jsonPrimitive?.content
      check(negotiated in setOf("2025-11-25", "2025-06-18", "2025-03-26")) { "远程 MCP 协议版本不受支持" }
      version = negotiated
      send("notifications/initialized", null, null)
    }
    val tools = linkedMapOf<String, JsonObject>()
    var cursor: String? = null
    repeat(4) {
      val page = rpc("tools/list", cursor?.let { buildJsonObject { put("cursor", it) } })
      page.getValue("tools").jsonArray.forEach { item ->
        val tool = item.jsonObject
        val name = tool.getValue("name").jsonPrimitive.content
        require(name.length in 1..128 && name !in tools && tools.size < 64) { "远程工具目录超出限制或存在重名" }
        tools[name] = buildJsonObject {
          put("name", name)
          put("description", (tool["description"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(1000))
          put("inputSchema", tool.getValue("inputSchema").jsonObject)
        }
      }
      cursor = page["nextCursor"]?.jsonPrimitive?.contentOrNull
      if (cursor == null) {
        require(JsonArray(tools.values.toList()).toString().toByteArray().size <= 24_576) { "远程工具目录超过 24 KiB" }
        catalog = tools.toMap()
        return tools
      }
    }
    error("远程工具目录分页超过限制")
  }

  private suspend fun rpc(method: String, params: JsonObject?): JsonObject {
    val response = requireNotNull(send(method, params, ++sequence))
    check(response["error"] == null) { "远程 MCP 请求失败" }
    return response.getValue("result").jsonObject
  }

  private suspend fun send(method: String, params: JsonObject?, id: Int?): JsonObject? {
    val request = Request.Builder().url(requireNotNull(endpoint)).header("Accept", "application/json, text/event-stream")
      .apply {
        if (token.isNotBlank()) header("Authorization", "Bearer $token")
        session?.let { header("Mcp-Session-Id", it) }
        version?.let { header("MCP-Protocol-Version", it) }
      }.post(buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
        if (id != null) put("id", id)
        if (params != null) put("params", params)
      }.toString().toRequestBody("application/json".toMediaType())).build()
    val (result, newSession) = suspendCancellableCoroutine { continuation ->
      val call = client.newCall(request)
      continuation.invokeOnCancellation { call.cancel() }
      call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
          continuation.resumeWithException(IOException("无法连接远程 MCP，调用结果可能未知"))
        }
        override fun onResponse(call: Call, response: Response) {
          try {
            val parsed = response.use {
              check(it.isSuccessful) { "远程 MCP 返回 HTTP ${it.code}" }
              val body = if (id == null) {
                check(it.code == 202) { "远程 MCP 未接受通知" }
                null
              } else readMcpResponse(it, id)
              body to it.header("Mcp-Session-Id")
            }
            continuation.resume(parsed)
          } catch (_: Exception) {
            continuation.resumeWithException(IOException("远程 MCP 响应无效、过大或已中断"))
          }
        }
      })
    }
    if (method == "initialize" && newSession != null) {
      require(newSession.length in 1..256 && newSession.all { it.code in 33..126 }) { "远程会话标识无效" }
      session = newSession
    }
    return result
  }

  private fun redacted(value: String) = if (token.isBlank()) value else value.replace(token, "[已隐藏]")

  override fun close() {
    client.dispatcher.cancelAll()
    client.connectionPool.evictAll()
  }
}

private fun canonicalJson(value: JsonElement): String = when (value) {
  is JsonObject -> value.toSortedMap().entries.joinToString(",", "{", "}") {
    JsonPrimitive(it.key).toString() + ":" + canonicalJson(it.value)
  }
  is JsonArray -> value.joinToString(",", "[", "]", transform = ::canonicalJson)
  is JsonPrimitive -> value.toString()
}

private fun readMcpResponse(response: Response, id: Int): JsonObject {
  val source = response.body.source()
  val limit = 262_144L
  fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
  fun matches(value: JsonObject) = value["id"]?.jsonPrimitive?.intOrNull == id &&
    value["jsonrpc"]?.jsonPrimitive?.content == "2.0"
  return when (response.body.contentType()?.subtype) {
    "json" -> {
      require(!source.request(limit + 1))
      parse(source.readUtf8()).also { require(matches(it)) }
    }
    "event-stream" -> {
      var remaining = limit
      val data = StringBuilder()
      while (remaining > 0 && !source.exhausted()) {
        val line = source.readUtf8LineStrict(remaining - 1)
        remaining -= line.toByteArray().size + 1
        if (line.startsWith("data:")) data.appendLine(line.removePrefix("data:").removePrefix(" "))
        if (line.isEmpty() && data.isNotEmpty()) {
          val value = parse(data.toString())
          if (matches(value)) return value
          data.clear()
        }
      }
      error("远程事件流未返回所请求的结果")
    }
    else -> error("远程 MCP 响应格式不受支持")
  }
}
