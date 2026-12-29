package com.sextant.app

import android.app.Application
import com.sextant.app.agent.*
import com.sextant.app.data.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.util.UUID
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Real Pi loop, ledger snapshot, encrypted file and checkpoints. Only the HTTP response is simulated. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AgentMemoryModelTest {
  @get:Rule val dir = TemporaryFolder()
  private val app get() = RuntimeEnvironment.getApplication()
  private val repo by lazy { SextantRepository(app) }
  private val requests = mutableListOf<JsonObject>()
  private val notifications = mutableListOf<PersonalMemory>()
  private val approval = MemoryApproval()
  private val plan = "我们准备买一个新电脑"

  @After fun clear() {
    SextantDatabase.closeForTests()
    app.deleteDatabase("sextant.db")
  }

  private suspend fun actions(initial: MemoryState? = null) = AgentMemoryActions(
    AgentMemoryStore(AgentAtomicFile(dir.root.resolve("memory"))) { SecretKeySpec(ByteArray(32), "AES") }
      .apply {
        load()
        if (initial != null) change { initial }
      })

  private fun call(name: String, arguments: String) =
    toolCall(UUID.randomUUID().toString(), name, arguments)

  private suspend fun chat(
    memory: AgentMemoryActions, text: String, vararg calls: JsonObject, temporary: Boolean = false,
    store: AgentConversationStore = AgentConversationStore(dir.root, UUID.randomUUID().toString()),
    reply: String = "收到", model: String = "deepseek-flash", resume: Boolean = false, failAfterTools: Boolean = false,
  ): AgentConversation {
    val run = if (resume) requireNotNull(store.load().runId) else UUID.randomUUID().toString()
    val user = if (resume) store.load().messages.last { it.role == "user" }
      else AgentMessage("user-$run", "user", text, run, model = model)
    val active = if (resume) store.load() else store.update {
      it.copy(messages = it.messages + user, runId = run, status = "running", temporaryMemory = temporary)
    }
    val turn = AgentMemoryTurn.create(memory, active, user, { store.state.value.ownsRun(run, null) }, approval, store.activeId.value) {
      notifications.add(it)
    }
    val initial = requests.size
    val client = HttpClient(OkHttp) {
      engine {
        addInterceptor { chain ->
          val buffer = Buffer()
          chain.request().body!!.writeTo(buffer)
          val body = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
          requests += body
          val tools = calls.isNotEmpty() && requests.size == initial + 1
          val delta = if (tools) buildJsonObject {
            put("tool_calls", JsonArray(calls.mapIndexed { index, item -> JsonObject(item + ("index" to JsonPrimitive(index))) }))
          } else buildJsonObject { put("content", reply) }
          val reason = if (tools) "tool_calls" else "stop"
          val payload = """data: {"choices":[{"delta":$delta,"finish_reason":"$reason"}]}""" + "\n\ndata: [DONE]\n\n"
          Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(if (failAfterTools && !tools) 503 else 200).message("Test").body(payload.toResponseBody("text/event-stream".toMediaType())).build()
        }
      }
    }
    val answer = LedgerAgent(app, repo, store, models = { AgentModelAccess(it.apiKey, client) }, memoryTurn = turn)
      .run(run, AgentSettings(apiKey = "fake", model = model))
    return store.update { it.copy(status = "completed", messages = it.messages + AgentMessage("answer-$run", "assistant", answer, run)) }
  }

  private fun JsonObject.messages() = getValue("messages").jsonArray.map { it.jsonObject }
  private fun JsonObject.system() = messages().first().textField("content")!!
  private fun JsonObject.memoryTools() = getValue("tools").jsonArray.mapNotNull {
    (it.jsonObject["function"] as? JsonObject)?.textField("name")
  }.intersect(memoryToolNames)

  @Test fun firstRequestAndToolResultsMatchTheTenDesignCases() = runBlocking {
    val memory = actions(MemoryExamples.initial)
    for ((query, topics) in MemoryExamples.queries) {
      val turn = chat(memory, query, call("recall", buildJsonObject { put("query", query) }.toString()))
      val background = requests[requests.lastIndex - 1].system()
      val refs = turn.transcript.single().memoryUses
      assertEquals(query, "D$topics", refs.filter { it.via == "background" }.joinToString("") { it.id })
      for (item in MemoryExamples.initial.entries) {
        val expected = if (item.id in "D$topics") 1 else 0
        assertEquals(query, expected, background.split(item.text).size - 1)
      }
      val candidates = Json.parseToJsonElement(requests.last().messages().last().textField("content")!!).jsonArray
      assertEquals(query, topics, candidates.joinToString("") { it.jsonObject.textField("id")!! })
      assertEquals(query, topics, refs.filter { it.via == "recall" }.joinToString("") { it.id })
    }
    assertEquals(20, requests.size)
    assertEquals(MemoryExamples.initial.entries, memory.state.value.entries)
  }

  @Test fun encryptedRestartAndFirstRequestAcrossModels() = runBlocking {
    val first = actions()
    first.mode(MemoryMode.SMART)
    val args = """{"quote":"$plan","kind":"计划"}"""
    val saved = chat(first, "记一下$plan", call("remember", args), call("remember", args))
    assertEquals(2, requests.size)
    assertEquals(listOf(plan), notifications.map { it.text })
    assertTrue(saved.drafts.isEmpty())
    assertEquals(2, requests.last().messages().count { it.textField("role") == "tool" })
    assertEquals(memoryToolNames, requests.first().memoryTools())

    val restarted = actions()
    restarted.edit(PersonalMemory("", kind = "交流"), "以后叫我小林")
    val other = chat(restarted, "那台笔记本先不买了", model = "deepseek-v4-pro")
    assertEquals(3, requests.size)
    assertTrue(plan in requests.last().system())
    assertFalse(other.transcript.toString().contains(plan))
    assertFalse(other.trace.toString().contains(plan))
    chat(restarted, "还记得我想买什么吗？", call("recall", """{"query":"购买计划"}"""))
    assertEquals(5, requests.size)
    assertEquals(1, Regex("以后叫我小林").findAll(requests[3].system()).count())
    val candidates = Json.parseToJsonElement(requests.last().messages().last().textField("content")!!).jsonArray
    val candidate = candidates.single().jsonObject
    assertEquals(plan, candidate.textField("text"))
    assertEquals("计划", candidate.textField("kind"))
    assertEquals(notifications.single().id, candidate.textField("id"))
    assertEquals("1", candidate.textField("version"))
    val lunch = chat(restarted, "午饭 32", call("prepare_transaction_change",
      """{"action":"create","amountCents":3200,"type":"expense","description":"午饭","date":"2026-01-01"}"""))
    assertEquals(7, requests.size)
    assertTrue(requests.takeLast(2).none { plan in it.toString() })
    assertEquals(3200L, lunch.drafts.single().amountCents)
    assertEquals("pending", lunch.drafts.single().status)
    assertNull(repo.findTransaction(lunch.drafts.single().transactionId))
    assertEquals(2, restarted.state.value.entries.size)
  }

  @Test fun offAndTemporaryHaveNoBackgroundOrDeclarations() = runBlocking {
    val memory = actions()
    memory.mode(MemoryMode.SMART)
    memory.edit(PersonalMemory(""), "以后叫我小林")
    chat(memory, "还记得我吗", temporary = true)
    memory.mode(MemoryMode.OFF)
    chat(memory, "还记得我吗")
    assertEquals(2, requests.size)
    requests.forEach {
      assertTrue(it.memoryTools().isEmpty())
      assertFalse("小林" in it.toString())
    }
  }
  private fun CoroutineScope.answer(approve: Boolean, check: (MemoryApproval.Request) -> Unit = {}) = launch {
    val request = withTimeout(15_000) { approval.request.filterNotNull().first() }
    check(request)
    request.decide(approve)
  }

  @Test fun changingAndForgettingAnOldPlanNeverResendsStaleTurns() = runBlocking {
    val memory = actions()
    memory.mode(MemoryMode.SMART)
    val camera = "我想攒钱买富士相机"
    val trip = "我计划去日本旅行"
    val store = AgentConversationStore(dir.root, "camera")
    val start = chat(memory, "$camera。$trip。",
      call("remember", """{"quote":"$camera","kind":"计划"}"""),
      call("remember", """{"quote":"$trip","kind":"计划"}"""), store = store)
    assertEquals(2, notifications.size)
    val original = memory.state.value.entries.first { it.text == camera }
    assertEquals(store.activeId.value, original.origin?.conversationId)
    assertEquals(start.messages.first().id, original.origin?.messageId)
    val recall = """{"query":"相机"}"""
    val change = "把买相机的计划暂缓"
    val args = """{"id":"${original.id}","version":1,"quote":"$change","kind":"计划","status":"DEFERRED"}"""
    val declined = answer(false)
    chat(memory, change, call("recall", recall), call("update_memory", args), call("update_memory", args), store = store)
    declined.join()
    assertEquals(original, memory.state.value.entries.first { it.id == original.id })
    val confirmation = answer(true) { assertTrue("进行中 → 暂缓" in it.detail && camera in it.detail) }
    chat(memory, change, call("recall", recall), call("update_memory", args), store = store)
    confirmation.join()
    assertFalse("富士" in requests.last().toString())
    assertTrue("计划已更新为暂缓" in requests.last().toString())
    chat(memory, "我想买什么", store = store)
    assertTrue(requests.last().messages().none { "富士" in it.toString() })
    val forget = answer(true) { assertTrue("原聊天仍会保留" in it.detail) }
    chat(memory, "忘掉相机", call("recall", recall),
      call("forget", """{"id":"${original.id}","version":2}"""), store = store)
    forget.join()
    assertFalse("富士" in requests.last().toString())
    assertTrue("已删除" in requests.last().toString())
    assertEquals(listOf(trip), actions().state.value.entries.map { it.text })
    val restored = AgentConversationStore(dir.root, "camera")
    chat(actions(), "日本行还记得吗", store = restored)
    assertTrue(trip in requests.last().system())
    assertFalse("富士" in requests.last().toString())
    chat(actions(), "接着聊吧", store = restored)
    assertTrue("日本行还记得吗" in requests.last().toString())
    assertFalse("富士" in requests.last().toString())
    assertTrue(camera in restored.load().messages.first().text)
  }

  @Test fun switchingOffOrPausingCutsOffEvenIndirectCopiesInTheSameChat() = runBlocking {
    val memory = actions()
    memory.mode(MemoryMode.SMART)
    memory.edit(PersonalMemory("", kind = "计划"), plan)
    for (op in listOf("pause", "off", "delete")) {
      val store = AgentConversationStore(dir.root, op)
      chat(memory, "那台笔记本呢", call("recall", """{"query":"电脑"}"""), store = store, reply = plan)
      chat(memory, "再说一遍", store = store, reply = "您说过$plan")
      val entry = memory.state.value.entries.single()
      when (op) {
        "pause" -> memory.pause(entry)
        "off" -> memory.mode(MemoryMode.OFF)
        else -> memory.remove(entry)
      }
      chat(memory, "继续", store = store)
      val outgoing = requests.last()
      assertFalse(plan in outgoing.toString())
      assertFalse("再说一遍" in outgoing.toString())
      assertTrue(outgoing.messages().none { it.textField("role") == "tool" || it.containsKey("tool_calls") })
      if (op == "off") assertTrue(outgoing.memoryTools().isEmpty())
      if (op == "pause") memory.pause(memory.state.value.entries.single())
      if (op == "off") memory.mode(MemoryMode.SMART)
    }
  }

  @Test fun networkFailureAfterCommitReplaysTheReceiptWithoutAnotherNotification() = runBlocking {
    val memory = actions()
    memory.mode(MemoryMode.SMART)
    val args = """{"quote":"$plan","kind":"计划"}"""
    val store = AgentConversationStore(dir.root, "recovery")
    assertTrue(runCatching {
      chat(memory, "记一下$plan", call("remember", args), store = store, failAfterTools = true)
    }.isFailure)
    assertEquals(1, notifications.size)
    assertFalse(store.load().transcript.single().completed)
    val restarted = actions()
    val next = chat(restarted, "", call("remember", args), store = AgentConversationStore(dir.root, "recovery"),
      resume = true, reply = "记住了")
    assertEquals(1, restarted.state.value.entries.size)
    assertEquals(1, notifications.size)
    assertEquals("记住了", next.messages.last().text)
    assertTrue("重复请求" in requests.last().toString())
    assertEquals(1, next.transcript.single().memoryUses.count { it.via == "saved" })
  }

  @Test fun failedFinalReplyAfterForgetResumesWithOnlyTheReceiptAndKeepsQueuedInput() = runBlocking {
    val memory = actions()
    memory.mode(MemoryMode.SMART)
    memory.edit(PersonalMemory(""), plan, "计划")
    val id = memory.state.value.entries.single().id
    val store = AgentConversationStore(dir.root, "forgotten")
    val job = launch {
      val request = withTimeout(15_000) { approval.request.filterNotNull().first() }
      store.update { it.enqueue(it.runId!!, "明天的计划", true, "model", memory.state.value.accessVersion) }
      request.decide(true)
    }
    val failed = runCatching {
      chat(memory, "忘掉电脑计划", call("recall", """{"query":"电脑"}"""),
        call("forget", """{"id":"$id","version":1}"""), store = store, failAfterTools = true)
    }
    job.join()
    assertTrue(failed.isFailure)
    assertTrue(memory.state.value.entries.isEmpty())
    assertEquals("已删除", store.load().transcript.single().memoryReceipt)
    val count = requests.size
    val resumed = chat(actions(), "", store = AgentConversationStore(dir.root, "forgotten"), resume = true,
      reply = "已删除这条记忆。")
    assertEquals(count + 1, requests.size)
    assertEquals("已删除这条记忆。", resumed.messages.last().text)
    assertFalse("电脑" in requests.last().toString())
    assertFalse("明天的计划" in requests.last().toString())
    assertTrue("本机操作回执：已删除" in requests.last().toString())
    assertEquals("明天的计划", resumed.nextQueued(resumed.runId!!)?.text)
    assertTrue(resumed.transcript.single().completed)
  }

  @Test fun missedToolRefusalAndWriteFailureCannotReportSuccess() = runBlocking {
    val memory = actions()
    memory.mode(MemoryMode.MANUAL)
    val text = "请记住，$plan"
    val args = """{"quote":"$plan","kind":"计划"}"""
    val missed = chat(memory, text, reply = "已经记住了")
    assertFalse("记住了" in missed.messages.last().text)
    assertTrue("未收到对应的记忆写入回执" in missed.trace.last().summary)
    val reject = answer(false)
    val refused = chat(memory, text, call("remember", args), reply = "记下了")
    reject.join()
    assertFalse("记下了" in refused.messages.last().text)
    assertTrue(refused.trace.any { it.title == "remember" && "未确认" in it.summary })
    memory.mode(MemoryMode.SMART)
    dir.newFolder("memory.pending").resolve("block").writeText("test")
    val failed = chat(memory, text, call("remember", args), reply = "已保存")
    assertTrue(failed.trace.any { it.status == "failed" && it.summary == "本地写入失败" })
    assertFalse("已保存" in failed.messages.last().text)
    assertTrue(memory.state.value.entries.isEmpty() && notifications.isEmpty())
  }

  @Test fun invalidationDuringApprovalStopsFurtherRequestsAndWrites() = runBlocking {
    val memory = actions()
    memory.mode(MemoryMode.MANUAL)
    val job = launch {
      val request = withTimeout(15_000) { approval.request.filterNotNull().first() }
      memory.mode(MemoryMode.OFF)
      withTimeout(5_000) { approval.request.first { it == null } }
      request.decide(true)
    }
    val result = runCatching {
      chat(memory, "记一下$plan", call("remember", """{"quote":"$plan","kind":"计划"}"""))
    }
    job.join()
    assertTrue(result.exceptionOrNull() is MemoryContextChanged)
    assertEquals(1, requests.size)
    assertTrue(memory.state.value.entries.isEmpty() && notifications.isEmpty())
  }
}
