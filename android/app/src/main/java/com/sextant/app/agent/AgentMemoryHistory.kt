package com.sextant.app.agent

import com.sextant.app.data.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal class MemoryContextChanged : IllegalStateException("本轮使用的记忆已变更，已停止发送。请重新发起请求，原聊天仍可查看。")

internal fun AgentTurnTranscript.hasMemoryTools(): Boolean = messages.any { message ->
  val part = message as? JsonObject ?: return@any false
  part.textField("name") in memoryToolNames || (part["tool_calls"] as? JsonArray).orEmpty().any {
    ((it as? JsonObject)?.get("function") as? JsonObject)?.textField("name") in memoryToolNames
  }
}

/**
 * A later reply can repeat material from any earlier tool call or reasoning block. Start a
 * clean suffix at the next user turn, keeping the complete old protocol for local viewing.
 * Never replay a partially invalidated attempt (it can contain pending writes).
 */
internal fun AgentConversation.modelHistory(latest: AgentMessage, memory: MemoryState?): AgentConversation {
  val permitted = memory?.takeUnless { temporaryMemory || it.mode == MemoryMode.OFF }
  val now = System.currentTimeMillis()
  val live = permitted?.entries.orEmpty().filter { it.usable(now) }.associateBy { it.id }
  val boundary = transcript.lastOrNull { it.freshContext }?.userMessageId
  val start = messages.indexOfFirst { it.id == boundary }.coerceAtLeast(0)
  val visible = messages.drop(start)
  val ids = visible.map { it.id }.toSet()
  val turns = transcript.filter { it.userMessageId in ids }
  val retired = permitted?.retired.orEmpty().mapTo(mutableSetOf()) { it.messageId to it.revision }
  fun invalid(turn: AgentTurnTranscript): Boolean {
    val inProgress = turn.userMessageId == latest.id && !turn.completed
    if (turn.memoryAccess != permitted?.accessVersion && (inProgress || turn.memoryUses.isNotEmpty() || turn.hasMemoryTools())) return true
    // Older tool interactions have no reliable record of the sources they exposed.
    if (turn.memoryAccess == null && turn.hasMemoryTools()) return true
    if (turn.memoryUses.any { live[it.id]?.version != it.version }) return true
    return (turn.userMessageId to turn.runId) in retired
  }
  val unsafe = turns.filter(::invalid)
  if (unsafe.any { it.userMessageId == latest.id }) throw MemoryContextChanged()
  if (unsafe.isNotEmpty()) {
    if (turns.any { it.userMessageId == latest.id }) throw MemoryContextChanged()
    return copy(messages = listOf(latest), transcript = emptyList())
  }
  return if (start == 0) this else copy(messages = visible, transcript = turns)
}
