package com.sextant.app.agent

import com.sextant.app.data.AgentDocument
import kotlinx.serialization.json.*

/** Only the files explicitly attached to the current turn enter the callable workspace. */
internal class AgentTurnTools(
  attachments: List<AgentDocument>,
  private val readAttachment: suspend (AgentDocument) -> String,
  private val query: suspend (String) -> String,
) {
  private val files = attachments.filter { it.localAnalysis }.associateBy { it.id }

  suspend fun readFile(id: String): JsonObject {
    val document = requireNotNull(files[id]) { "本轮未授权该附件" }
    return buildJsonObject {
      put("name", document.name)
      put("text", readAttachment(document))
    }
  }

  suspend fun queryLedger(sql: String): JsonObject = Json.parseToJsonElement(query(sql)).jsonObject

  fun listFiles(): JsonArray = buildJsonArray {
    files.values.forEach { document ->
      add(buildJsonObject { put("id", document.id); put("name", document.name) })
    }
  }

  suspend fun dispatch(name: String, argument: String): JsonElement = when (name) {
    "query_ledger" -> queryLedger(argument)
    "read_file" -> readFile(argument)
    "list_workspace" -> listFiles()
    else -> error("脚本无权调用该工具")
  }
}
