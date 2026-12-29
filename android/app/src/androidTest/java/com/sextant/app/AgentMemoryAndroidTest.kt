package com.sextant.app

import androidx.test.platform.app.InstrumentationRegistry
import com.sextant.app.agent.*
import com.sextant.app.data.*
import java.nio.file.Files
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AgentMemoryAndroidTest {
  @Test fun keystoreRoundTripSourceAndForget() = runBlocking {
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    val dir = Files.createTempDirectory(app.cacheDir.toPath(), "memory-").toFile()
    val alias = "test-sextant-memory-${UUID.randomUUID()}"
    val file = AgentAtomicFile(dir.resolve("test.enc"))
    suspend fun reopen() = AgentMemoryActions(AgentMemoryStore(file) { agentEncryptionKey(alias) }.apply { load() })
    try {
      val store = AgentConversationStore(dir, "chat.json")
      val plan = "我准备买一台新电脑"
      val message = AgentMessage("user", "user", "记一下，$plan。", "one", sentAt = 12345L)
      store.update { it.copy(messages = listOf(message)) }
      val memory = reopen()
      memory.mode(MemoryMode.SMART)
      assertEquals("已保存", memory.write("remember", message, plan, "计划", active = { true },
        confirm = { _, _ -> false }, notify = {}, conversationId = store.activeId.value))
      assertFalse(file.read().decodeToString().contains(plan))
      store.newConversation()
      val restored = reopen()
      val record = restored.state.value.recall("那台笔记本呢").single()
      assertEquals(message, AgentConversationStore(dir, "chat.json").memorySource(record))
      assertEquals(plan, record.text)
      restored.remove(record)
      val after = reopen()
      assertTrue(after.state.value.recall("回顾电脑").isEmpty())
      after.write("remember", message, plan, "计划", active = { true }, confirm = { _, _ -> true },
        notify = { error("旧调用不应产生成功通知") })
      assertTrue(reopen().state.value.entries.isEmpty())
      assertEquals(message, store.memorySource(record))
    } finally {
      KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
      dir.deleteRecursively()
    }
  }
}
