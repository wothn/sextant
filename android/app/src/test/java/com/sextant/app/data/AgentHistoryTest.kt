package com.sextant.app.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentHistoryTest {
  @get:Rule val folder = TemporaryFolder()
  private fun store() = AgentConversationStore(folder.root, "history.json")

  @Test fun searchIncludesOlderMessagesAndArchivedChatsButNotReceipts() = runBlocking {
    val store = store()
    store.update { it.copy(messages = listOf(
      AgentMessage("1", "user", "查账", documents = listOf(AgentDocument("file", "年度账单.csv"))),
      AgentMessage("2", "assistant", "本月".repeat(100) + "Coffee 25 元"),
      AgentMessage("3", "receipt", "内部回执"),
      AgentMessage("4", "user", "谢谢"),
    )) }
    val id = store.activeId.value!!
    store.archive(id, true)
    val result = store.searchHistory(" coffee ").single()
    assertTrue(result.archived)
    assertTrue(result.preview.contains("Coffee 25 元"))
    assertTrue(result.preview.length < 100)
    assertTrue(store.searchHistory("内部回执").isEmpty())
    assertEquals("年度账单.csv", store.searchHistory("CSV").single().preview)
    assertEquals("谢谢", store.searchHistory(" ").single().preview)
    assertEquals(id, store.activeId.value)
  }

  @Test fun pinningDuringStreamingDoesNotPersistDisplayOnlyUpdates() = runBlocking {
    val current = store()
    current.update { it.copy(messages = listOf(AgentMessage("1", "user", "初始消息"))) }
    current.update(persist = false) { it.copy(messages = it.messages + AgentMessage("2", "assistant", "临时增量")) }
    current.pin(current.activeId.value!!, true)
    assertEquals(2, current.state.value.messages.size)
    val restarted = store()
    assertEquals(1, restarted.load().messages.size)
    assertTrue(restarted.history.value.single().pinned)
  }

  @Test fun metadataSurvivesRestartWithoutRewritingBodiesOrSwitchingChats() = runBlocking {
    val store = store()
    store.update { it.copy(messages = listOf(AgentMessage("1", "user", "第一条"))) }
    val first = store.activeId.value!!
    val time = store.history.value.single().updatedAt
    store.newConversation()
    store.update { it.copy(messages = listOf(AgentMessage("2", "user", "第二条"))) }
    val second = store.activeId.value!!
    val directory = folder.root.resolve("history.json.sessions")
    val files = directory.list()!!.toSet()
    store.rename(first, "  旅行预算  ")
    store.setTitleIfAbsent(first, "迟到的标题")
    store.pin(first, true)
    store.archive(first, true)
    val reopened = store()
    val match = reopened.searchHistory("预算").single()
    assertEquals("旅行预算", match.title)
    assertEquals(time, match.updatedAt)
    assertTrue(match.pinned && match.archived)
    assertEquals(first, reopened.history.value.first().id)
    assertEquals(second, reopened.activeId.value)
    reopened.archive(first, false)
    reopened.pin(first, false)
    assertTrue(runCatching { reopened.rename(first, "  ") }.isFailure)
    assertTrue(runCatching { reopened.rename(first, "名".repeat(81)) }.isFailure)
    assertTrue(runCatching { reopened.pin("missing", true) }.isFailure)
    val restored = store().searchHistory("旅行").single()
    assertFalse(restored.archived || restored.pinned)
    assertEquals(files, directory.list()!!.toSet())
  }
}
