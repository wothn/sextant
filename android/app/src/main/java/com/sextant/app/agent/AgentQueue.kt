package com.sextant.app.agent

import com.sextant.app.data.AgentConversation
import com.sextant.app.data.QueuedInput
import java.util.UUID

internal fun AgentConversation.enqueue(owner: String, text: String, steer: Boolean, selectedModel: String,
  memoryPermission: Long? = null): AgentConversation {
  require(running && runId == owner) { "回复已结束，请重新发送" }
  require(text.isNotBlank() && text.length <= 6000) { "请填写 6000 字以内的消息" }
  require(queue.size < 20) { "队列已满，请先移除部分消息" }
  require(!steer || transcript.none { it.runId == owner && it.completed }) { "当前回复已完成，请作为新消息发送" }
  val model = if (steer) messages.lastOrNull { it.runId == owner && it.role == "user" }?.model ?: selectedModel
    else selectedModel
  require(AgentModelAccess.supportsImages(model) || messages.none { it.images.isNotEmpty() }) {
    "对话包含图片，请选择支持图片的模型"
  }
  return copy(queue = queue + QueuedInput(UUID.randomUUID().toString(), text.trim(), model, owner, steer, System.currentTimeMillis(), memoryPermission))
}

internal fun AgentConversation.nextQueued(owner: String): QueuedInput? {
  if (runId != owner || status != "completed" || drafts.any { it.awaitingInput }) return null
  return queue.firstOrNull { !it.steer && it.owner == owner }
}

// New unrelated requests must not wake a queue paused by stop, failure or an approval.
internal fun AgentConversation.advanceQueue(input: QueuedInput, nextRun: String, resume: Boolean): List<QueuedInput> {
  require(!running && input in queue) { "队列已更新，请重试" }
  require(drafts.none { it.awaitingInput }) { "请先处理待确认的草稿" }
  return queue.filterNot { it.id == input.id }.map {
    if (resume || it.owner == input.owner) it.copy(owner = nextRun, steer = false) else it
  }
}
