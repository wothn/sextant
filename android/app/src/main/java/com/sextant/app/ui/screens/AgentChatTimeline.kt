package com.sextant.app.ui.screens

import com.sextant.app.data.AgentDraft
import com.sextant.app.data.AgentMessage
import com.sextant.app.data.AgentTraceEntry

internal fun agentStreamPreview(entries: List<AgentTraceEntry>, running: Boolean): String {
  val latest = entries.indexOfLast { it.kind == "model" }
  if (latest < 0) return ""
  val output = entries[latest]
  val previous = entries.take(latest).lastOrNull { it.kind == "model" && it.text.isNotBlank() }
    ?: return output.text
  if (output.text.isBlank()) return previous.text
  if (!running || output.status != "running" || previous.status == "completed") return output.text

  // A retry can regenerate the same prefix. Keep the visible prefix until the stream catches up.
  if (previous.text.startsWith(output.text)) return previous.text
  // Once the text diverges, switch at the first full line or a readable chunk.
  return if ('\n' in output.text || output.text.length >= minOf(96, previous.text.length)) output.text else previous.text
}

internal data class ChatPart(val text: String = "", val sticker: String? = null)

internal fun AgentMessage.displayParts(noDrafts: Boolean): List<ChatPart> {
  val parts = chatParts(noDrafts).map { ChatPart(text = it) }.toMutableList()
  if (sticker != null && role == "assistant" && noDrafts && (parts.isNotEmpty() || text.isBlank())) {
    parts.add(stickerIndex.coerceIn(0, parts.size), ChatPart(sticker = sticker))
  }
  return parts
}

internal fun AgentMessage.chatParts(noDrafts: Boolean): List<String> =
  if (role == "assistant" && noDrafts && images.isEmpty() && documents.isEmpty() && details.isEmpty() &&
    reports.isEmpty() && sources.isEmpty()) agentChatParts(text) else emptyList()

internal const val CHAT_PREVIEW_LIMIT = 184

// Blank lines are natural speech pauses only in short plain-text replies.
internal fun agentChatParts(text: String): List<String> {
  if (text.isBlank() || text.length > CHAT_PREVIEW_LIMIT || text.any { it in "*_~`#[]<>|\\$" }) return emptyList()
  val parts = text.trim().split(Regex("\\r?\\n[ \\t]*\\r?\\n")).map { it.trim() }
  return parts.takeIf { it.size <= 3 && it.all { line ->
    line.length in 1..60 && '\n' !in line && !line.startsWith("- ") && !line.startsWith("+ ") &&
      !Regex("^\\d+[.)]\\s").containsMatchIn(line) && "://" !in line
  } }.orEmpty()
}

// Receipts inform the model about committed writes. The draft itself shows their outcome.
internal fun agentVisibleMessages(messages: List<AgentMessage>) = messages.filterNot { it.role == "receipt" }

/** Keep each run's cards with its last message, including when later turns arrive. */
internal fun agentDraftsByMessage(messages: List<AgentMessage>, drafts: List<AgentDraft>): Map<String?, List<AgentDraft>> {
  val anchorByRun = messages.filter { it.runId != null }.associate { it.runId to it.id }
  // Retain legacy cards even if their originating message is absent.
  return drafts.filter { it.status != "superseded" }.groupBy { anchorByRun[it.runId] }
}
