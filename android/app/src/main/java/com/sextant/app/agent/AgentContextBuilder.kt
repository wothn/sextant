package com.sextant.app.agent

import com.sextant.app.data.*
import kotlinx.serialization.json.*

internal fun JsonObject.textField(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
internal fun chatMessage(role: String, content: String) = buildJsonObject {
  put("role", role)
  put("content", content)
}

internal fun chatMessageWithContent(message: JsonObject, content: String) =
  JsonObject(message + ("content" to JsonPrimitive(content)))

internal fun toolResultMessage(id: String, name: String, output: String, failed: Boolean) = buildJsonObject {
  put("role", "tool")
  put("tool_call_id", id)
  put("content", output)
  put("name", name)
  put("isError", failed)
}

internal fun toolCall(id: String, name: String, arguments: String) = buildJsonObject {
  put("id", id)
  put("type", "function")
  putJsonObject("function") { put("name", name); put("arguments", arguments) }
}

// Version 2 stores provider messages without request credentials or image data.
internal object AgentTranscriptCodec {
  fun decode(turn: AgentTurnTranscript): List<JsonObject> = when (turn.formatVersion) {
    2 -> turn.messages.map { it.jsonObject }
    1 -> turn.messages.flatMap { legacy(it.jsonObject) }
    else -> error("对话协议版本不受支持，请升级应用")
  }

  private fun legacy(message: JsonObject): List<JsonObject> {
    val parts = message.getValue("parts").jsonArray.map { it.jsonObject }
    fun JsonObject.kind() = getValue("type").jsonPrimitive.content.substringAfterLast('.')
    fun JsonObject.field(key: String) = getValue(key).jsonPrimitive.content
    return when (message.kind()) {
      "System" -> listOf(chatMessage("system", parts.joinToString("") { it.field("text") }))
      "User" -> parts.map { part ->
        require(part.kind() == "Result")
        val output = part.getValue("parts").jsonArray.joinToString("") { it.jsonObject.field("text") }
        toolResultMessage(part.field("id"), part.field("tool"), output, part.textField("isError") == "true")
      }
      "Assistant" -> listOf(buildJsonObject {
        put("role", "assistant")
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val calls = mutableListOf<JsonObject>()
        for (part in parts) when (part.kind()) {
          "Text" -> text.append(part.field("text"))
          "Reasoning" -> (part["content"] as? JsonArray)?.forEach { reasoning.append(it.jsonPrimitive.content) }
          "Call" -> calls += toolCall(part.field("id"), part.field("tool"), part.field("args"))
          else -> error("未知历史消息片段")
        }
        put("content", text.toString())
        if (reasoning.isNotEmpty()) put("reasoning_content", reasoning.toString())
        if (calls.isNotEmpty()) put("tool_calls", JsonArray(calls))
        val web = (message["rawResponse"] as? JsonObject)?.get("sextant_deepseek_web") as? JsonObject
        for (key in listOf("server_tool_calls", "reasoning_content", "annotations")) {
          web?.get(key)?.let { put(key, it) }
        }
      })
      else -> error("未知历史消息类型")
    }
  }

  fun pendingCalls(messages: List<JsonObject>): List<JsonObject> {
    val index = messages.indexOfLast { it.textField("role") == "assistant" }
    if (index < 0) return emptyList()
    val results = messages.drop(index + 1).mapNotNull { it.textField("tool_call_id") }.toSet()
    return (messages[index]["tool_calls"] as? JsonArray).orEmpty().map { it.jsonObject }
      .filterNot { it.textField("id") in results }
  }
}

internal fun List<JsonObject>.outputs(vararg names: String) = filter {
  it.textField("role") == "tool" && it.textField("isError") != "true" && it.textField("name") in names
}.mapNotNull { it.textField("content") }

internal fun ledgerDetailsFrom(messages: List<JsonObject>): List<AgentLedgerDetail> =
  messages.outputs("show_ledger_details").mapNotNull { result ->
    runCatching {
      val output = Json.parseToJsonElement(result)
      Json.decodeFromString<AgentLedgerDetail>(if (output is JsonPrimitive) output.content else result)
    }.getOrNull()
  }.distinct()

internal class AgentContextBuilder(private val images: AgentImageStore) {
  suspend fun build(conversation: AgentConversation, documentMarkers: Map<String, String> = emptyMap()): List<JsonObject> {
    val userParts = agentMessageParts(conversation.messages, images, documentMarkers)
    val turns = conversation.transcript.associateBy { it.userMessageId }
    val recordedRuns = conversation.transcript.map { it.runId }.toSet()
    return buildList {
      for (item in conversation.messages) when (item.role) {
        "user" -> {
          add(userParts.getValue(item.id))
          turns[item.id]?.let { turn ->
            val protocol = AgentTranscriptCodec.decode(turn)
            addAll(protocol)
            if (turn.runId != conversation.runId || !conversation.running) {
              for (call in AgentTranscriptCodec.pendingCalls(protocol)) {
                add(toolResultMessage(requireNotNull(call.textField("id")),
                  requireNotNull(call.getValue("function").jsonObject.textField("name")),
                  "工具执行中断，结果未保存；请按用户最新请求重新查询或生成草稿。", true))
              }
            }
          }
        }
        // Already recorded at its exact position between model requests in the transcript.
        "steering" -> Unit
        "assistant" -> if (item.runId !in recordedRuns) {
          add(chatMessage("user", "旧版对话中的助手回复（原始工具协议已缺失，仅供参考）：${item.text}"))
        }
        else -> add(chatMessage("user", "应用操作回执：${item.text}"))
      }
    }
  }
}
