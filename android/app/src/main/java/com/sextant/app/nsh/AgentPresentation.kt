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

internal fun AgentConversation.presentation(limit: Int): Map<String, Any?> {
  val all = agentVisibleMessages(messages)
  val groups = agentDraftsByMessage(all, drafts)
  val visible = all.takeLast(limit)
  val events = trace.filter { it.runId == runId }
  return mapOf(
    "total" to all.size, "running" to running, "runId" to runId, "status" to status,
    "activeModel" to messages.lastOrNull { it.runId == runId && it.role == "user" }?.model,
    "awaitingDraft" to drafts.any { it.awaitingInput },
    "queue" to queue.map { item -> mapOf("id" to item.id, "text" to item.text, "model" to item.model,
      "steer" to item.steer, "active" to (running && item.owner == runId)) },
    "activity" to activity, "temporary" to temporaryMemory, "error" to error,
    "stream" to if (running || status in setOf("interrupted", "failed", "cancelled"))
      stickerPreview(agentStreamPreview(events, running), running) else "",
    "steps" to events.map { mapOf("title" to it.title, "status" to it.status,
      "summary" to it.summary, "elapsed" to it.elapsedMillis) },
    "lastUser" to all.lastOrNull { it.role == "user" || it.role == "steering" }?.takeIf { it.role == "user" }?.id,
    "messages" to visible.map { message ->
      val cards = groups[message.id].orEmpty()
      mapOf("id" to message.id, "role" to if (message.role == "steering") "user" else message.role,
        "text" to message.text, "model" to message.model, "steering" to (message.role == "steering"),
        "parts" to message.displayParts(cards.isEmpty()).map { mapOf("text" to it.text, "sticker" to it.sticker) },
        "images" to message.images, "documents" to message.documents.map { it.fields() },
        "sources" to message.sources.map { mapOf("title" to it.title, "url" to it.url) },
        "details" to message.details.map { mapOf("title" to it.title, "count" to it.count, "amount" to it.totalCents) },
        "reports" to message.reports.map { mapOf("title" to it.title, "format" to it.format.label,
          "count" to it.rowCount, "preview" to it.content.take(520)) },
        "drafts" to cards.map { it.card() })
    },
    "drafts" to groups[null].orEmpty().map { it.card() },
    "proposal" to skillProposal?.let { it.content.fields() + ("run" to it.runId) },
    "suggestions" to skillResults?.candidates.orEmpty().map { mapOf("name" to it.name, "url" to it.url) })
}
