package com.sextant.app.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

internal class AgentMcpApproval {
  class Request internal constructor(
    val destination: String,
    val tool: String,
    val arguments: String,
    val serverName: String,
    internal val answer: CompletableDeferred<Boolean> = CompletableDeferred(),
  ) {
    fun decide(allow: Boolean) { answer.complete(allow) }
  }

  private val pending = MutableStateFlow<Request?>(null)
  val request = pending.asStateFlow()

  suspend fun confirm(destination: String, tool: String, arguments: String, serverName: String): Boolean {
    val request = Request(destination, tool, arguments, serverName)
    check(pending.compareAndSet(null, request)) { "已有远程工具等待确认" }
    return try { withTimeoutOrNull(120_000) { request.answer.await() } == true }
    finally { pending.compareAndSet(request, null) }
  }
}
