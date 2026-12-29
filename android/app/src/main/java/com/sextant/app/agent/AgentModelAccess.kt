package com.sextant.app.agent

import com.sextant.app.data.AgentReasoning
import com.sextant.app.data.AgentCatalogModel
import com.sextant.app.data.AgentSettings
import com.sextant.app.data.AgentWebMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.utils.io.*
import java.io.Closeable
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*

private val modelCatalogJson = Json { ignoreUnknownKeys = true }

internal suspend fun fetchDeepSeekModelCatalog(apiKey: String): List<AgentCatalogModel> =
  HttpClient(OkHttp) { followRedirects = false }.use { http ->
    withTimeoutOrNull(15_000) {
      val response = http.get("https://api.deepseek.com/models") { bearerAuth(apiKey) }
      check(response.status.value != 401 && response.status.value != 403) { "DeepSeek API Key 无效或没有权限" }
      check(response.status.value == 200) { "同步模型失败（HTTP ${response.status.value}）" }
      val catalog = modelCatalogJson.decodeFromString<DeepSeekModelCatalog>(response.bodyAsText())
      catalog.data.distinctBy { it.id }.filter { it.id.isNotBlank() && it.id.length <= 100 }
    } ?: error("同步模型超时，请重试")
  }

@kotlinx.serialization.Serializable
private data class DeepSeekModelCatalog(val data: List<AgentCatalogModel>)

internal fun connectModel(settings: AgentSettings) =
  AgentModelAccess(settings.apiKey, standaloneSearch = settings.webMode == AgentWebMode.STANDALONE)

internal class AgentModelAccess(
  private val apiKey: String,
  private val http: HttpClient = HttpClient(OkHttp) {
    followRedirects = false
    install(HttpTimeout) {
      connectTimeoutMillis = 30_000
      socketTimeoutMillis = 180_000
    }
  },
  standaloneSearch: Boolean = false,
) : Closeable {
  val standaloneWeb = if (standaloneSearch) DeepSeekStandaloneWeb(apiKey, http) else null
  private val extensions = DeepSeekChatExtensions(builtInWeb = !standaloneSearch)

  fun configureExtensions(documentIds: Map<String, String>, onWebActivity: suspend (String) -> Unit) {
    extensions.documentIds = documentIds
    extensions.onWebActivity = onWebActivity
  }

  private suspend fun request(body: JsonObject) = http.preparePost("https://api.deepseek.com/chat/completions") {
    bearerAuth(apiKey)
    contentType(ContentType.Application.Json)
    setBody(body.toString())
  }

  suspend fun title(model: String, messages: List<JsonObject>): String = request(buildJsonObject {
    put("model", model)
    put("messages", JsonArray(messages))
    put("max_tokens", 80)
    putJsonObject("thinking") { put("type", "disabled") }
  }).execute { response ->
    check(response.status.value == 200) { "标题生成失败" }
    val choice = Json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("choices").jsonArray.first().jsonObject
    choice.getValue("message").jsonObject.textField("content").orEmpty()
  }

  suspend fun stream(
    model: String, messages: List<JsonObject>, tools: List<JsonObject>,
    reasoning: AgentReasoning = AgentReasoning.DEFAULT, trace: AgentTraceRecorder? = null, allowBuiltInWeb: Boolean = true,
  ): JsonObject {
    val extended = supportsExtendedChat(model)
    val body = buildJsonObject {
      put("model", model)
      put("stream", true)
      put("max_tokens", 4096)
      putJsonArray("messages") {
        messages.forEach { message ->
          val fields = when (message.textField("role")) {
            "tool" -> message - "name" - "isError"
            "assistant" -> if (extended) message else message - "server_tool_calls" - "annotations"
            else -> message
          }
          add(JsonObject(fields))
        }
      }
      if (tools.isNotEmpty()) putJsonArray("tools") {
        tools.forEach { tool -> addJsonObject { put("type", "function"); put("function", tool) } }
      }
      if (reasoning != AgentReasoning.DEFAULT) {
        val enabled = reasoning != AgentReasoning.DISABLED
        putJsonObject("thinking") { put("type", if (enabled) "enabled" else "disabled") }
        if (enabled) put("reasoning_effort", reasoning.name.lowercase())
      }
    }
    val outgoing = if (extended) extensions.extendRequest(body, allowBuiltInWeb) else body
    return request(outgoing).execute { response ->
      check(response.status.value == 200) { "DeepSeek HTTP ${response.status.value}" }
      val channel = response.bodyAsChannel()
      val reply = DeepSeekStream(trace, extensions.onWebActivity)
      while (true) {
        val line = channel.readLine() ?: break
        if (!line.startsWith("data:")) continue
        val data = line.substring(5).trim()
        if (data == "[DONE]") break
        if (data.isNotEmpty()) reply.accept(Json.parseToJsonElement(data).jsonObject)
      }
      reply.finish()
    }
  }

  override fun close() = http.close()

  companion object {
    fun supportsImages(model: String): Boolean = model != "deepseek-v4-pro"
    fun supportsExtendedChat(model: String): Boolean = model == "deepseek-flash"
  }
}
