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
  private val memory: AgentMemoryTurn? = null,
  private val freshContext: Boolean = false,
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
      // Once a change has invalidated the context, only its receipt can be sent. Keep new
      // input as a separate queued turn instead of consuming it in a discarded protocol.
      val queue = if (memory?.receipt == null) state.queue else state.queue.map {
        if (it.owner == runId && it.steer) it.copy(steer = false) else it
      }
      val steering = if (boundary) queue.filter { it.owner == runId && it.steer } else emptyList()
      ready = steering.map { chatMessage("user", it.text) }
      val reports = state.transcript.firstOrNull { it.userMessageId == userMessageId }?.reports.orEmpty()
      val turn = AgentTurnTranscript(userMessageId, runId, encoded + ready,
        state.drafts.filter { it.runId == runId && it.awaitingInput }.map { it.id }, completed && ready.isEmpty(), formatVersion = 2,
        reports = (reports + listOfNotNull(pendingReport)).distinct(),
        memoryUses = memory?.uses.orEmpty(), memoryAccess = memory?.accessVersion, freshContext = freshContext,
        memoryReceipt = memory?.receipt)
      state.copy(transcript = state.transcript.filterNot { it.userMessageId == userMessageId } + turn,
        queue = queue - steering.toSet(),
        messages = state.messages + steering.map { AgentMessage(it.id, "steering", it.text, runId, model = it.model) })
    }
    pendingReport = null
  }
}
