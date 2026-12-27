package com.sextant.app.agent

import com.sextant.app.data.*
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

internal class MemoryApproval {
  class Request(val title: String, val detail: String) {
    val answer = CompletableDeferred<Boolean>()
    fun decide(value: Boolean) { answer.complete(value) }
  }
  private val pending = MutableStateFlow<Request?>(null)
  val request = pending.asStateFlow()
  suspend fun confirm(title: String, detail: String): Boolean {
    val item = Request(title, detail)
    if (!pending.compareAndSet(null, item)) return false
    return try { withTimeoutOrNull(120_000) { item.answer.await() } == true }
    finally { pending.compareAndSet(item, null) }
  }
}

private fun normalized(value: String) = value.lowercase().replace(Regex("[，。！？；、,.!？\\s]+"), "")
private fun similar(a: String, b: String): Boolean {
  val left = normalized(a)
  val right = normalized(b)
  if (left.length >= 3 && right.length >= 3 && (left in right || right in left)) return true
  // Compare purchase objects without generic intent words. Never merge on similarity alone.
  val intent = Regex("我们|准备|打算|计划|想要|一个|一台|[我想买换购新个台]")
  val l = left.replace(intent, "")
  val r = right.replace(intent, "")
  if (l.length >= 2 && r.length >= 2 && (l in r || r in l)) return true
  val x = left.windowed(2).toSet()
  val y = right.windowed(2).toSet()
  return x.isNotEmpty() && y.isNotEmpty() && x.intersect(y).size * 2 >= minOf(x.size, y.size)
}

internal class AgentMemoryActions(private val store: AgentMemoryStore) {
  val state = store.state
  suspend fun mode(value: MemoryMode) = store.change { it.copy(mode = value) }
  suspend fun clear() = store.change { it.copy(entries = emptyList()) }
  suspend fun remove(entry: PersonalMemory) = store.change {
    it.copy(entries = it.entries - entry)
  }
  suspend fun pause(entry: PersonalMemory) = store.change {
    it.copy(entries = it.entries.map { old ->
      if (old == entry) old.copy(paused = !old.paused, version = old.version + 1) else old
    })
  }

  private fun put(current: MemoryState, item: PersonalMemory): MemoryState {
    require(validMemory(item.text) && normalized(item.text).isNotEmpty())
    val rest = current.entries.filterNot { it.id == item.id }
    require(rest.size < 300 && rest.none { normalized(it.text) == normalized(item.text) })
    return current.copy(entries = listOf(item) + rest)
  }

  suspend fun edit(entry: PersonalMemory, text: String) = store.change { current ->
    require(entry.text.isEmpty() || entry in current.entries)
    put(current, entry.copy(text = text.trim(), automatic = false, source = null,
      version = entry.version + 1, time = System.currentTimeMillis()))
  }

  // A run identifies a revision of a user message. Tool call IDs can change on retry.
  suspend fun write(
    action: String, message: AgentMessage, quote: String = "", kind: String = "个人",
    id: String = "", version: Long = 0, active: () -> Boolean,
    confirm: suspend (String, String) -> Boolean, notify: (PersonalMemory) -> Unit,
    usedSkillOrMcp: Boolean = false,
  ): String {
    val snapshot = state.value
    val run = message.runId ?: return "来源无效"
    if (!active() || snapshot.mode == MemoryMode.OFF || message.role != "user") return "记忆不可用"
    val deleting = action == "forget"
    val adding = action == "remember"
    val value = quote.trim()
    if (!adding && !deleting && action != "update_memory") return "操作无效"
    if (!deleting && (!validMemory(value) || normalized(value).length < 2 || value !in message.text ||
        kind !in listOf("偏好", "计划", "交流", "经历", "个人"))) return "未保存，请提供当前用户原话中的完整事实和有效类别"
    val hash = MessageDigest.getInstance("SHA-256").digest(
      listOf(run, message.id, action, id, version, normalized(value)).joinToString("|").encodeToByteArray()
    ).joinToString("") { "%02x".format(it) }
    snapshot.receipts[hash]?.let { receipt ->
      val unchanged = snapshot.entries.any { it.id == receipt.id && it.version == receipt.version }
      return if (unchanged || deleting) "重复请求：${receipt.outcome}" else "此操作已处理，记录后来已变化，不能重放"
    }
    val old = if (adding) null else snapshot.entries.singleOrNull { it.id == id && it.version == version && !it.paused }
      ?: return "目标不存在、已暂停或版本已变化，请重新查询"
    if (!deleting) {
      val same = snapshot.entries.firstOrNull { normalized(it.text) == normalized(value) }
      if (same != null) return if (same.paused) "已有暂停的记忆，不自动恢复" else "相同内容已存在，无需重复保存"
      if (snapshot.entries.any { it.id != old?.id && similar(it.text, value) }) {
        return "已有相似内容，请先 recall 核对，必要时用 update_memory 修改，勿重复新增"
      }
      if (adding && snapshot.entries.size >= 300) return "记忆已满，请先整理"
    }
    val requiresApproval = !adding || snapshot.mode == MemoryMode.MANUAL ||
      message.documents.isNotEmpty() || message.images.isNotEmpty() ||
      message.referencedSkills.isNotEmpty() || message.useMcp || usedSkillOrMcp ||
      Regex("如果|假如|假设|朋友|同事|别记|不要|不想|忘掉|忘记|暂时|[？?]|[0-9]+元").containsMatchIn(message.text)
    if (requiresApproval) {
      val title = when { deleting -> "删除这条记忆？"; adding -> "记住这件事？"; else -> "更新这条记忆？" }
      val detail = when {
        deleting -> old!!.text + "\n\n聊天原文仍会保留。"
        adding -> value
        else -> "原内容：${old!!.text}\n\n新内容：$value"
      }
      if (!confirm(title, detail)) return "用户未确认，不得重试"
    }
    val item = if (deleting) old!! else PersonalMemory(value, kind = kind, automatic = !requiresApproval,
      source = message.id).let { if (old == null) it else it.copy(id = old.id, version = old.version + 1) }
    val outcome = when { deleting -> "已删除"; adding -> "已保存"; else -> "已更新" }
    val receipt = MemoryReceipt(item.id, item.version, outcome)
    return try {
      val applied = store.change(snapshot.generation) { current ->
        if (!active()) return@change current
        val next = if (deleting) current.copy(entries = current.entries - item) else put(current, item)
        next.copy(receipts = current.receipts + (hash to receipt))
      }
      if (!applied) "状态已变化，未执行" else {
        if (adding) notify(item)
        outcome
      }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { "本地写入失败" }
  }
}
