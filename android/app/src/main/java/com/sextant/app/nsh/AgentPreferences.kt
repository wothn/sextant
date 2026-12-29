package com.sextant.app.nsh

import com.sextant.app.agent.*
import com.sextant.app.data.*
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class AgentPreferences(private val agent: AgentCoordinator) {
  private val lock = Mutex()

  suspend fun call(args: JsonObject): Any? {
    val op = args.text("op")
    when (op) {
      "preferences" -> return agent.settings.read().publicSettings()
      "testServer" -> {
        val settings = agent.settings.read()
        val endpoint = parseMcpEndpoint(args.text("endpoint").trim())
        val token = settings.serverToken(args, endpoint.toString())
        return try {
          AgentMcp(endpoint, token, confirm = { _, _, _ -> false },
            reserveCall = { error("测试连接时不能调用工具") }).use { it.discover().size }
        } catch (_: IOException) {
          error("无法读取工具列表，请检查网络、服务地址和访问令牌")
        }
      }
      "catalog" -> {
        val key = args.optional("key")?.trim().orEmpty().ifEmpty { agent.settings.read().apiKey }
        require(key.isNotBlank()) { "请先填写 API Key" }
        val catalog = fetchDeepSeekModelCatalog(key)
        lock.withLock { agent.settings.save(agent.settings.read().copy(modelCatalog = catalog)) }
        return catalog.map { it.id }
      }
      "findSkills" -> return AgentSkillCatalog().search(args.text("query")).map { mapOf("name" to it.name, "url" to it.url) }
      "loadSkill" -> {
        val (url, content) = AgentSkillCatalog().load(args.text("url"))
        return content.fields() + ("url" to url)
      }
      "memory" -> return agent.memory.state.value.let { state ->
        val standing = AgentMemoryRetriever(state).agreements().map { it.id }
        mapOf("mode" to state.mode.name, "generation" to state.generation,
          "entries" to state.entries.map { it.memoryFields(it.id in standing) })
      }
      "memoryUses" -> {
        val conversation = agent.state.value
        val run = conversation.messages.singleOrNull { it.role == "assistant" && it.id == args.text("id") }?.runId
        val turn = conversation.transcript.singleOrNull { it.runId == run }
        return turn?.memoryDetails(agent.memory.state.value).orEmpty()
      }
      "mode", "clearMemory", "pauseMemory", "removeMemory", "editMemory", "readMemory", "memorySource" -> {
        require(agent.ready.value) { "长期记忆正在加载" }
        val memory = agent.memory
        val entry = args.optional("id")?.takeIf { it.isNotEmpty() }?.let { id ->
          requireNotNull(memory.state.value.entries.find { it.id == id && it.version == args["version"]?.jsonPrimitive?.long }) {
            "这条记忆已删除或有变更，请重新打开"
          }
        }
        when (op) {
          "readMemory" -> return requireNotNull(entry).memoryFields()
          "memorySource" -> {
            val message = agent.memorySource(requireNotNull(entry)) ?: return null
            val source = requireNotNull(entry.origin)
            return mapOf("id" to source.conversationId, "message" to message.id, "text" to message.text,
              "time" to source.sentAt, "start" to source.start, "end" to source.end,
              "title" to agent.history.value.find { it.id == source.conversationId }?.title)
          }
          "mode" -> memory.mode(MemoryMode.valueOf(args.text("mode")))
          "clearMemory" -> memory.clear(args.getValue("generation").jsonPrimitive.long)
          "pauseMemory" -> memory.pause(requireNotNull(entry))
          "removeMemory" -> memory.remove(requireNotNull(entry))
          "editMemory" -> try {
            val base = entry ?: PersonalMemory("")
            memory.edit(base, args.text("text"), args.optional("kind") ?: base.kind,
              args.optional("status")?.let(PlanStatus::valueOf) ?: base.status,
              args["archived"]?.jsonPrimitive?.booleanOrNull ?: base.archived,
              if ("expiresAt" in args) args["expiresAt"]?.jsonPrimitive?.longOrNull else base.expiresAt,
              if ("eventDate" in args) args.optional("eventDate") else base.eventDate)
          } catch (_: IllegalArgumentException) { error("内容无效、重复或记忆已满，请检查后重试") }
        }
        return null
      }
    }
    lock.withLock {
      val prior = agent.settings.read()
      val next = when (op) {
        "selectModel" -> {
          val model = args.text("model")
          require(model in prior.availableModels()) { "模型列表已更新，请重新选择" }
          prior.copy(model = model, customModels = (prior.customModels + prior.model).distinct())
        }
        "script" -> prior.copy(scriptEnabled = args.flag("enabled"))
        "save" -> prior.copy(
          apiKey = if (args.flag("removeKey")) "" else args.text("key").trim().ifEmpty { prior.apiKey },
          model = args.text("model").trim(), reasoning = AgentReasoning.valueOf(args.text("reasoning")),
          webMode = AgentWebMode.valueOf(args.text("webMode")))
        "server", "removeServer" -> prior.changeServer(args)
        "skill", "removeSkill" -> prior.changeSkill(args)
        else -> error("未知设置")
      }
      agent.settings.save(next)
      return next.publicSettings()
    }
  }
}

