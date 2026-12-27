package com.sextant.app.agent

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.sextant.app.data.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AgentCoordinator internal constructor(
  private val context: Context,
  private val repository: SextantRepository,
  private val scope: CoroutineScope,
  private val store: AgentConversationStore = AgentConversationStore(context),
  val settings: AgentSettingsStore = AgentSettingsStore(context),
  val images: AgentImageStore = AgentImageStore(context),
  val documents: AgentDocumentStore = AgentDocumentStore(context),
  private val models: (AgentSettings) -> AgentModelAccess = ::connectModel,
) {
  private val draftActions = AgentDraftActions(repository, store)
  private val memoryStore = AgentMemoryStore(context)
  internal val memory = AgentMemoryActions(memoryStore)
  internal val memoryApproval = MemoryApproval()
  internal val memoryEvents = kotlinx.coroutines.flow.MutableSharedFlow<PersonalMemory>(extraBufferCapacity = 4)

  internal fun temporary(enabled: Boolean) = command {
    store.update {
      require(!it.running && it.messages.isEmpty()) { "请先新建对话" }
      it.copy(temporaryMemory = enabled)
    }
  }
  val state = store.state
  val history = store.history
  internal suspend fun searchHistory(query: String) = store.searchHistory(query)
  internal suspend fun renameConversation(id: String, title: String) = store.rename(id, title)
  internal suspend fun pinConversation(id: String, enabled: Boolean) = store.pin(id, enabled)
  internal suspend fun archiveConversation(id: String, enabled: Boolean) = store.archive(id, enabled)
  val conversationId = store.activeId
  private val commands = Mutex()
  private val execution = Mutex()
  private val mutableError = MutableStateFlow<String?>(null)
  val error = mutableError.asStateFlow()
  private val mutableReady = MutableStateFlow(false)
  val ready = mutableReady.asStateFlow()
  private val initialized = CompletableDeferred<Unit>()
  internal val mcpApproval = AgentMcpApproval()

  init {
    scope.launch {
      try {
        draftActions.recoverManagementReceipts()
        try { memoryStore.load() } catch (e: CancellationException) { throw e }
        catch (_: Exception) { mutableError.value = "长期记忆读取失败，已停用。原文件已保留。" }
        val saved = store.load()
        if (saved.running) store.update { it.copy(status = "interrupted", activity = "上次任务中断；待确认草稿尚未入账。",
          trace = it.trace.map { entry -> if (entry.status == "running") entry.copy(status = "interrupted") else entry }) }
        mutableReady.value = true
        initialized.complete(Unit)
      } catch (error: Exception) {
        mutableError.value = "读取对话失败，请重启后重试；原文件已保留。"
        initialized.completeExceptionally(error)
      }
    }
  }

  private fun command(block: suspend () -> Unit) { scope.launch {
    commands.withLock {
      try { mutableError.value = null; block() }
      catch (cancelled: CancellationException) { throw cancelled }
      catch (error: Exception) { mutableError.value = error.message ?: "操作失败，请重试" }
    }
  } }

  fun dismissError() { mutableError.value = null }

  internal fun enqueue(owner: String, text: String, steer: Boolean, accepted: () -> Unit) = command {
    val config = settings.read()
    require(config.apiKey.isNotBlank()) { "请先配置 DeepSeek API Key" }
    store.update { it.enqueue(owner, text, steer, config.model) }
    withContext(Dispatchers.Main) { accepted() }
  }

  internal fun removeQueued(id: String) = command {
    store.update { state ->
      require(state.queue.any { it.id == id }) { "消息已开始处理" }
      state.copy(queue = state.queue.filterNot { it.id == id })
    }
  }

  internal fun resumeQueue(firstId: String) = command {
    val first = store.load().queue.firstOrNull()
    require(first != null && first.id == firstId) { "队列已更新，请重试" }
    sendQueued(first, resume = true)
  }

  private suspend fun sendQueued(input: QueuedInput, resume: Boolean) {
    submit(input.text, emptyList(), emptyList(), emptyList(), emptyList(),
      queued = input, resume = resume, onAccepted = {})
  }

  fun dismissSkillProposal(proposal: AgentSkillProposal) = command {
    store.update { state ->
      if (state.skillProposal == proposal) state.copy(skillProposal = null) else state
    }
  }

  fun discardPendingImage(id: String) = command {
    if (!store.containsImage(id)) images.removePending(id)
  }
  fun discardPendingDocument(id: String) = command { removePendingDocuments(listOf(id)) }

  private suspend fun removePendingDocuments(ids: List<String>) {
    ids.forEach { id -> if (!store.containsDocument(id)) documents.removePending(id) }
  }

  fun send(text: String, imageIds: List<String> = emptyList(), attachments: List<AgentDocument> = emptyList(),
    skillIds: List<String> = emptyList(),
    mcpServerIds: List<String> = emptyList(),
    onAccepted: () -> Unit = {}) = command {
    submit(text, imageIds, attachments, skillIds = skillIds, mcpServerIds = mcpServerIds, onAccepted = onAccepted)
  }

  fun editLastMessage(conversationId: String?, messageId: String, text: String, onAccepted: () -> Unit = {}) = command {
    val saved = store.load()
    require(store.activeId.value == conversationId && !saved.running) { "对话已切换或正在回复" }
    val last = saved.messages.lastOrNull { it.role == "user" }
    require(last != null && last.id == messageId) { "只能编辑最近一条消息" }
    submit(text, last.images, last.documents, skillIds = emptyList(),
      mcpServerIds = last.selectedMcpServers().keys.toList(), replaced = last, onAccepted = onAccepted)
  }

  private suspend fun submit(text: String, imageIds: List<String>, attachments: List<AgentDocument>,
    skillIds: List<String>, mcpServerIds: List<String>, replaced: AgentMessage? = null,
    queued: QueuedInput? = null, resume: Boolean = false, onAccepted: () -> Unit) {
    require(mutableReady.value) { "对话正在加载" }
    require((text.isNotBlank() || imageIds.isNotEmpty() || attachments.isNotEmpty()) && text.length <= 6000) {
      "请填写消息或选择附件，文字最多6000字"
    }
    require(imageIds.size <= AgentImageStore.MAX_IMAGES && imageIds.distinct().size == imageIds.size) { "每条消息最多4张图片" }
    require(attachments.size <= AgentDocumentStore.MAX_FILES && attachments.distinctBy { it.id }.size == attachments.size) { "每条消息最多4个文件" }
    val config = settings.read().let { if (queued == null) it else it.copy(model = queued.model) }
    require(config.apiKey.isNotBlank()) { "请先在右上角配置 DeepSeek API Key" }
    val enabledSkills = config.enabledSkills.associateBy { it.id }
    val referencedSkills = replaced?.referencedSkills ?: skillIds.distinct().map { id ->
      requireNotNull(enabledSkills[id]) { "所选技能已停用或移除，请重新选择" }.content
    }
    require(config.scriptEnabled || attachments.none { it.localAnalysis }) { "设备端附件需要启用 JavaScript 执行环境" }
    val enabledServers = config.remoteServers.filter { it.enabled }.associateBy { it.id }
    val mcpServerEndpoints = mcpServerIds.associateWith { id ->
      val server = requireNotNull(enabledServers[id]) { "所选 MCP 服务已停用或移除，请重新选择" }
      parseMcpEndpoint(server.endpoint).toString()
    }
    require(replaced == null || replaced.selectedMcpServers() == mcpServerEndpoints) {
      "远程 MCP 连接已变更，请重新发送请求"
    }
    require(attachments.all { it.localAnalysis } || AgentModelAccess.supportsExtendedChat(config.model)) { "云端解析附件需要使用 deepseek-flash，请在设置中切换模型" }
    require(AgentModelAccess.supportsImages(config.model) ||
      (imageIds.isEmpty() && store.load().messages.none { it.images.isNotEmpty() })) {
      "当前模型不支持图片，请在设置中切换为 deepseek-flash"
    }
    imageIds.forEach { images.read(it) }
    val id = UUID.randomUUID().toString()
    val attempt = UUID.randomUUID().toString()
    store.update {
      require(!it.running) { "请等待当前任务结束，或先停止任务" }
      val queue = if (queued == null) it.queue else it.advanceQueue(queued, id, resume)
      val message = AgentMessage(replaced?.id ?: queued?.id ?: UUID.randomUUID().toString(), "user", text.trim(), id,
        images = imageIds.toList(), documents = if (replaced == null) attachments.map { document -> document.copy(upload = null) } else attachments,
        skill = replaced?.skill ?: AgentSkill.NONE, mcpServerEndpoints = mcpServerEndpoints,
        referencedSkills = referencedSkills, model = config.model)
      val previousRun = replaced?.runId
      val messages = if (replaced == null) it.messages + message else it.messages.mapNotNull { existing ->
        when {
          existing.id == replaced.id -> message
          previousRun != null && existing.runId == previousRun && existing.role in setOf("assistant", "steering") -> null
          else -> existing
        }
      }
      it.copy(messages = messages, queue = queue,
        transcript = if (previousRun == null) it.transcript else it.transcript.filterNot { turn -> turn.runId == previousRun },
        trace = if (previousRun == null) it.trace else it.trace.filterNot { entry -> entry.runId == previousRun },
        drafts = it.drafts.map { draft -> if (draft.awaitingInput) draft.copy(status = "superseded") else draft },
        runId = id, attemptId = attempt, status = "running", activity = "准备连接 DeepSeek…", error = null,
        remoteCalls = emptySet(),
        skillProposal = it.skillProposal?.takeUnless { proposal -> proposal.runId == previousRun },
        skillResults = it.skillResults?.takeUnless { results -> results.runId == previousRun })
    }
    withContext(Dispatchers.Main) { onAccepted() }
    if (store.state.value.ownsRun(id, attempt)) start(id, attempt)
  }

  private suspend fun start(id: String, attempt: String) {
    try { ContextCompat.startForegroundService(context, Intent(context, AgentRunService::class.java).putExtra("runId", id).putExtra("attemptId", attempt)) }
    catch (error: Exception) {
      store.update { it.copy(status = "failed", error = "无法启动后台任务，请保持应用打开后重试。", activity = "") }
      throw IllegalStateException("后台任务启动失败，请重试", error)
    }
  }

  fun interruptAndSend(runId: String?, text: String, onAccepted: () -> Unit) = command {
    val saved = store.load()
    require(saved.runId == runId && saved.running) { "回复已结束，请查看后再发送" }
    stopCurrent()
    submit(text, emptyList(), emptyList(), emptyList(), emptyList(), onAccepted = onAccepted)
  }

  fun stop() = command { stopCurrent() }

  private suspend fun stopCurrent() {
    val saved = store.load()
    if (!saved.running) return
    fail("cancelled", "任务已停止。已确认的记账不会撤销。", saved.runId, saved.attemptId)
    context.startService(Intent(context, AgentRunService::class.java).setAction(AgentRunService.STOP)
      .putExtra("runId", saved.runId).putExtra("attemptId", saved.attemptId))
  }

  internal suspend fun recordStopped(runId: String, attemptId: String?) {
    fail("cancelled", "任务已停止。已确认的记账不会撤销。", runId, attemptId)
  }

  fun decide(id: String, approve: Boolean) = command { draftActions.decide(id, approve) }

  fun newConversation(discardDocuments: List<String> = emptyList()) = command {
    require(mutableReady.value) { "对话正在加载" }
    val previous = store.activeId.value
    store.newConversation()
    if (previous != store.activeId.value) removePendingDocuments(discardDocuments)
  }

  fun openConversation(id: String, discardDocuments: List<String> = emptyList(), onOpened: () -> Unit) = command {
    require(mutableReady.value) { "对话正在加载" }
    val previous = store.activeId.value
    store.openConversation(id)
    if (previous != id) removePendingDocuments(discardDocuments)
    withContext(Dispatchers.Main) { onOpened() }
  }

  fun choose(id: String) = command { draftActions.choose(id) }
  suspend fun adjust(id: String, amount: Long, categoryId: String?, description: String) = commands.withLock {
    draftActions.adjust(id, amount, categoryId, description)
  }

  fun undo(id: String) = command { draftActions.undo(id) }

  /** 系统重投递从已保存的协议检查点继续，不会自动兑现任何变更草稿。 */
  suspend fun execute(id: String, attemptId: String? = null) = execution.withLock {
    initialized.await()
    val saved = store.load()
    val conversationId = requireNotNull(store.activeId.value)
    if (saved.runId != id || saved.attemptId != attemptId || saved.status !in setOf("running", "interrupted")) return@withLock
    val active = store.update {
      if (it.runId != id || it.attemptId != attemptId || it.status !in setOf("running", "interrupted")) it
      else it.copy(status = "running", error = null)
    }
    if (!active.ownsRun(id, attemptId)) return@withLock
    try {
      val latest = active.messages.last { it.role == "user" && it.runId == id }
      val config = settings.read().let { it.copy(model = latest.model ?: it.model) }
      require(config.apiKey.isNotBlank()) { "请配置 DeepSeek API Key" }
      val personal = if (active.temporaryMemory || memory.state.value.mode == MemoryMode.OFF) null
      else AgentMemoryTurn(memory, latest, {
        store.state.value.ownsRun(id, attemptId) && !store.state.value.temporaryMemory
      }, memoryApproval) { memoryEvents.tryEmit(it) }
      val result = LedgerAgent(context, repository, store, images, models = models, mcpApproval = mcpApproval,
        memoryTurn = personal).run(id, config, attemptId)
      val turn = store.load().transcript.firstOrNull { it.runId == id }
      val protocol = turn?.let(AgentTranscriptCodec::decode).orEmpty()
      val sources = (deepSeekWebSources(protocol) + standaloneWebSources(protocol)).distinctBy { it.url }
      val details = ledgerDetailsFrom(protocol)
      val completed = store.update { current -> if (!current.ownsRun(id, attemptId)) current else current.copy(
        messages = current.messages + AgentMessage(UUID.randomUUID().toString(), "assistant", result, id,
          sources = sources, details = details, reports = turn?.reports.orEmpty(), model = config.model)
          .extractSticker(current.drafts.any { it.runId == id }),
        status = if (current.drafts.any { it.awaitingInput }) "awaiting_confirmation" else "completed",
        activity = "", error = null,
      ) }
      if (completed.runId != id || completed.status !in setOf("completed", "awaiting_confirmation")) return@withLock
      val userMessage = latest.text
      if (userMessage.isNotBlank()) generateTitleAsync(conversationId, userMessage, result, config)
      if (completed.nextQueued(id) != null) commands.withLock {
        // Recheck after any earlier stop, removal or navigation command.
        try { store.load().nextQueued(id)?.let { sendQueued(it, resume = false) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { mutableError.value = error.message ?: "队列已暂停，请重试" }
      }
    } catch (image: AgentImageUnavailableException) {
      fail("failed", requireNotNull(image.message), id, attemptId)
    } catch (document: AgentDocumentException) {
      fail("failed", requireNotNull(document.message), id, attemptId)
    } catch (timeout: TimeoutCancellationException) {
      withContext(NonCancellable) { fail("failed", "任务超过15分钟，已停止。账本未自动修改。", id, attemptId) }
    } catch (cancelled: CancellationException) {
      withContext(NonCancellable) { fail("cancelled", "任务已停止。已确认的记账不会撤销。", id, attemptId) }
      throw cancelled
    } catch (error: Exception) {
      // 不把网络异常原文（可能包含请求或服务返回内容）持久化或显示。
      fail("failed", "连接或分析失败。请检查网络、API Key、余额和模型名称后重试。", id, attemptId)
    }
  }

  private fun generateTitleAsync(conversationId: String, userMessage: String, assistantMessage: String, config: AgentSettings) {
    scope.launch {
      try {
        withTimeout(30_000) {
          models(config).use { access ->
            val title = generateConversationTitle(access, config.model, userMessage, assistantMessage)
            if (title != null) store.setTitleIfAbsent(conversationId, title)
          }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        // 标题是辅助信息；失败时继续使用首条用户消息，不影响已完成的回答。
      }
    }
  }

  private suspend fun fail(status: String, message: String, runId: String?, attemptId: String?) {
    store.update { if (runId == null || !it.ownsRun(runId, attemptId)) it else it.copy(status = status, error = message, activity = "",
      trace = it.trace.map { entry -> if (entry.status == "running") entry.copy(status = if (status == "failed") "failed" else "cancelled") else entry },
      drafts = it.drafts.map { draft ->
        if (draft.awaitingInput && draft.id !in it.transcript.flatMap { turn -> turn.draftIds }) draft.copy(status = "superseded") else draft
      }) }
  }
}
