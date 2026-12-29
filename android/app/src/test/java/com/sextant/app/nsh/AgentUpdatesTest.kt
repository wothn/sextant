package com.sextant.app.nsh

import com.sextant.app.data.*
import org.junit.Assert.*
import org.junit.Test

class AgentUpdatesTest {
  private val events = mutableListOf<Pair<String, Any?>>()
  private val updates = AgentUpdates { name, value -> events.add(name to value) }
  private val chat = mapOf("id" to "chat")
  private val question = AgentMessage("q", "user", "本月呢？", "run")
  private val model = AgentTraceEntry("step", "run", "model", "模型")
  private val running = AgentConversation(runId = "run", status = "running", messages = listOf(question))

  private fun publish(state: AgentConversation, extras: AgentFields = chat): Map<*, *> {
    updates.publish(state, extras)
    val (name, payload) = events.single()
    events.clear()
    assertEquals("agentDelta", name)
    assertFalse(payload.toString().contains("hidden-"))
    return payload as Map<*, *>
  }

  private fun Map<*, *>.rows(key: String = "messages") = (get(key) as List<*>).filterIsInstance<Map<*, *>>()

  @Test fun growingAnswerSendsOnlyNewTextRegardlessOfHistoryLength() {
    val history = List(120) { AgentMessage("old$it", "assistant", "旧回复$it", "past$it", sticker = "递茶") }
    val state = running.copy(messages = history + question, trace = listOf(model.copy(text = "本月")))
    val first = updates.watch(state, chat, 40, emptyMap())
    assertEquals(1L, first["revision"])
    assertEquals(121, first["total"])
    assertEquals(40, first.rows().size)
    assertEquals("old81", first.rows().first()["id"])
    assertEquals("本月", first["stream"])
    updates.publish(state, chat)
    updates.publish(state.copy(trace = listOf(model.copy(text = "本月\n【表情：递"))), chat)
    assertTrue(events.isEmpty())
    val next = state.copy(trace = listOf(model.copy(text = "本月共 20 元")))
    assertEquals(mapOf("id" to "chat", "revision" to 2L, "append" to "共 20 元"), publish(next))
    assertEquals(80, updates.watch(next, chat, 80, emptyMap()).rows().size)
    assertEquals(4L, publish(next.copy(activity = "汇总中"))["revision"])
  }

  @Test fun retriesKeepTheOldPrefixUntilTheReplacementIsReadable() {
    val attempt = model.copy(text = "本月午餐有两笔", status = "failed")
    val retry = model.copy(id = "next", text = "本月")
    val state = running.copy(trace = listOf(attempt))
    updates.watch(state, chat, 40, emptyMap())
    updates.publish(state.copy(trace = listOf(attempt, retry)), chat)
    assertTrue(events.isEmpty())
    val replacement = state.copy(trace = listOf(attempt, retry.copy(text = "本月午餐有三笔")))
    assertEquals(mapOf("id" to "chat", "revision" to 2L, "stream" to "本月午餐有三笔"), publish(replacement))
    val stopped = publish(replacement.copy(status = "cancelled"))
    assertFalse(stopped.containsKey("stream"))
    assertEquals(false, (stopped["fields"] as Map<*, *>)["running"])
  }

