package com.sextant.app.nsh

import com.sextant.app.data.AgentConversation

/** One subscription per chat view. Only diff the same public values used by a snapshot. */
internal class AgentUpdates(private val emit: (String, Any?) -> Unit) {
  private var frame: AgentFrame? = null
  private var limit = 0
  private var revision = 0L

  fun watch(conversation: AgentConversation, extras: AgentFields, limit: Int, expanded: Map<String, Boolean>): AgentFields {
    this.limit = limit
    val next = AgentFrame(conversation, AgentWindow(conversation, limit, expanded), extras)
    frame = next
    return next.snapshot() + ("revision" to ++revision)
  }

  fun close() { frame = null }

  fun publish(conversation: AgentConversation, extras: AgentFields) {
    val previous = frame
    if (previous == null || previous.fields["id"] != extras["id"]) {
      close()
      emit("agentChanged", null)
      return
    }
    val window = previous.window.takeIf { it.matches(conversation) }
      ?: AgentWindow(conversation, limit, previous.window.expanded)
    val next = AgentFrame(conversation, window, extras)
    frame = next
    val delta = next.changes(previous)
    if (delta.isNotEmpty()) emit("agentDelta", delta + mapOf("id" to extras["id"], "revision" to ++revision))
  }
}

private fun AgentFrame.changes(old: AgentFrame): AgentFields = buildMap {
  val changed = fields.filter { (key, value) -> value != old.fields[key] }
  if (changed.isNotEmpty()) put("fields", changed)
  if (stream != old.stream) {
    // Retries and sticker filtering can shorten or replace an already visible prefix.
    if (fields["runId"] == old.fields["runId"] && stream.startsWith(old.stream))
      put("append", stream.substring(old.stream.length))
    else put("stream", stream)
  }
  if (window !== old.window) {
    // Answer commit, steering, editing and draft decisions can move a process or
    // remove rows. Deliver the new order and the changed rows in the same event.
    val ids = window.rows.keys.toList()
    if (ids != old.window.rows.keys.toList()) put("order", ids)
    val rows = ids.mapNotNull { id ->
      row(id).takeIf { id !in old.window.rows || it != old.row(id) }
    }
    if (rows.isNotEmpty()) put("messages", rows)
  } else if (process != old.process) {
    val anchor = requireNotNull(window.anchor)
    val patch = process?.delta(old.process)
    if (patch == null) put("messages", listOf(row(anchor)))
    else put("process", patch + ("messageId" to anchor))
  }
}

// A new or re-anchored process is sent with its message. While it grows, append
// steps by ID and send only the new reasoning text, even when elapsed time changes.
private fun AgentProcess.delta(old: AgentProcess?): AgentFields? {
  if (old == null || old.id != id || (old.steps == null) != (steps == null)) return null
  val before = old.steps.orEmpty()
  val after = steps.orEmpty()
  if (before.size > after.size || before.indices.any { before[it]["id"] != after[it]["id"] }) return null
  val changes = after.mapIndexedNotNull { index, step ->
    val prior = before.getOrNull(index) ?: return@mapIndexedNotNull step
    if (prior == step) return@mapIndexedNotNull null
    val nextText = step["reasoning"] as? String
    val lastText = prior["reasoning"] as? String
    if (nextText != null && lastText != null && nextText.startsWith(lastText))
      (step - "reasoning") + ("append" to nextText.substring(lastText.length))
    else step
  }
  return mapOf("id" to id, "thinking" to thinking, "elapsed" to elapsed, "steps" to changes)
}