internal fun PersonalMemory.memoryFields(standing: Boolean = false) = mapOf(
  "id" to id, "text" to text, "kind" to kind, "paused" to paused, "time" to time,
  "automatic" to automatic, "version" to version, "hasSource" to (origin?.conversationId != null),
  "sentAt" to origin?.sentAt, "eventDate" to eventDate, "status" to status.name,
  "archived" to archived, "expiresAt" to expiresAt, "standing" to standing,
)

// Resolve references on demand. Never read memory text out of a historical tool result.
internal fun AgentTurnTranscript.memoryDetails(state: MemoryState): List<AgentFields> {
  val now = System.currentTimeMillis()
  return memoryUses.filter { it.via == "background" || it.via == "recall" }.map { ref ->
    val current = if (state.mode == MemoryMode.OFF) null else state.entries.singleOrNull {
      it.id == ref.id && it.version == ref.version && it.usable(now)
    }
    mapOf("via" to ref.via, "entry" to current?.memoryFields())
  }
}

private fun AgentSettings.serverToken(args: JsonObject, endpoint: String): String {
  if (args.flag("removeToken")) return ""
  val supplied = args.text("token").trim()
  if (supplied.isNotEmpty()) return supplied
  val old = remoteServers.find { it.id == args.optional("id") } ?: return ""
  return if (parseMcpEndpoint(old.endpoint).toString() == endpoint) old.token else ""
}

internal fun AgentSettings.changeServer(args: JsonObject): AgentSettings {
  val id = args.optional("id")?.ifEmpty { null }
  val old = id?.let { requireNotNull(remoteServers.find { item -> item.id == id }) { "连接已移除" } }
  val rest = remoteServers.filterNot { it.id == id }
  if (args.text("op") == "removeServer") return withMcpServers(rest)
  val endpoint = parseMcpEndpoint(args.text("endpoint").trim()).toString()
  val name = args.text("name").trim()
  require(name.length in 1..64 && rest.none { it.name == name }) { "服务名称不能为空或重复" }
  val token = serverToken(args, endpoint)
  val server = AgentMcpServer(id ?: UUID.randomUUID().toString(), name, endpoint, token, args.flag("enabled"))
  return withMcpServers(if (old == null) rest + server else remoteServers.map { if (it == old) server else it })
}

private fun AgentSettings.changeSkill(args: JsonObject): AgentSettings {
  val id = args.optional("id")?.ifEmpty { null }
  val rest = customSkills.filterNot { it.id == id }
  require(id == null || rest.size < customSkills.size) { "技能已移除" }
  if (args.text("op") == "removeSkill") return copy(customSkills = rest)
  val content = AgentSkillContent(args.text("name"), args.text("description"), args.text("instructions")).trimmed()
  require(content.valid && rest.none { it.content.name == content.name }) { "请检查名称、用途和正文，名称不能重复" }
  val item = AgentCustomSkill(id ?: UUID.randomUUID().toString(), content, args.flag("enabled"),
    args.optional("url")?.ifBlank { null })
  return copy(customSkills = if (id == null) rest + item else customSkills.map { if (it.id == id) item else it })
}
