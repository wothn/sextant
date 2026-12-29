package com.sextant.app.nsh

import com.sextant.app.data.*
import com.sextant.app.agent.stickerPreview
import com.sextant.app.ui.screens.agentDraftsByMessage
import com.sextant.app.ui.screens.agentStreamPreview
import com.sextant.app.ui.screens.agentVisibleMessages
import com.sextant.app.ui.screens.displayParts

// Explicit projections keep credentials, transcripts, tool arguments, hidden receipts,
// storage paths and recovery snapshots out of the application UI.
internal fun AgentSettings.availableModels() =
  (listOf("deepseek-flash", "deepseek-v4-pro") + modelCatalog.map { it.id } + customModels + model).distinct()

internal fun AgentSettings.publicSettings() = mapOf(
  "configured" to apiKey.isNotBlank(), "model" to model, "reasoning" to reasoning.name,
  "webMode" to webMode.name, "script" to scriptEnabled,
  "models" to availableModels(),
  "servers" to remoteServers.map { mapOf("id" to it.id, "name" to it.name, "endpoint" to it.endpoint,
    "configured" to it.token.isNotBlank(), "enabled" to it.enabled) },
  "skills" to customSkills.map { it.content.fields() + mapOf("id" to it.id, "enabled" to it.enabled, "url" to it.sourceUrl) }
)

internal fun AgentSkillContent.fields() = mapOf("name" to name, "description" to description, "instructions" to instructions)

internal fun AgentDocument.fields() = mapOf("id" to id, "name" to name, "local" to localAnalysis,
  "canUseLocal" to supportsLocalAnalysis)

private fun AgentDraft.card(): Map<String, Any?> {
  val prior = before.takeIf { action == "delete" }
  return mapOf("id" to id, "action" to action, "type" to (prior?.type?.storageValue() ?: type),
    "amount" to (prior?.amountCents ?: amountCents), "category" to (prior?.categoryId ?: categoryId),
    "payment" to (prior?.paymentMethodId ?: paymentMethodId), "date" to (prior?.transactionDate ?: transactionDate),
    "description" to (prior?.description ?: description), "status" to status, "result" to result,
    "management" to (management != null), "theme" to themeValue, "previous" to before?.let {
      mapOf("amount" to it.amountCents, "category" to it.categoryId, "description" to it.description)
    })
}

internal typealias AgentFields = Map<String, Any?>

// Never expose raw tool inputs, results or a second copy of the model response.
internal data class AgentProcess(
  val id: String, val elapsed: Long, val thinking: Boolean, val steps: List<AgentFields>?,
) {
  fun fields() = mapOf("id" to id, "elapsed" to elapsed, "thinking" to thinking, "steps" to steps)
}

private fun List<AgentTraceEntry>.process(expanded: Boolean): AgentProcess? {
  val entries = filter { it.kind == "tool" || it.kind == "model" && (it.reasoning.isNotBlank() || it.summary.isNotBlank() ||
    it.totalTokens != null || it.inputTokens != null || it.outputTokens != null) }
  if (entries.isEmpty()) return null
  return AgentProcess(
    id = first().runId, elapsed = sumOf { it.elapsedMillis },
    thinking = entries.any { it.kind == "model" && it.reasoning.isNotBlank() },
    steps = if (!expanded) null else entries.map { entry ->
      mapOf("id" to entry.id, "status" to entry.status, "summary" to entry.summary,
        "tool" to entry.title.takeIf { entry.kind == "tool" },
        "reasoning" to entry.reasoning.takeIf { entry.kind == "model" },
        "elapsed" to entry.elapsedMillis, "truncated" to entry.truncated,
        "inputTokens" to entry.inputTokens, "outputTokens" to entry.outputTokens, "totalTokens" to entry.totalTokens)
    })
}

// AgentTraceRecorder updates only the owning run. Keep its process separate so
// publishing a token doesn't rebuild history, split bubbles or copy report previews.
internal class AgentWindow(conversation: AgentConversation, limit: Int, val expanded: Map<String, Boolean>) {
  private val messages = conversation.messages
  private val drafts = conversation.drafts
  private val runId = conversation.runId
  val anchor: String?
  val rows: Map<String, AgentFields>
  val fields: AgentFields

