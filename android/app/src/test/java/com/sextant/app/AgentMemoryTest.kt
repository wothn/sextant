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

  @Test fun twoFactsNeedIndependentSourcesAndAStandingNameNeedsConsent() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.SMART)
    val message = request.copy(text = "以后叫我小林，还想换电脑")
    assertTrue("拆分" in actions.call(message.text, message))
    assertEquals("已保存", actions.write("remember", message, "以后叫我小林", "交流", active = { true },
      confirm = { _, detail -> "交流约定" in detail }, notify = {}))
    assertEquals("已保存", actions.call("还想换电脑", message))
    val state = actions.state.value
    assertEquals(2, state.entries.size)
    assertEquals("以后叫我小林", AgentMemoryRetriever(state).agreements().single().text)
    assertEquals("还想换电脑", state.recall("购买计划").single().text)
    assertFalse(state.entries.first().origin!!.overlaps(state.entries.last().origin!!))
  }

  @Test fun partialForgetKeepsOnlyAnIntactOriginalClause() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    val travel = "我不打算去日本旅行"
    actions.mode(MemoryMode.SMART)
    actions.edit(PersonalMemory(""), "我想买相机。$travel", "计划")
    val old = actions.state.value.entries.single()
    val forget = request.copy(text = "忘掉相机的事")
    suspend fun forgetPart(keep: String) = actions.write("forget", forget, id = old.id, version = old.version,
      active = { true }, confirm = { _, detail ->
        assertTrue("仅保留：$travel" in detail)
        true
      }, notify = {}, keep = keep)
    assertTrue("选择" in forgetPart(""))
    assertTrue("完整" in forgetPart("打算去日本旅行"))
    assertEquals(old, actions.state.value.entries.single())
    assertEquals("已删除", forgetPart(travel))
    val updated = open().apply { load() }.state.value.entries.single()
    assertEquals(travel, updated.text)
    assertEquals(old.id, updated.id)
    assertEquals(old.version + 1, updated.version)
  }

  @Test fun rentingOrDelayingAPurchaseCannotCompleteOrCancelIt() {
    for (text in listOf("这趟先租相机", "那台笔记本先不买了", "考虑取消计划", "还没买到", "我不想取消")) {
      assertFalse(text, PlanStatus.COMPLETED.supportedBy(text))
      assertFalse(text, PlanStatus.CANCELLED.supportedBy(text))
    }
    assertTrue(PlanStatus.DEFERRED.supportedBy("那台笔记本先不买了"))
    assertTrue(PlanStatus.CANCELLED.supportedBy("以后不买了"))
    assertTrue(PlanStatus.COMPLETED.supportedBy("我已经买到相机了"))
  }

  @Test fun manualAndCorrections() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.MANUAL)
    actions.call(allow = false)
    actions.call("我养了猫")
    assertTrue(actions.state.value.entries.isEmpty())
    actions.call()
    val old = actions.state.value.entries.single()
    val next = request.copy(runId = "2", text = "请更新计划，我打算买一台笔记本")
    actions.call("我打算买一台笔记本", next, "update_memory", old)
    val edited = actions.state.value.entries.single()
    assertEquals(old.id, edited.id)
    assertEquals(2L, edited.version)
    val forget = request.copy(runId = "3", text = "请忘掉我的笔记本计划")
    actions.call("", forget, "forget", old)
    actions.call("", forget, "forget", edited, allow = false)
    assertEquals(edited, actions.state.value.entries.single())
    actions.call("", forget, "forget", edited)
    assertTrue(actions.state.value.entries.isEmpty())
  }

  @Test fun matchingIntentAloneDoesNotMakeDifferentPurchasesDuplicates() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.SMART)
    val message = request.copy(text = "我想买相机。我想买电脑。")
    assertEquals("已保存", actions.call("我想买相机", message))
    val old = actions.state.value.generation
    assertEquals("已保存", actions.call("我想买电脑", message))
    assertTrue(runCatching { actions.clear(old) }.isFailure)
    val again = request.copy(runId = "2", text = "想换一台配置高的笔记本")
    assertTrue("已有相似" in actions.call(again.text, again))
    assertEquals(2, actions.state.value.entries.size)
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
  @Test fun lifecycleKeepsSourceAndSeparatesPausingFromProgress() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    val camera = "我想攒钱买富士相机"
    val travel = "我计划去日本旅行"
    val message = request.copy(text = "$camera。$travel。", sentAt = 110L)
    actions.mode(MemoryMode.SMART)
    for (fact in listOf(camera, travel)) {
      assertEquals("已保存", actions.write("remember", message, fact, "计划", active = { true },
        confirm = { _, _ -> error("稳定自述无需确认") }, notify = {}, conversationId = "room"))
    }
    val saved = actions.state.value.entries.last()
    val source = requireNotNull(saved.origin)
    assertEquals("room", source.conversationId)
    assertEquals(110L, source.sentAt)
    assertEquals(camera, message.text.substring(source.start, source.end))
    assertNull(saved.eventDate)
    val update = request.copy(runId = "2", text = "把买相机的计划暂缓吧")
    assertEquals("计划已更新为暂缓", actions.write("update_memory", update, update.text, "计划",
      saved.id, saved.version, { true }, { _, detail ->
        assertTrue(camera in detail && "进行中 → 暂缓" in detail)
        true
      }, {}, status = PlanStatus.DEFERRED))
    val pausedPlan = actions.state.value.entries.first()
    assertEquals(saved.id, pausedPlan.id)
    assertEquals(2L, pausedPlan.version)
    assertEquals(camera, pausedPlan.text)
    assertEquals(source, pausedPlan.origin)
    assertTrue(actions.state.value.recall("我想买什么").isEmpty())
    assertEquals(pausedPlan, actions.state.value.recall("相机", "请忘记相机的事").single())
    actions.pause(pausedPlan)
    assertTrue(actions.state.value.recall("忘掉相机").isEmpty())
    actions.pause(actions.state.value.entries.first())
    val current = actions.state.value.entries.first()
    assertEquals(PlanStatus.DEFERRED, current.status)
    val forget = request.copy(runId = "3", text = "别再记着相机的事了")
    assertEquals("已删除", actions.call("", forget, "forget", current))
    val restart = AgentMemoryActions(open().apply { load() })
    assertEquals(travel, restart.state.value.entries.single().text)
    assertTrue(restart.state.value.recall("之前的相机呢").isEmpty())
    assertTrue(restart.call(camera, message).contains("已变化"))
    restart.call("$camera。", message)
    assertEquals(travel, restart.state.value.entries.single().text)
    assertFalse(restart.state.value.toString().contains("富士"))
  }

  @Test fun expiresAndArchivesWithoutChangingOldFileDefaults() {
    val old = kotlinx.serialization.json.Json.decodeFromString<MemoryState>(
      """{"mode":"SMART","entries":[{"text":"想买相机","kind":"计划","source":"m","time":12,"id":"a"}]}""")
    val item = old.entries.single()
    assertEquals(PlanStatus.ACTIVE, item.status)
    assertNull(item.origin)
    assertEquals(item, old.recall("相机").single())
    for (status in listOf(PlanStatus.COMPLETED, PlanStatus.CANCELLED, PlanStatus.DEFERRED)) {
      val history = old.copy(entries = listOf(item.copy(status = status)))
      assertTrue(history.recall("想买什么").isEmpty())
      assertEquals(status, history.recall("以前的相机呢").single().status)
    }
    val archive = old.copy(entries = listOf(item.copy(archived = true, expiresAt = 100)))
    assertTrue(AgentMemoryRetriever(archive, 99).topics("相机").isEmpty())
    assertTrue(AgentMemoryRetriever(archive, 99).topics("回顾相机").isNotEmpty())
    assertTrue(AgentMemoryRetriever(archive, 100).topics("回顾相机").isEmpty())
  }

  @Test fun incompleteQuotesFinancialDetailsAndIndirectInstructionsCannotAuthorizeWrites() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.SMART)
    for ((text, quote) in listOf(
      "> 我准备买相机\n\n帮我记一下" to "我准备买相机",
      "我不想买相机" to "想买相机",
      "如果明天晴天，我准备买相机" to "我准备买相机",
      "朋友说，我准备买相机" to "我准备买相机",
      "昨天买电脑付了 6000 元，帮我记账" to "昨天买电脑付了 6000 元",
      "午饭 32" to "午饭 32",
      "不要记住，我想买电脑" to "我想买电脑",
      "请记住我的密码是 abc" to "我的密码是 abc",
    )) {
      actions.write("remember", request.copy(text = text), quote, "计划", active = { true },
        confirm = { _, _ -> error("不应弹窗：$text") }, notify = { error("未保存") })
    }
    actions.mode(MemoryMode.MANUAL)
    actions.call(plan, request.copy(text = plan))
    assertTrue(actions.state.value.entries.isEmpty())
  }

  @Test fun approvalCannotOutliveOwnerVersionOrAccess() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.MANUAL)
    var active = true
    actions.write("remember", request, plan, active = { active }, confirm = { _, _ -> active = false; true }, notify = {})
    assertTrue(actions.state.value.entries.isEmpty())
    actions.call()
    val target = actions.state.value.entries.single()
    val forget = request.copy(runId = "2", text = "忘记电脑")
    actions.write("forget", forget, id = target.id, version = target.version, active = { true },
      confirm = { _, _ -> actions.pause(target); true }, notify = {})
    assertTrue(actions.state.value.entries.single().paused)
    actions.call()
    assertTrue(actions.state.value.entries.single().paused)
  }

  @Test fun writeFailureNeverPublishesEntryReceiptOrNotification() = runBlocking {
    val actions = AgentMemoryActions(open().apply { load() })
    actions.mode(MemoryMode.SMART)
    val before = actions.state.value
    val pending = dir.newFolder("memory.pending")
    pending.resolve("blocked").writeText("test")
    assertEquals("本地写入失败", actions.call())
    assertEquals(0, notifications)
    assertEquals(before, actions.state.value)
    assertEquals(before, open().apply { load() }.state.value)
  }
}