  @Test fun expandedReasoningAndToolStepsAreIncrementalAndPrivate() {
    val start = model.copy(reasoning = "先汇总", text = "本月")
    val state = running.copy(trace = listOf(start))
    updates.watch(state, chat, 40, emptyMap())
    val tool = AgentTraceEntry("query", "run", "tool", "query_ledger", summary = "匹配两笔",
      arguments = "hidden-query", result = "hidden-result", reasoning = "hidden-tool")
    val next = state.copy(trace = listOf(start.copy(reasoning = "先汇总再核对", elapsedMillis = 120), tool))
    val delta = publish(next)
    assertEquals(setOf("id", "revision", "process"), delta.keys)
    val process = delta["process"] as Map<*, *>
    assertEquals("q", process["messageId"])
    assertEquals(120L, process["elapsed"])
    val steps = process.rows("steps")
    assertEquals("再核对", steps.first()["append"])
    assertFalse(steps.first().containsKey("reasoning"))
    assertEquals("匹配两笔", steps.last()["summary"])
    val finished = next.copy(trace = listOf(next.trace.first(), tool.copy(status = "completed", elapsedMillis = 30)))
    val change = publish(finished)["process"] as Map<*, *>
    assertEquals("query", change.rows("steps").single()["id"])
    updates.watch(finished, chat, 40, mapOf("run" to false))
    val collapsed = publish(finished.copy(trace = listOf(start.copy(reasoning = "hidden-thought"), tool)))
    assertTrue((collapsed["process"] as Map<*, *>).rows("steps").isEmpty())
  }

  @Test fun steeringAndCompletionMoveTheProcessAndClearThePreviewAtomically() {
    val previous = AgentMessage("old", "assistant", "上月报告", "last", sticker = "收到")
    val state = running.copy(messages = listOf(previous, question), trace = listOf(model.copy(reasoning = "分析", text = "预览")))
    updates.watch(state, chat, 40, emptyMap())
    val steered = state.copy(messages = state.messages + AgentMessage("s", "steering", "只看餐饮", "run"))
    val movement = publish(steered)
    assertEquals(listOf("q", "s"), movement.rows().map { it["id"] })
    assertNull(movement.rows().first()["process"])
    assertNotNull(movement.rows().last()["process"])
    val saved = steered.copy(status = "completed", messages = steered.messages +
      AgentMessage("a", "assistant", "共 20 元", "run", sticker = "递茶") + AgentMessage("r", "receipt", "hidden-receipt", "run"))
    val done = publish(saved)
    assertEquals("", done["stream"])
    assertEquals(listOf("old", "q", "s", "a"), done["order"])
    assertEquals(listOf("s", "a"), done.rows().map { it["id"] })
    assertNull(done.rows().first()["process"])
    assertNull((done.rows().last()["process"] as Map<*, *>)["steps"])
    assertEquals("递茶", done.rows().last().rows("parts").first()["sticker"])
    val edited = publish(running.copy(runId = "new", messages = listOf(previous, question.copy(text = "只看早餐", runId = "new"))))
    assertEquals(listOf("old", "q"), edited["order"])
    assertEquals("只看早餐", edited.rows().single()["text"])
  }

  @Test fun draftsUpdateOneRowAndNullableControlsCanBeCleared() {
    val draft = AgentDraft("d", "run", "create", "txn", amountCents = 2000, managementSnapshot = "hidden-before")
    val state = running.copy(status = "completed", drafts = listOf(draft))
    val initial = chat + mapOf("speaking" to "a", "approval" to mapOf("id" to "request"))
    updates.watch(state, initial, 40, emptyMap())
    val applied = state.copy(drafts = listOf(draft.copy(status = "applied")))
    val delta = publish(applied, chat + mapOf("speaking" to null, "approval" to null))
    assertEquals(mapOf("awaitingDraft" to false, "speaking" to null, "approval" to null), delta["fields"])
    assertFalse(delta.containsKey("order"))
    assertEquals("applied", delta.rows().single().rows("drafts").single()["status"])
  }

  @Test fun switchingConversationsAndClosingReleaseTheWatchedWindow() {
    val other = mapOf("id" to "other")
    updates.watch(running, chat, 40, emptyMap())
    updates.publish(AgentConversation(), other)
    assertEquals("agentChanged" to null, events.single())
    events.clear()
    val second = updates.watch(AgentConversation(), other, 40, emptyMap())
    assertEquals(2L, second["revision"])
    assertTrue(second.rows().isEmpty())
    updates.close()
    updates.publish(running, other)
    assertEquals("agentChanged" to null, events.single())
  }
}