  init {
    val all = agentVisibleMessages(messages)
    val groups = agentDraftsByMessage(all, drafts)
    val visible = all.takeLast(limit)
    val byRun = conversation.trace.groupBy { it.runId }
    val memoryRuns = conversation.transcript.filter { turn ->
      turn.memoryUses.any { it.via == "background" || it.via == "recall" }
    }.map { it.runId }.toSet()
    val freshStarts = conversation.transcript.filter { it.freshContext }.mapTo(mutableSetOf()) { it.userMessageId }
    // A turn's process follows its last visible message, including steering.
    val lastByRun = visible.associateBy { it.runId }
    anchor = runId?.let { lastByRun[it]?.id }
    fields = mapOf("total" to all.size,
      "activeModel" to messages.lastOrNull { it.runId == runId && it.role == "user" }?.model,
      "awaitingDraft" to drafts.any { it.awaitingInput },
      "lastUser" to all.lastOrNull { it.role == "user" || it.role == "steering" }?.takeIf { it.role == "user" }?.id,
      "drafts" to groups[null].orEmpty().map { it.card() })
    rows = visible.associate { message ->
      val cards = groups[message.id].orEmpty()
      val process = message.runId?.takeIf { it != runId && lastByRun[it] === message }?.let { run ->
        byRun[run]?.process(expanded[run] == true)
      }
      message.id to mapOf("id" to message.id, "role" to if (message.role == "steering") "user" else message.role,
        "text" to message.text, "model" to message.model, "steering" to (message.role == "steering"),
        "process" to process?.fields(), "hasMemory" to (message.role == "assistant" && message.runId in memoryRuns),
        "freshContext" to (message.id in freshStarts),
        "parts" to message.displayParts(cards.isEmpty()).map { mapOf("text" to it.text, "sticker" to it.sticker) },
        "images" to message.images, "documents" to message.documents.map { it.fields() },
        "sources" to message.sources.map { mapOf("title" to it.title, "url" to it.url) },
        "details" to message.details.map { mapOf("title" to it.title, "count" to it.count, "amount" to it.totalCents) },
        "reports" to message.reports.map { mapOf("title" to it.title, "format" to it.format.label,
          "count" to it.rowCount, "preview" to it.content.take(520)) },
        "drafts" to cards.map { it.card() })
    }
  }

  fun matches(next: AgentConversation) =
    messages === next.messages && drafts === next.drafts && runId == next.runId
}

internal class AgentFrame(conversation: AgentConversation, val window: AgentWindow, extras: AgentFields) {
  val process: AgentProcess?
  val stream: String
  val fields: AgentFields

  init {
    with(conversation) {
      val current = trace.filter { it.runId == runId }
      process = if (window.anchor == null) null else current.process(window.expanded[runId] ?: running)
      stream = if (running || status in setOf("interrupted", "failed", "cancelled"))
        stickerPreview(agentStreamPreview(current, running), running) else ""
      fields = window.fields + mapOf(
        "running" to running, "runId" to runId, "status" to status,
        "queue" to queue.map { item -> mapOf("id" to item.id, "text" to item.text, "model" to item.model,
          "steer" to item.steer, "active" to (running && item.owner == runId)) },
        "activity" to activity, "temporary" to temporaryMemory, "error" to error,
        "proposal" to skillProposal?.let { it.content.fields() + ("run" to it.runId) },
        "suggestions" to skillResults?.candidates.orEmpty().map { mapOf("name" to it.name, "url" to it.url) }
      ) + extras
    }
  }

  fun row(id: String): AgentFields {
    val row = window.rows.getValue(id)
    return if (id == window.anchor && process != null) row + ("process" to process.fields()) else row
  }

  fun snapshot() = fields + mapOf("stream" to stream, "messages" to window.rows.keys.map(::row))
}

internal fun AgentConversation.presentation(limit: Int, expanded: Map<String, Boolean> = emptyMap()): AgentFields =
  AgentFrame(this, AgentWindow(this, limit, expanded), emptyMap()).snapshot()
