package com.sextant.app.agent

import kotlinx.serialization.json.*

/** Do not expose a partial tool call to Pi even when its arguments happen to be valid JSON. */
internal class DeepSeekStream(
  private val trace: AgentTraceRecorder?,
  private val activity: suspend (String) -> Unit,
) {
  private class Call {
    var id = ""
    val name = StringBuilder()
    val arguments = StringBuilder()
  }

  private val calls = sortedMapOf<Int, Call>()
  private val text = StringBuilder()
  private val thinking = StringBuilder()
  private var serverCalls: JsonArray? = null
  private var annotations: JsonArray? = null
  private var reason: String? = null

  suspend fun accept(chunk: JsonObject) {
    check(chunk["error"] !is JsonObject) { "DeepSeek 流式响应中断" }
    // Some streams end with a usage-only chunk with no choices.
    (chunk["usage"] as? JsonObject)?.let { usage ->
      fun count(key: String) = (usage[key] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }
      trace?.usage(count("prompt_tokens"), count("completion_tokens"), count("total_tokens"))
    }
    val choice = (chunk["choices"] as? JsonArray)?.firstOrNull()?.jsonObject ?: return
    val delta = choice["delta"] as? JsonObject ?: JsonObject(emptyMap())
    delta.textField("reasoning_content")?.let { thinking.append(it); trace?.reasoning(it) }
    delta.textField("content")?.let { text.append(it); trace?.text(it) }
    val event = choice["server_tool_event"] as? JsonObject
    when (event?.textField("type")) {
      "step_reasoning_done" -> thinking.clear()
      "call_started" -> {
        val action = (event["call"] as? JsonObject)?.get("action") as? JsonObject
        activity(when (action?.textField("type")) {
          "read_link", "open_page", "find_in_page" -> "正在读取网页…"
          else -> "正在联网搜索…"
        })
      }
    }
    (delta["server_tool_calls"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { serverCalls = it }
    (delta["annotations"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let { annotations = it }
    for (item in (delta["tool_calls"] as? JsonArray).orEmpty()) {
      val part = item.jsonObject
      val index = part.getValue("index").jsonPrimitive.int
      require(index in 0..127)
      val call = calls.getOrPut(index) { Call() }
      part.textField("id")?.takeIf { it.isNotEmpty() }?.let {
        check(call.id.isEmpty() || call.id == it)
        call.id = it
      }
      (part["function"] as? JsonObject)?.let { function ->
        function.textField("name")?.let(call.name::append)
        function.textField("arguments")?.let(call.arguments::append)
      }
    }
    choice.textField("finish_reason")?.let { reason = it }
  }

  fun finish(): JsonObject {
    if (calls.isEmpty()) check(reason == "stop" && text.isNotBlank()) { "未收到完整回复" }
    else {
      check(reason == "tool_calls" && calls.keys.toList() == calls.values.indices.toList())
      check(calls.values.map { it.id }.distinct().size == calls.size)
      check(calls.values.all { it.id.isNotBlank() && it.name.isNotBlank() })
    }
    return buildJsonObject {
      put("role", "assistant")
      put("content", text.toString())
      if (thinking.isNotEmpty() || serverCalls != null) put("reasoning_content", thinking.toString())
      serverCalls?.let { put("server_tool_calls", it) }
      annotations?.let { put("annotations", it) }
      if (calls.isNotEmpty()) putJsonArray("tool_calls") {
        calls.values.forEach { add(toolCall(it.id, it.name.toString(), it.arguments.toString())) }
      }
    }
  }
}
