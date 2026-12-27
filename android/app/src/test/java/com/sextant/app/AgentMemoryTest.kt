package com.sextant.app

import com.sextant.app.agent.*
import com.sextant.app.data.*
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentMemoryTest {
  @get:Rule val dir = TemporaryFolder()

  private fun open() = AgentMemoryStore(AgentAtomicFile(dir.root.resolve("memory"))) {
    SecretKeySpec(ByteArray(32), "AES")
  }
  private val request = AgentMessage("m", "user", "记一下我们准备买一个新电脑，以后叫我小林", "run")
  private val plan = "我们准备买一个新电脑"
  private var notifications = 0
  private suspend fun AgentMemoryActions.call(
    value: String = plan, message: AgentMessage = request, action: String = "remember",
    target: PersonalMemory? = null, allow: Boolean = true,
  ) = write(action, message, value, "计划", target?.id.orEmpty(), target?.version ?: 0,
    { true }, { _, _ -> allow }, { notifications++ })

  @Test fun replayAndMultipleFacts() = runBlocking {
    val store = open().apply { load() }
    val actions = AgentMemoryActions(store)
    assertEquals("记忆不可用", actions.call())
    actions.mode(MemoryMode.SMART)
    assertEquals("已保存", actions.call())
    assertEquals("已保存", actions.call("以后叫我小林"))
    assertTrue(actions.call().startsWith("重复"))
    assertEquals(2, notifications)
    assertFalse(dir.root.resolve("memory").readText().contains("小林"))
    val restored = AgentMemoryActions(open().apply { load() })
    assertTrue(restored.call().startsWith("重复"))
    assertEquals(2, restored.state.value.entries.size)
    assertTrue(restored.state.value.contextFor("新电脑").contains(plan))
    restored.clear()
    restored.call()
    assertTrue(restored.state.value.entries.isEmpty())
  }

  @Test fun manualAndCorrections() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.MANUAL)
    actions.call(allow = false)
    actions.call("我养了猫")
    assertTrue(actions.state.value.entries.isEmpty())
    actions.call()
    val old = actions.state.value.entries.single()
    val next = request.copy(runId = "2", text = "我打算买一台笔记本")
    actions.call(next.text, next, "update_memory", old)
    val edited = actions.state.value.entries.single()
    assertEquals(old.id, edited.id)
    assertEquals(2L, edited.version)
    actions.call("", request, "forget", old)
    actions.call("", request, "forget", edited, allow = false)
    assertEquals(edited, actions.state.value.entries.single())
    actions.call("", request, "forget", edited)
    assertTrue(actions.state.value.entries.isEmpty())
  }

  @Test fun globalAvailabilityAloneDoesNotRequireMemoryApproval() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.SMART)
    val message = request.copy(mcpServerEndpoints = mapOf("tools" to "https://example.org/"))
    actions.write("remember", message, plan, active = { true }, confirm = { _, _ -> false },
      notify = {}, usedSkillOrMcp = true)
    assertTrue(actions.state.value.entries.isEmpty())
    actions.call(message = message.copy(runId = "next"), allow = false)
    assertTrue(actions.state.value.entries.single().automatic)
  }

  @Test fun privacyAndConcurrentChanges() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.SMART)
    actions.call("我的验证码是123456", request.copy(text = "我的验证码是123456"))
    actions.write("remember", request.copy(images = listOf("a")), plan, active = { true },
      confirm = { _, _ -> actions.mode(MemoryMode.OFF); true }, notify = {})
    assertTrue(actions.state.value.entries.isEmpty())
  }
}
