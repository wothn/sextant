package com.sextant.app.nsh

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.sextant.app.SextantApplication
import com.sextant.app.agent.*
import com.sextant.app.data.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*

internal class NshAgent(
  private val activity: ComponentActivity,
  private val app: SextantApplication,
  saved: Bundle?,
  private val emit: (String, Any?) -> Unit,
) {
  private val agent = app.agentCoordinator
  private val preferences = AgentPreferences(agent)
  private val scope = activity.lifecycleScope
  private val updates = AgentUpdates(emit)
  private val files = AgentAttachments(activity, agent, saved, emit, ::changed)
  private val memoryFiles = AgentMemoryFiles(activity, agent.memory, emit)
  private var sharedText = saved?.getString("sharedText").orEmpty()
  private var open = saved?.getBoolean("agentOpen") == true
  private var speech: Job? = null
  private var speaking: String? = null
  private var approval: Any? = null
  private var approvalId = ""
  private var submitting = false
  private var focus: String? = null
  private val savedMemories = mutableListOf<AgentMemoryUse>()

  fun start() {
    scope.launch {
      merge(agent.state.map { }, agent.history.map { }, agent.ready.map { }, agent.conversationId.map { },
        agent.memory.state.map { emit("memoriesChanged", null) }, agent.error.map { if (it != null) submitting = false },
        agent.memoryApproval.request.map { }, agent.mcpApproval.request.map { })
        .conflate().collect { changed(); delay(70) }
    }
    scope.launch {
      agent.memoryEvents.collect {
        if (it.automatic) {
          savedMemories += AgentMemoryUse(it.id, it.version, "saved")
          changed()
        }
      }
    }
  }

  fun save(out: Bundle) {
    out.putBoolean("agentOpen", open || files.importing)
    out.putString("sharedText", sharedText)
    files.save(out)
  }

  fun receive(text: String, uri: Uri?) {
    sharedText = (sharedText + "\n" + text).trim().take(6000)
    if (uri != null) files.import(listOf(uri), true)
    changed()
  }

  private fun prompt(): AgentFields? {
    val request = agent.memoryApproval.request.value ?: agent.mcpApproval.request.value
    if (approval !== request) {
      approval = request
      approvalId = UUID.randomUUID().toString()
    }
    return when (request) {
      is MemoryApproval.Request -> mapOf("id" to approvalId, "title" to request.title, "text" to request.detail,
        "approve" to request.approve, "decline" to "保持原样",
        "source" to request.target?.takeIf { it.origin != null }?.let { mapOf("id" to it.id, "version" to it.version) })
      is AgentMcpApproval.Request -> mapOf("id" to approvalId, "title" to "允许本次远程调用？",
        "text" to "${request.serverName} · ${request.tool}\n${request.destination}\n${request.arguments}")
      else -> null
    }
  }

  private fun decide(id: String, approved: Boolean) {
    check(id == approvalId) { "请求已更新" }
    when (val value = approval) {
      is MemoryApproval.Request -> if (agent.memoryApproval.request.value === value) value.decide(approved)
      is AgentMcpApproval.Request -> if (agent.mcpApproval.request.value === value) value.decide(approved)
    }
  }

  private fun savedNotices(): List<AgentFields> {
    if (savedMemories.isEmpty()) return emptyList()
    val state = agent.memory.state.value
    val run = agent.state.value.runId
    savedMemories.removeAll { ref ->
      state.mode == MemoryMode.OFF || state.entries.none {
        it.id == ref.id && it.version == ref.version && it.origin?.revision == run && it.usable(System.currentTimeMillis())
      }
    }
    return savedMemories.map { mapOf("id" to it.id, "version" to it.version) }
  }

  private fun extras() = mapOf(
    "savedMemories" to savedNotices(),
    "ready" to agent.ready.value, "id" to agent.conversationId.value,
    "problem" to agent.error.value, "approval" to prompt(), "speaking" to speaking,
    "images" to files.images.toList(), "documents" to files.documents.map { it.fields() },
    "importing" to files.importing, "submitting" to submitting, "input" to sharedText)

  private fun changed() {
    if (open) updates.publish(agent.state.value, extras())
  }

  private fun state(args: JsonObject): AgentFields {
    val limit = args["limit"]?.jsonPrimitive?.int?.coerceAtLeast(10) ?: 40
    val expanded = args["expanded"]?.jsonObject?.mapValues { it.value.jsonPrimitive.boolean }.orEmpty()
    val conversation = agent.state.value
    // A one-off read from History must not replace the chat's page or subscription.
    if (args["watch"]?.jsonPrimitive?.boolean != true || !open) return conversation.presentation(limit, expanded) + extras()
    val target = focus
    if (target != null) {
      focus = null
      val index = conversation.messages.indexOfFirst { it.id == target && it.role == "user" }
      if (index >= 0) return updates.watch(conversation, extras() + ("focusMessage" to target),
        maxOf(limit, conversation.messages.size - index + 1), emptyMap())
    }
    return if (args.optional("id") == agent.conversationId.value) updates.watch(conversation, extras(), limit, expanded)
    else updates.watch(conversation, extras(), 40, emptyMap())
  }

  private fun send(args: JsonObject) {
    check(!files.importing && !submitting) { "请等待附件或消息处理完成" }
    val text = args.text("text")
    val id = args.optional("id")
    check(id == agent.conversationId.value) { "对话已切换，请确认后重试" }
    val edit = args.optional("edit")
    val interrupt = args.optional("interrupt")
    val mode = args.optional("mode")
    val owner = args.optional("runId")
    if (mode != null) {
      require(mode in setOf("steer", "queue") && !owner.isNullOrBlank() && edit.isNullOrBlank() && interrupt == null)
    }
    val sentImages = files.images.toList()
    val sentFiles = files.documents.toList()
    if (!edit.isNullOrBlank() || !interrupt.isNullOrBlank() || mode != null) {
      require(sentImages.isEmpty() && sentFiles.isEmpty()) { "请先移除新附件" }
    }
    val accepted: () -> Unit = {
      files.images.removeAll(sentImages.toSet())
      files.documents.removeAll(sentFiles.toSet())
      submitting = false
      if (text == sharedText) sharedText = ""
      emit("agentAccepted", text)
      changed()
    }
    submitting = true
    when {
      mode != null -> agent.enqueue(requireNotNull(owner), text, mode == "steer", accepted)
      !edit.isNullOrEmpty() -> agent.editLastMessage(id, edit, text, accepted)
      !interrupt.isNullOrEmpty() -> agent.interruptAndSend(interrupt, text, accepted)
      else -> agent.send(text, sentImages, sentFiles, accepted)
    }
  }

  private fun speak(message: AgentMessage) {
    speech?.cancel()
    if (speaking == message.id) { speaking = null; changed(); return }
    require(message.role == "assistant" && message.text.isNotBlank())
    speaking = message.id
    changed()
    speech = scope.launch {
      try { AgentSpeech(activity, agent.settings).readAloud(message.text) }
      catch (e: CancellationException) { throw e }
      catch (_: Exception) { emit("message", "朗读失败，请检查模型设置和网络") }
      finally { if (speaking == message.id) { speaking = null; changed() } }
    }
  }

  suspend fun call(request: String): Any? {
    val args = Json.parseToJsonElement(request).jsonObject
    fun id() = args.text("id")
    fun index() = args.getValue("index").jsonPrimitive.int
    fun message() = requireNotNull(agent.state.value.messages.find { it.id == id() && it.role != "receipt" }) { "消息已更新" }
    when (val op = args.text("op")) {
      "visible" -> {
        open = args.flag("value")
        if (!open) { updates.close(); speech?.cancel() }
      }
      "state" -> return state(args)
      "history" -> return agent.searchHistory(args.optional("query").orEmpty().take(200)).map {
        mapOf("id" to it.id, "title" to it.title, "preview" to it.preview, "time" to it.updatedAt,
          "pinned" to it.pinned, "archived" to it.archived)
      }
      "rename" -> agent.renameConversation(id(), args.text("title"))
      "pin" -> agent.pinConversation(id(), args.flag("enabled"))
      "archive" -> agent.archiveConversation(id(), args.flag("enabled"))
      "new", "open" -> {
        require(!agent.state.value.running && !submitting && !files.importing) { "请等待当前任务完成" }
        if (op == "open") require(agent.history.value.any { it.id == id() }) { "对话已不存在" }
        speech?.cancel()
        if (op == "new" || id() != agent.conversationId.value) {
          files.clear(true)
          sharedText = ""
        }
        focus = null
        if (op == "new") agent.newConversation() else agent.openConversation(id()) {
          focus = args.optional("focus")
          if (focus != null) {
            updates.close()
            emit("agentChanged", null)
          } else changed()
        }
      }
      "exportMemories" -> memoryFiles.export()
      "chooseMemories" -> memoryFiles.choose()
      "importMemories" -> memoryFiles.decide(id(), args.flag("approve"))
      "temporary" -> agent.temporary(args.flag("enabled"))
      "input" -> sharedText = args.text("text").take(6000)
      "send" -> send(args)
      "removeQueued" -> agent.removeQueued(id())
      "resumeQueue" -> agent.resumeQueue(id())
      "stop" -> agent.stop()
      "dismiss" -> agent.dismissError()
      "approve" -> decide(id(), args.flag("approve"))
      "decide" -> agent.decide(id(), args.flag("approve"))
      "choose" -> agent.choose(id())
      "undo" -> agent.undo(id())
      "adjust" -> agent.adjust(id(), args.getValue("amount").jsonPrimitive.long, args.optional("category"), args.text("description"))
      "dismissSkill" -> agent.state.value.skillProposal?.takeIf { it.runId == id() }?.let(agent::dismissSkillProposal)
      "thumbnail" -> return files.thumbnail(id(), args.flag("sticker"), args.flag("full"))
      "pick" -> files.pick(args.text("kind"))
      "remove" -> { check(!submitting); files.remove(id()) }
      "local" -> {
        val position = files.documents.indexOfFirst { it.id == id() }
        val doc = files.documents[position]
        require(doc.supportsLocalAnalysis && !submitting)
        files.documents[position] = doc.copy(localAnalysis = !doc.localAnalysis)
        changed()
      }
      "report" -> files.report(message(), index(), args.flag("attach"))
      "detail" -> return app.repository.detailTransactions(message().details[index()]).map { it.transaction.id }
      "source" -> {
        val uri = Uri.parse(message().sources[index()].url)
        require(uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.userInfo == null) { "仅能打开安全网页" }
        activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
      }
      "speech" -> speak(message())
      else -> {
        val result = preferences.call(args)
        if (op in setOf("save", "script", "selectModel", "catalog", "server", "skill", "removeSkill", "removeServer")) emit("preferencesChanged", null)
        return result
      }
    }
    return null
  }
}
