package com.sextant.app.agent

import com.sextant.app.data.AgentWebSource
import java.net.URI
import kotlinx.serialization.json.*

internal class DeepSeekChatExtensions(private val builtInWeb: Boolean) {
  var documentIds: Map<String, String> = emptyMap()
  var onWebActivity: suspend (String) -> Unit = {}

  fun extendRequest(request: JsonObject, allowWeb: Boolean = true): JsonObject {
    val extended = request.getValue("messages").jsonArray.map { item ->
      val message = item.jsonObject
      if (message.textField("role") == "user") addDocuments(message) else message
    }
    return buildJsonObject {
      request.forEach(::put)
      put("messages", JsonArray(extended))
      if (builtInWeb && allowWeb) put("tools", buildJsonArray {
        (request["tools"] as? JsonArray)?.forEach { add(it) }
        add(buildJsonObject { put("type", "deepseek_web_search") })
        add(buildJsonObject { put("type", "deepseek_read_url") })
      })
    }
  }

  private fun addDocuments(message: JsonObject): JsonObject {
    if (documentIds.isEmpty()) return message
    val content = message["content"]
    val parts = when (content) {
      is JsonArray -> content
      is JsonPrimitive -> listOf(buildJsonObject { put("type", "text"); put("text", content) })
      else -> return message
    }
    val fileIds = mutableListOf<String>()
    val adjusted = parts.mapNotNull { part ->
      val block = part as? JsonObject ?: return@mapNotNull part
      var text = block.textField("text") ?: return@mapNotNull block
      for ((marker, id) in documentIds) {
        if (marker in text) {
          fileIds += id
          text = text.replace(marker, "")
        }
      }
      block.takeUnless { text.isBlank() }?.let { JsonObject(it + ("text" to JsonPrimitive(text.trimEnd()))) }
    }
    if (fileIds.isEmpty()) return message
    val fileParts = fileIds.map { id -> buildJsonObject { put("type", "file"); put("file_id", id) } }
    return JsonObject(message + ("content" to JsonArray(adjusted + fileParts)))
  }
}


internal fun deepSeekWebSources(messages: List<JsonObject>): List<AgentWebSource> = messages
  .filter { it.textField("role") == "assistant" }
  .flatMap { (it["annotations"] as? JsonArray).orEmpty() }
  .mapNotNull { annotation ->
    val citation = ((annotation as? JsonObject)?.get("url_citation") as? JsonObject) ?: return@mapNotNull null
    val url = citation.textField("url")?.takeIf { value ->
      val uri = runCatching { URI(value) }.getOrNull()
      uri?.scheme?.lowercase() in setOf("https", "http") && uri?.host != null && uri.userInfo == null
    } ?: return@mapNotNull null
    AgentWebSource(url, citation.textField("title")?.takeIf { it.isNotBlank() } ?: url)
  }.distinctBy { it.url }
