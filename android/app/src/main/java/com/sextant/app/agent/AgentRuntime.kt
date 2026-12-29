package com.sextant.app.agent

import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.quickJs
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

private val piScript by lazy {
  requireNotNull(PiRuntime::class.java.getResourceAsStream("/sextant-pi.js")).bufferedReader().use { it.readText() }
}

/** One Pi loop per attempt. Only the shipped bundle runs in this VM. User scripts use AgentCodeMode. */
internal class PiRuntime(
  private val tools: PiTools,
  private val trace: AgentTraceRecorder?,
  private val checkpoint: suspend (List<JsonObject>, Boolean) -> Unit,
  private val takeSteering: () -> List<JsonObject> = { emptyList() },
  private val memory: AgentMemoryTurn? = null,
  private val request: suspend (List<JsonObject>) -> JsonObject,
) {
  private val additions = mutableListOf<JsonObject>()
  private val pending = ArrayDeque<JsonObject>()
  private var invoked = false
  private var requests = 0
  private var completed = false

  suspend fun run(model: String, runContext: String, recovery: List<JsonObject>): String = withContext(Dispatchers.Default) {
    // QuickJS schedules bindings in its own scope. Run all Android work as children of
    // this attempt so stop/timeout cancel and join outstanding approvals and HTTP calls.
    val attempt = this
    var replay = recovery
    var contextPending = true
    val input = buildJsonObject { put("model", model); put("tools", JsonArray(tools.declarations)) }
    quickJs {
      memoryLimit = 64L * 1024 * 1024
      asyncFunction<String, String>("sextantHost") { data ->
        attempt.async {
          val event = Json.parseToJsonElement(data).jsonObject
          when (event.textField("op")) {
            "steering" -> {
              val extra = takeSteering()
              if (extra.isNotEmpty()) {
                check(pending.isEmpty())
                additions.addAll(extra)
                completed = false
              }
              JsonArray(extra).toString()
            }
            "model" -> {
              check(!completed && pending.isEmpty())
              if (replay.isNotEmpty()) {
                // Re-enter the same Pi validation and tool path without re-requesting the old turn.
                pending.addAll(replay)
                replay = emptyList()
                buildJsonObject { put("tool_calls", JsonArray(pending.toList())) }.toString()
              } else {
                if (contextPending) {
                  additions += chatMessage("system", runContext)
                  checkpoint(additions.toList(), false)
                  contextPending = false
                }
                nextResponse().toString()
              }
            }
            "execute", "result" -> handleTool(event)
            else -> error("未知 Pi 事件")
          }
        }.await()
      }
      evaluate<String>(piScript + "\n'loaded'")
      evaluate<String>("runSextant(JSON.parse(${Json.encodeToString(input.toString())}))")
    }
    check(completed && pending.isEmpty())
    requireNotNull(additions.last().textField("content"))
  }

  private suspend fun nextResponse(): JsonObject {
    check(++requests <= 40) { "已达到本轮模型请求上限" }
    trace?.startModel()
    val reply = try {
      request(additions.toList())
    } catch (error: Exception) {
      if (error !is CancellationException) trace?.finishModel("failed", "模型请求失败")
      throw error
    }
    trace?.finishModel()
    pending.addAll((reply["tool_calls"] as? JsonArray).orEmpty().map { it.jsonObject })
    completed = pending.isEmpty()
    additions += reply
    checkpoint(additions.toList(), completed)
    return reply
  }

  private suspend fun handleTool(event: JsonObject): String {
    val call = pending.first()
    val id = requireNotNull(call.textField("id"))
    val function = call.getValue("function").jsonObject
    val name = requireNotNull(function.textField("name"))
    check(id == event.textField("id") && name == event.textField("name"))
    if (event.textField("op") == "execute") {
      check(!invoked)
      invoked = true
      memory?.checkedState()
      val arguments = event.getValue("args").jsonObject
      val output = when {
        memory?.receipt != null && name != "forget" -> "记忆已变更，请结束本轮，不再执行其他工具"
        memory?.wouldForward(name, arguments) == true -> "未发送。不能将个人记忆转发给外部服务"
        else -> tools.execute(name, arguments)
      }
      return JsonPrimitive(output).toString()
    }
    val failed = event.getValue("error").jsonPrimitive.boolean
    check(invoked || failed)
    val output = requireNotNull(event.textField("text"))
    if (!invoked) trace?.invalidTool(name, function.textField("arguments").orEmpty(), output)
    additions += toolResultMessage(id, name, output, failed)
    checkpoint(additions.toList(), false)
    pending.removeFirst()
    invoked = false
    return "null"
  }
}
