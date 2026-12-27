package com.sextant.app.agent

import kotlinx.serialization.json.JsonObject
import com.sextant.app.data.AgentConversationStore
import com.sextant.app.data.AgentReport
import com.sextant.app.data.AgentTurnTranscript
import com.sextant.app.data.AgentMessage

/** 协议检查点和它引用的草稿一起提交；旧 attempt 无权回写。 */
internal class AgentRunSession(
  private val store: AgentConversationStore,
  private val runId: String,
  private val attemptId: String?,
  private val userMessageId: String,
  private val previous: List<JsonObject>,
) {
  // The loop checkpoints each tool before executing the next one.
  private var pendingReport: AgentReport? = null
  private var ready = emptyList<JsonObject>()

  fun takeSteering(): List<JsonObject> = ready.also { ready = emptyList() }

  fun stageReport(report: AgentReport) {
    check(pendingReport == null)
    pendingReport = report
  }

  suspend fun checkpoint(messages: List<JsonObject>, completed: Boolean) {
    val encoded = previous + messages
    // Never insert a user message between a tool call and its results. Commit the
    // queue removal, visible bubble and protocol together before polling Pi.
    val boundary = completed || (messages.lastOrNull()?.textField("role") == "tool" &&
      AgentTranscriptCodec.pendingCalls(encoded).isEmpty())
    store.update { state ->
      check(state.ownsRun(runId, attemptId)) { "任务已停止或已重试" }
      val steering = if (boundary) state.queue.filter { it.owner == runId && it.steer } else emptyList()
      ready = steering.map { chatMessage("user", it.text) }
      val reports = state.transcript.firstOrNull { it.userMessageId == userMessageId }?.reports.orEmpty()
      val turn = AgentTurnTranscript(userMessageId, runId, encoded + ready,
        state.drafts.filter { it.runId == runId && it.awaitingInput }.map { it.id }, completed && ready.isEmpty(), formatVersion = 2,
        reports = (reports + listOfNotNull(pendingReport)).distinct())
      state.copy(transcript = state.transcript.filterNot { it.userMessageId == userMessageId } + turn,
        queue = state.queue - steering.toSet(),
        messages = state.messages + steering.map { AgentMessage(it.id, "steering", it.text, runId, model = it.model) })
    }
    pendingReport = null
  }
}
