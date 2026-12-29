package com.sextant.app

import com.sextant.app.agent.*
import com.sextant.app.data.*
import com.sextant.app.nsh.memoryDetails
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentMemoryBoundaryTest {
  @get:Rule val folder = TemporaryFolder()
  private val source = AgentMessage("u", "user", "我想买富士相机", "r", sentAt = 70L)
  private val memory = PersonalMemory(source.text, id = "camera", kind = "计划", time = 99L)
  private val state = MemoryState(MemoryMode.SMART, listOf(memory), accessVersion = 1)
  private val ref = AgentMemoryUse(memory.id, 1, "recall")
  private val protocol = listOf(
    buildJsonObject {
      put("role", "assistant")
      put("reasoning_content", source.text)
      putJsonArray("tool_calls") { add(toolCall("read", "recall", """{"query":"相机"}""")) }
    },
    toolResultMessage("read", "recall", source.text, false),
  )
  private val turn = AgentTurnTranscript("u", "r", protocol, formatVersion = 2,
    memoryUses = listOf(ref), memoryAccess = 1)
  private val chat = AgentConversation(messages = listOf(source), runId = "r", status = "running", transcript = listOf(turn))

  private suspend fun open() = AgentMemoryActions(AgentMemoryStore(AgentAtomicFile(folder.root.resolve("memory"))) {
    SecretKeySpec(ByteArray(32), "AES")
  }.apply { load() })

  @Test fun invalidatedRecoveryStopsBeforePendingCallsAndNewInputHasAnIntactProtocol() {
    assertEquals(chat, chat.modelHistory(source, state))
    val next = AgentMessage("n", "user", "继续", "new")
    val follow = chat.copy(messages = listOf(source, AgentMessage("a", "assistant", "重复原话", "r"), next), runId = "new")
    for (invalid in listOf(null, state.copy(entries = emptyList()), state.copy(mode = MemoryMode.OFF),
        state.copy(accessVersion = 2), state.copy(entries = listOf(memory.copy(paused = true))),
        state.copy(entries = listOf(memory.copy(expiresAt = 1))), state.copy(entries = listOf(memory.copy(version = 3))))) {
      assertTrue(runCatching { chat.modelHistory(source, invalid) }.exceptionOrNull() is MemoryContextChanged)
      val safe = follow.modelHistory(next, invalid)
      assertEquals(listOf(next), safe.messages)
      assertTrue(safe.transcript.isEmpty())
    }
    assertEquals(listOf(next), follow.copy(temporaryMemory = true).modelHistory(next, state).messages)
    val legacy = turn.copy(memoryUses = emptyList(), memoryAccess = null)
    assertEquals(listOf(next), follow.copy(transcript = listOf(legacy)).modelHistory(next, state).messages)
    assertEquals(protocol, chat.transcript.single().messages)
  }

  @Test fun detailsNeverRecoverDeletedExpiredOrReplacedTextFromSnapshots() {
    val uses = turn.copy(memoryUses = listOf(ref, ref.copy(via = "background"), ref.copy(via = "saved")))
    assertEquals(listOf("recall", "background"), uses.memoryDetails(state).map { it["via"] })
    assertTrue(memory.text in uses.memoryDetails(state).toString())
    for (invalid in listOf(state.copy(mode = MemoryMode.OFF), state.copy(entries = emptyList()),
        state.copy(entries = listOf(memory.copy(version = 2))), state.copy(entries = listOf(memory.copy(expiresAt = 1))))) {
      assertTrue(uses.memoryDetails(invalid).all { it["entry"] == null })
    }
  }

  @Test fun editedSourceDoesNotOpenAnotherRevision() = runBlocking {
    val store = AgentConversationStore(folder.root, "source")
    store.update { chat.copy(status = "completed") }
    val entry = memory.copy(origin = source.memoryOrigin(store.activeId.value, memory.text))
    assertEquals(source, store.memorySource(entry))
    store.update { it.copy(messages = listOf(source.copy(runId = "new"))) }
    assertNull(store.memorySource(entry))
    assertNull(store.memorySource(entry.copy(origin = null, source = source.id)))
  }

  @Test fun explicitlyImportedTextIsUnlinkedPausedAndDeduplicated() = runBlocking {
    val actions = open()
    actions.mode(MemoryMode.SMART)
    val before = actions.state.value
    val export = state.copy(entries = listOf(memory.copy(status = PlanStatus.DEFERRED,
      origin = source.memoryOrigin("private-conversation", source.text), eventDate = "2027-02-10")),
      receipts = mapOf("receipt" to MemoryReceipt("secret-id", 1, "已保存"))).exportMemories()
    assertFalse("private-conversation" in export || "secret-id" in export)
    val pending = before.importPreview(export)
    actions.importMemories(before.generation, pending)
    val imported = open().state.value
    val item = imported.entries.single()
    assertNull(item.origin)
    assertNotEquals(memory.id, item.id)
    assertEquals(PlanStatus.DEFERRED, item.status)
    assertEquals("2027-02-10", item.eventDate)
    assertTrue(item.paused)
    assertTrue(imported.recall("回顾相机").isEmpty())
    assertTrue(imported.importPreview(export).isEmpty())
    assertTrue(runCatching { actions.importMemories(before.generation, pending) }.isFailure)
    assertTrue(runCatching { imported.importPreview(export.replace(source.text, "银行卡号123456")) }.isFailure)
  }

  @Test fun queuedConsentAndExistingAttemptsDoNotReviveAfterModeChanges() = runBlocking {
    val actions = open()
    actions.mode(MemoryMode.SMART)
    val version = actions.state.value.accessVersion
    val queued = chat.enqueue("r", "那台微单", false, "model", version).queue.single()
    val message = AgentMessage(queued.id, "user", queued.text, "next", memoryPermission = queued.memoryPermission)
    val active = AgentConversation(runId = "next", messages = listOf(message), status = "running")
    fun create(input: AgentMessage) = AgentMemoryTurn.create(actions, active, input, { true }, MemoryApproval()) {}
    val prior = requireNotNull(create(message))
    assertNull(create(message.copy(runId = "obsolete")))
    assertNull(create(message.copy(text = "上个修订里的内容")))
    assertNull(create(message.copy(role = "assistant")))
    actions.mode(MemoryMode.OFF)
    actions.mode(MemoryMode.SMART)
    assertNull(create(message))
    assertNull(create(message.copy(memoryPermission = -1)))
    assertTrue(runCatching { prior.checkedState() }.exceptionOrNull() is MemoryContextChanged)
  }

  @Test fun protectedBackgroundCannotBeCopiedToExternalTools() = runBlocking {
    val actions = open()
    actions.mode(MemoryMode.SMART)
    actions.edit(PersonalMemory(""), source.text)
    actions.edit(PersonalMemory(""), "以后叫我小林")
    val turn = requireNotNull(AgentMemoryTurn.create(actions, chat.copy(transcript = emptyList()), source,
      { true }, MemoryApproval()) {})
    turn.instructions()
    for (name in listOf(PUBLIC_WEB_SEARCH, "call_mcp_tool", "find_skills")) {
      assertTrue(turn.wouldForward(name, buildJsonObject { put("query", source.text) }))
      assertTrue(turn.wouldForward(name, buildJsonObject { put("name", "小林") }))
      assertFalse(turn.wouldForward(name, buildJsonObject { put("query", "天气预报") }))
    }
    assertFalse(turn.wouldForward("recall", buildJsonObject { put("query", source.text) }))
  }
}
