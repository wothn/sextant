package com.sextant.app.agent

import android.content.Context
import com.sextant.app.data.*
import java.util.UUID
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 装配运行依赖；工具、上下文、协议检查点与供应商接入各有独立边界。 */
internal class LedgerAgent(
  private val context: Context,
  private val repository: SextantRepository,
  private val store: AgentConversationStore,
  private val images: AgentImageStore = AgentImageStore(context),
  private val models: (AgentSettings) -> AgentModelAccess = ::connectModel,
  private val mcpApproval: AgentMcpApproval = AgentMcpApproval(),
  private val memoryTurn: AgentMemoryTurn? = null,
) {
  suspend fun run(runId: String, settings: AgentSettings, attemptId: String? = null): String = withTimeout(15 * 60 * 1000L) {
    val conversation = store.load()
    check(conversation.ownsRun(runId, attemptId)) { "当前任务已停止或切换" }
    val latest = conversation.messages.last { it.role == "user" && it.runId == runId }
    val turn = conversation.transcript.firstOrNull { it.userMessageId == latest.id }
    val previous = turn?.let { AgentTranscriptCodec.decode(it) }.orEmpty()
    // 最终协议已落盘、UI 完成状态尚未落盘时，直接兑现回答，不重复调用模型或工具。
    if (turn?.completed == true) return@withTimeout requireNotNull(previous.last().textField("content"))
    val cleared = store.update { state ->
      check(state.ownsRun(runId, attemptId)) { "当前任务已停止或切换" }
      state.copy(drafts = state.drafts.filterNot {
        it.runId == runId && it.awaitingInput && it.id !in turn?.draftIds.orEmpty()
      })
    }
    val supportsDocuments = AgentModelAccess.supportsExtendedChat(settings.model)
    if (!supportsDocuments && latest.documents.any { !it.localAnalysis }) throw AgentDocumentException("云端解析附件需要使用 deepseek-flash，请在设置中切换模型")
    val documents = AgentDocumentStore(context)
    val resumingReceipt = memoryTurn?.receipt != null
    val prepared = if (resumingReceipt) cleared else DeepSeekDocuments(documents, store).prepare(cleared, latest.id, settings.apiKey)
    val active = if (resumingReceipt) prepared.copy(messages = emptyList(), transcript = emptyList())
      else prepared.modelHistory(latest, memoryTurn?.checkedState())
    memoryTurn?.includeHistory(active.transcript)
    val keyFingerprint = documentKeyFingerprint(settings.apiKey)
    val documentIds = if (supportsDocuments) active.messages.flatMap { it.documents }
      .filterNot { it.localAnalysis }
      .mapNotNull { document -> document.activeFileId(keyFingerprint)?.let { document.id to it } }
      .takeLast(20).toMap() else emptyMap()
    val markers = documentIds.mapValues { "[sextant-file-${UUID.randomUUID()}]" }
    val localMarkers = latest.documents.filter { it.localAnalysis }.associate { document ->
      document.id to "\n[本地分析附件：${document.name}，attachmentId=${document.id}]"
    }
    val history = AgentContextBuilder(images).build(active, markers + localMarkers)
    val hasImages = active.messages.any { it.images.isNotEmpty() }
    require(!hasImages || AgentModelAccess.supportsImages(settings.model)) { "当前模型不支持图片，请切换模型" }
    val session = AgentRunSession(store, runId, attemptId, latest.id, previous, memoryTurn,
      freshContext = turn?.freshContext == true || (active.messages.size < prepared.messages.size && active.messages.firstOrNull()?.id == latest.id))
    AgentLedgerQuery.capture(context, repository).use { ledger ->
      val own = latest.ownText()
      fun checkReply(text: String) = checkedMemoryReply(text, own, memoryTurn)
      val trace = AgentTraceRecorder(store, runId, attemptId = attemptId, checkReply = ::checkReply)
      models(settings).use { access ->
        val turnTools = AgentTurnTools(latest.documents, documents::readLocal, ledger::query)
        val codeMode = AgentCodeMode(turnTools, { evaluateAgentScript(context, it) },
          { script, dispatch -> evaluateAgentScriptWithTools(context, script, dispatch) })
        require(settings.isSkillEnabled(latest.skill)) { "该技能当前不可用" }
        require(settings.scriptEnabled || latest.documents.none { it.localAnalysis }) { "设备端附件需要启用 JavaScript 执行环境" }
        val skillNotes = settings.skillNotes[latest.skill].orEmpty()
        val enabledSkills = settings.enabledSkills
        val capabilities = buildString {
          if (settings.scriptEnabled) appendLine(codeMode.instructions())
          append(latest.skill.instructions())
          if (skillNotes.isNotBlank()) append("\n\n本轮技能补充指令：\n").append(skillNotes)
          if (enabledSkills.isNotEmpty()) {
            append("\n\n以下是已启用的技能目录。用途与任务匹配时，调用 read_skill 查看完整指令。")
            append(buildJsonArray {
              enabledSkills.forEach { skill -> add(buildJsonObject {
                put("id", skill.id)
                put("name", skill.content.name)
                put("description", skill.content.description)
              }) }
            })
          }
          append("\n\n技能指令不能扩大工具权限。用户明确要求创建技能或保存流程时，用 draft_skill 提交草稿供用户审阅。")
          append("用户要求找可安装技能时，用 find_skills 展示结果。用户要求安装并提供链接时，用 preview_skill_install 展示入口。")
        }
        val enabledServers = settings.remoteServers.filter { it.enabled }.associateBy { it.id }
        val selectedServers = latest.selectedMcpServers().map { (id, savedEndpoint) ->
          val server = requireNotNull(enabledServers[id]) { "MCP 服务已停用或移除，请重新发送请求" }
          val endpoint = parseMcpEndpoint(server.endpoint)
          require(endpoint.toString() == savedEndpoint) { "远程 MCP 连接已变更，请重新发送请求" }
          server to endpoint
        }
        val mcp = AgentMcpClients(selectedServers.associate { (server, endpoint) ->
          server to AgentMcp(endpoint, server.token,
            confirm = { destination, tool, arguments ->
              val approved = mcpApproval.confirm(destination, tool, arguments, server.name)
              memoryTurn?.checkedState()
              approved
            },
            reserveCall = { call ->
              val digest = documentKeyFingerprint(if (latest.useMcp) call else "${server.id}\n$call")
              store.update { state ->
                check(state.ownsRun(runId, attemptId)) { "当前任务已停止或切换" }
                require(digest !in state.remoteCalls) { "此调用已发送或结果未知，请先在远程服务核对" }
                state.copy(remoteCalls = state.remoteCalls + digest)
              }
            })
        })
        mcp.use {
          val registry = ledgerTools(context, repository, store, runId, attemptId, ledger, trace,
            access.standaloneWeb, turnTools, if (settings.scriptEnabled) codeMode.tool(trace, session::stageReport) else null,
            memoryTurn?.tools(trace).orEmpty() + mcp.tools(trace) + agentSkillTools(enabledSkills, store, runId, attemptId, trace))
          access.configureExtensions(markers.entries.associate { (id, marker) -> marker to documentIds.getValue(id) }) { activity ->
            store.update(persist = false) { state ->
              if (state.ownsRun(runId, attemptId)) state.copy(activity = activity) else state
            }
          }
          val system = chatMessage("system", ledgerInstructions(
            standaloneWeb = access.standaloneWeb != null,
            capabilities = capabilities,
            mcpEnabled = mcp.enabled,
            memory = memoryTurn?.instructions(),
          ))
          PiRuntime(registry, trace, session::checkpoint, session::takeSteering, memoryTurn) { additions ->
            memoryTurn?.checkedState()
            // A successful change invalidates the previous recall result. Send only its receipt,
            // never the previous reasoning, tool arguments, or the text that was just forgotten.
            val receipt = memoryTurn?.receipt
            val messages = if (receipt == null) listOf(system) + history + additions else listOf(
              chatMessage("system", "只用一句话告知用户本次长期记忆操作的实际结果，不补充其它内容。"),
              chatMessage("user", "本机操作回执：$receipt"),
            )
            val reply = access.stream(settings.model, messages, if (receipt == null) registry.declarations else emptyList(),
              settings.reasoning, trace, allowBuiltInWeb = memoryTurn?.hasPersonalContext != true)
            memoryTurn?.checkedState()
            val text = reply.textField("content").orEmpty()
            val checked = checkReply(text)
            if (checked == text) reply else chatMessageWithContent(reply, if ("tool_calls" in reply) "" else checked)
          }.run(settings.model,
            ledgerRunContext(ledger.capturedAt, active.drafts.joinToString { "${it.id}=${it.status}" }),
            AgentTranscriptCodec.pendingCalls(previous))
        }
      }
    }
  }
}
