package com.sextant.app

import com.sextant.app.data.AgentDraft
import com.sextant.app.data.AgentMessage
import com.sextant.app.data.AgentTraceEntry
import com.sextant.app.ui.screens.agentDraftsByMessage
import com.sextant.app.ui.screens.agentStreamPreview
import com.sextant.app.ui.screens.agentVisibleMessages
import com.sextant.app.ui.screens.chatParts
import com.sextant.app.ui.screens.displayParts
import com.sextant.app.agent.extractSticker
import com.sextant.app.agent.stickerPreview
import com.sextant.app.agent.agentStickers
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AgentChatTimelineTest {
  @Test fun stickersKeepOrderAcrossHistoryAndNeverEnterSpeech() {
    fun parse(text: String) = AgentMessage("a", "assistant", text).extractSticker(false)
    assertEquals(16, agentStickers.size)
    agentStickers.keys.forEach { name ->
      val tag = "【表情：$name】"
      val only = parse(tag)
      assertEquals("", only.text)
      assertEquals(name, only.displayParts(true).single().sticker)
      val last = parse("辛苦了。\n\n$tag")
      assertEquals("辛苦了。", last.text)
      assertEquals(name, Json.decodeFromString<AgentMessage>(Json.encodeToString(last)).displayParts(true).last().sticker)
      assertEquals(name, parse("$tag\n\n您好").displayParts(true).first().sticker)
      assertEquals(1, parse("$tag\n\n$tag").displayParts(true).size)
      tag.indices.forEach { assertEquals("", stickerPreview(tag.take(it + 1), true)) }
    }
    assertEquals("你好", parse("【表情：未知】\n\n你好").text)
    val draft = AgentMessage("a", "assistant", "请确认\n\n【表情：收到】").extractSticker(true)
    assertEquals("请确认", draft.text)
    assertEquals(null, draft.sticker)
  }

  @Test fun onlyShortPlainChatUsesBubbles() {
    val reply = AgentMessage("a", "assistant", "到家了？\n\n  辛苦啦。\n\n早点休息。", "r")
    assertEquals(listOf("到家了？", "辛苦啦。", "早点休息。"), reply.chatParts(true))
    assertEquals(emptyList<String>(), reply.chatParts(false))
    assertEquals(listOf("好。"), reply.copy(text = "好。").chatParts(true))
    listOf("一\n二", "a\n\nb\n\nc\n\nd", "备注\n\n- 列表", "**重点**", "字".repeat(61),
      "https://example.com", "1. 第一项", "```code```").forEach {
      assertEquals(it, emptyList<String>(), reply.copy(text = it).chatParts(true))
    }
  }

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
