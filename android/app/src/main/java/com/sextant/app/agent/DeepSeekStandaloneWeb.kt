package com.sextant.app.agent

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import com.sextant.app.data.AgentWebSource
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

internal const val PUBLIC_WEB_SEARCH = "search_public_web"
internal const val PUBLIC_WEB_FETCH = "fetch_public_page"

@Serializable
internal data class WebSearchArgs(val query: String)

@Serializable
internal data class WebFetchArgs(val url: String)

internal class DeepSeekStandaloneWeb(private val apiKey: String, private val http: HttpClient) {
  suspend fun search(query: String): String {
    val clean = query.trim()
    require(clean.isNotEmpty() && clean.codePointCount(0, clean.length) <= 128) { "搜索词须为 1–128 个字符" }
    val body = request("search", buildJsonObject {
      put("query", clean)
      put("count", 5)
    })
    val results = body["results"] as? JsonArray ?: error("搜索服务返回格式异常")
    return buildJsonObject {
      put("results", buildJsonArray {
        results.take(5).filterIsInstance<JsonObject>().forEach { result ->
          val url = result.webText("url")?.takeIf(::isWebUrl) ?: return@forEach
          add(buildJsonObject {
            put("url", url)
            put("title", result.webText("title").orEmpty().take(300))
            put("summary", (result.webText("summary")?.takeIf { it.isNotBlank() } ?: result.webText("snippet")).orEmpty().take(1000))
            result.webText("date")?.let { put("date", it.take(64)) }
          })
        }
      })
    }.toString()
  }

  suspend fun fetch(url: String): String {
    val clean = url.trim()
    require(isWebUrl(clean)) { "请输入不含登录信息的公开 HTTP(S) 链接" }
    val body = request("fetch", buildJsonObject { put("url", clean) })
    val content = body.webText("content")?.takeIf { it.isNotBlank() } ?: error("网页没有可读取的内容")
    return buildJsonObject {
      put("url", clean)
      put("title", body.webText("title").orEmpty().take(300))
      put("content", content.take(10_000))
      put("truncated", content.length > 10_000)
    }.toString()
  }

  private suspend fun request(endpoint: String, body: JsonObject): JsonObject = try {
    withTimeoutOrNull(30_000) {
      val response = http.post("https://api.deepseek.com/v1/tools/$endpoint") {
        bearerAuth(apiKey)
        contentType(ContentType.Application.Json)
        setBody(body.toString())
      }
      when (response.status.value) {
        200 -> (Json.parseToJsonElement(response.bodyAsText()) as? JsonObject) ?: error("联网服务返回格式异常")
        401 -> error("DeepSeek API Key 无效")
        402 -> error("DeepSeek 账户余额不足")
        403, 404 -> error("DeepSeek 无法读取该网页（HTTP ${response.status.value}）")
        429 -> error("联网请求过于频繁，请稍后重试")
        else -> error("DeepSeek 联网请求失败（HTTP ${response.status.value}）")
      }
    } ?: error("DeepSeek 联网请求超时")
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (_: IOException) {
    error("无法连接 DeepSeek 联网服务")
  } catch (_: SerializationException) {
    error("联网服务返回格式异常")
  }
}

internal fun standaloneWebSources(messages: List<Message>): List<AgentWebSource> = messages.flatMap { it.parts }
  .filterIsInstance<MessagePart.Tool.Result>()
  .filter { !it.isError && it.tool in setOf(PUBLIC_WEB_SEARCH, PUBLIC_WEB_FETCH) }
  .flatMap { result ->
    val output = runCatching {
      val raw = Json.parseToJsonElement(result.output)
      (if (raw is JsonPrimitive) Json.parseToJsonElement(raw.content) else raw) as? JsonObject
    }.getOrNull() ?: return@flatMap emptyList()
    val entries = if (result.tool == PUBLIC_WEB_SEARCH) (output["results"] as? JsonArray).orEmpty() else listOf(output)
    entries.filterIsInstance<JsonObject>().mapNotNull { entry ->
      val url = entry.webText("url")?.takeIf(::isWebUrl) ?: return@mapNotNull null
      AgentWebSource(url, entry.webText("title")?.takeIf { it.isNotBlank() } ?: url)
    }
  }.distinctBy { it.url }

private fun JsonObject.webText(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

private fun isWebUrl(value: String): Boolean {
  if (value.length !in 1..8192) return false
  val uri = runCatching { URI(value) }.getOrNull() ?: return false
  return uri.scheme?.lowercase() in setOf("http", "https") && uri.host != null && uri.rawUserInfo == null
}
