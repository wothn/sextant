package com.sextant.app.nsh

import com.sextant.app.agent.*
import com.sextant.app.data.*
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
      "memory" -> return agent.memory.state.value.let { state -> mapOf(
        "mode" to state.mode.name, "entries" to state.entries.map {
          mapOf("id" to it.id, "text" to it.text, "kind" to it.kind, "paused" to it.paused, "time" to it.time,
            "automatic" to it.automatic, "version" to it.version, "source" to it.source)
        }) }
      "mode", "clearMemory", "pauseMemory", "removeMemory", "editMemory" -> {
        require(agent.ready.value) { "长期记忆正在加载" }
        val memory = agent.memory
        val entry = args.optional("id")?.takeIf { it.isNotEmpty() }?.let { id ->
          requireNotNull(memory.state.value.entries.find { it.id == id && it.version == args["version"]?.jsonPrimitive?.long }) {
            "这条记忆已有变更，请重新打开"
          }
        }
        when (op) {
          "mode" -> memory.mode(MemoryMode.valueOf(args.text("mode")))
          "clearMemory" -> memory.clear()
          "pauseMemory" -> memory.pause(requireNotNull(entry))
          "removeMemory" -> memory.remove(requireNotNull(entry))
          "editMemory" -> try { memory.edit(entry ?: PersonalMemory(""), args.text("text")) }
          catch (_: IllegalArgumentException) { error("内容无效或重复，请检查这条记忆") }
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
        "save" -> prior.copy(
          apiKey = if (args.flag("removeKey")) "" else args.text("key").trim().ifEmpty { prior.apiKey },
          model = args.text("model").trim(), reasoning = AgentReasoning.valueOf(args.text("reasoning")),
          webMode = AgentWebMode.valueOf(args.text("webMode")), scriptEnabled = args.flag("script"))
        "server", "removeServer" -> prior.changeServer(args)
        "skill", "removeSkill" -> prior.changeSkill(args)
        else -> error("未知设置")
      }
      agent.settings.save(next)
      return next.publicSettings()
    }
  }
}

internal fun AgentSettings.changeServer(args: JsonObject): AgentSettings {
  val id = args.optional("id")?.ifEmpty { null }
  val old = id?.let { requireNotNull(remoteServers.find { item -> item.id == id }) { "连接已移除" } }
  val rest = remoteServers.filterNot { it.id == id }
  if (args.text("op") == "removeServer") return withMcpServers(rest)
  val endpoint = parseMcpEndpoint(args.text("endpoint").trim()).toString()
  val name = args.text("name").trim()
  require(name.length in 1..64 && rest.none { it.name == name }) { "服务名称不能为空或重复" }
  val token = when {
    args.flag("removeToken") -> ""
    args.text("token").isNotBlank() -> args.text("token").trim()
    old != null && parseMcpEndpoint(old.endpoint).toString() == endpoint -> old.token
    else -> ""
  }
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
