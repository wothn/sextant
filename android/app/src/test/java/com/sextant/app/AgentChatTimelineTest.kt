package com.sextant.app

import com.sextant.app.data.AgentDraft
import com.sextant.app.data.AgentMessage
import com.sextant.app.data.AgentTraceEntry
import com.sextant.app.ui.screens.agentDraftsByMessage
import com.sextant.app.ui.screens.agentStreamPreview
import com.sextant.app.ui.screens.agentVisibleMessages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AgentChatTimelineTest {
  @Test fun retryKeepsVisibleTextWhileTheNewStreamCatchesUp() {
    val old = AgentTraceEntry("old", "run", "model", "DeepSeek", status = "cancelled", text = "已经生成的第一段")
    val retry = AgentTraceEntry("retry", "run", "model", "DeepSeek")
    assertEquals(old.text, agentStreamPreview(listOf(old, retry), running = true))
    assertEquals(old.text, agentStreamPreview(listOf(old, retry.copy(text = "已经生成")), running = true))
    assertEquals(old.text, agentStreamPreview(listOf(old, retry.copy(text = "重")), running = true))
    assertEquals("全新的回复\n", agentStreamPreview(listOf(old, retry.copy(text = "全新的回复\n")), running = true))
    assertEquals("已经生成的第一段和后续", agentStreamPreview(
      listOf(old, retry.copy(text = "已经生成的第一段和后续")), running = true))
    assertEquals("重试完成", agentStreamPreview(listOf(old, retry.copy(status = "completed", text = "重试完成")), running = true))
  }

  private fun draft(id: String, run: String, status: String = "pending") =
    AgentDraft(id, run, "update", "transaction-$id", status = status)

  @Test fun confirmedCardStaysWithItsReplyWithoutAnExtraReceipt() {
    val first = draft("first", "run-1", "applied")
    val second = draft("second", "run-2")
    val messages = listOf(
      AgentMessage("user-1", "user", "修改", "run-1"),
      AgentMessage("answer-1", "assistant", "请确认", "run-1"),
      AgentMessage("receipt", "receipt", "已保存修改"),
      AgentMessage("user-2", "user", "再记一笔", "run-2"),
      AgentMessage("answer-2", "assistant", "请确认", "run-2"),
    )
    val visible = agentVisibleMessages(messages)
    val cards = agentDraftsByMessage(visible, listOf(first, second))
    val timeline = visible.flatMap { message -> listOf(message.id) + cards[message.id].orEmpty().map { it.id } }
    assertEquals(listOf("user-1", "answer-1", "first", "user-2", "answer-2", "second"), timeline)
  }

  @Test fun runningAndUndoCardsStayWithTheirRunInDraftOrder() {
    val original = draft("original", "run-1", "undo_prepared")
    val inverse = draft("inverse", "run-1")
    val pending = draft("pending", "run-2")
    val messages = listOf(
      AgentMessage("answer-1", "assistant", "完成", "run-1"),
      AgentMessage("user-2", "user", "记一笔", "run-2"),
    )
    val cards = agentDraftsByMessage(messages, listOf(original, pending, inverse))
    assertEquals(listOf(original, inverse), cards["answer-1"])
    assertEquals(listOf(pending), cards["user-2"])
  }

  @Test fun legacyCardsAreRetainedAndSupersededCardsHidden() {
    val legacy = draft("legacy", "missing-run", "rejected")
    val superseded = draft("superseded", "missing-run", "superseded")
    val cards = agentDraftsByMessage(emptyList(), listOf(legacy, superseded))
    assertEquals(listOf(legacy), cards[null])
    assertFalse(cards.values.flatten().contains(superseded))
  }
}
