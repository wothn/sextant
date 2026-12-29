package com.sextant.app.agent

import com.sextant.app.data.*
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class MemoryApproval {
  class Request(
    val title: String, val detail: String, val approve: String, val target: PersonalMemory?,
  ) {
    val answer = CompletableDeferred<Boolean>()
    fun decide(value: Boolean) { answer.complete(value) }
  }
  private val pending = MutableStateFlow<Request?>(null)
  val request = pending.asStateFlow()
  suspend fun confirm(
    title: String, detail: String, approve: String, target: PersonalMemory?, awaitChange: suspend () -> Unit,
  ): Boolean {
    val item = Request(title, detail, approve, target)
    if (!pending.compareAndSet(null, item)) return false
    return try {
      coroutineScope {
        val invalidation = launch { awaitChange(); item.decide(false) }
        try { withTimeoutOrNull(120_000) { item.answer.await() } == true }
        finally { invalidation.cancel() }
      }
    }
    finally { pending.compareAndSet(item, null) }
  }
}

// Retain the original digest input for receipts written by previous releases.
private fun normalized(value: String) = value.lowercase().replace(Regex("[，。！？；、,.!？\\s]+"), "")
private fun similar(a: String, b: String): Boolean {
  val left = memoryKey(a)
  val right = memoryKey(b)
  if (left.length >= 3 && right.length >= 3 && (left in right || right in left)) return true
  // Compare purchase objects without generic intent words. Never merge on similarity alone.
  val intent = Regex("我们|准备|打算|计划|想要|喜欢|攒钱|一个|一台|[我想买换购新个台]")
  val l = left.replace(intent, "")
  val r = right.replace(intent, "")
  if (l.length >= 2 && r.length >= 2 && (l in r || r in l)) return true
  val x = l.windowed(2).toSet()
  val y = r.windowed(2).toSet()
  return x.isNotEmpty() && y.isNotEmpty() && x.intersect(y).size * 2 >= minOf(x.size, y.size)
}

private fun MemoryState.retire(items: List<PersonalMemory>): MemoryState {
  val origins = items.mapNotNull { it.origin }
  return copy(entries = entries - items.toSet(), retired = retired + origins)
}

internal class AgentMemoryActions(private val store: AgentMemoryStore) {
  val state = store.state
  suspend fun mode(value: MemoryMode) = store.change {
    if (value == it.mode) it else it.copy(mode = value, accessVersion = it.accessVersion + 1)
  }
  suspend fun importMemories(generation: Long, items: List<PersonalMemory>) {
    require(items.isNotEmpty() && items.all { it.paused && it.origin == null && it.source == null })
    check(store.change(generation) { current ->
      require(current.entries.size + items.size <= 300)
      val all = current.entries + items
      require(all.distinctBy { it.id }.size == all.size && all.distinctBy { memoryKey(it.text) }.size == all.size)
      current.copy(entries = all)
    }) { "记忆已有变更，请重新选择文件" }
  }
  suspend fun clear(expected: Long = state.value.generation) {
    check(store.change(expected) { it.retire(it.entries) }) { "记忆已有变更，请核对后再清空" }
  }
  suspend fun remove(entry: PersonalMemory) = store.change {
    require(entry in it.entries) { "这条记忆已有变更，请重新打开" }
    it.retire(listOf(entry))
  }
  suspend fun pause(entry: PersonalMemory) = store.change { current ->
    require(entry in current.entries) { "这条记忆已有变更，请重新打开" }
    current.copy(entries = current.entries.map { old ->
      if (old == entry) old.copy(paused = !old.paused, version = old.version + 1) else old
    })
  }

  private fun put(current: MemoryState, item: PersonalMemory): MemoryState {
    val key = memoryKey(item.text)
    require(item.kind in memoryKinds && validMemory(item.text) && key.isNotEmpty())
    require(item.kind == "计划" || item.status == PlanStatus.ACTIVE)
    val rest = current.entries.filterNot { it.id == item.id }
    require(rest.size < 300 && rest.none { memoryKey(it.text) == key })
    return current.copy(entries = listOf(item) + rest)
  }

  suspend fun edit(
    entry: PersonalMemory, text: String, kind: String = entry.kind, status: PlanStatus = entry.status,
    archived: Boolean = entry.archived, expiresAt: Long? = entry.expiresAt, eventDate: String? = entry.eventDate,
  ) = store.change { current ->
    val creating = entry.text.isEmpty()
    require(if (creating) current.entries.none { it.id == entry.id } else entry in current.entries)
    val changed = !creating && text.trim() != entry.text
    val next = if (changed) current.retire(listOf(entry)) else current
    val updated = entry.copy(text = text.trim(), kind = kind, automatic = false,
      status = if (kind == "计划") status else PlanStatus.ACTIVE, archived = archived,
      expiresAt = expiresAt, eventDate = eventDate?.let { java.time.LocalDate.parse(it).toString() },
      source = entry.source.takeUnless { changed }, origin = entry.origin.takeUnless { changed },
      version = if (creating) 1 else entry.version + 1, time = System.currentTimeMillis())
    put(next, updated)
  }

  // The run is the user message revision. Model tool call IDs are not stable across retries.
  suspend fun write(
    action: String, message: AgentMessage, quote: String = "", kind: String = "个人",
    id: String = "", version: Long = 0, active: () -> Boolean,
    confirm: suspend (String, String) -> Boolean, notify: (PersonalMemory) -> Unit,
    usedSkillOrMcp: Boolean = false, conversationId: String? = null,
    status: PlanStatus? = null, keep: String = "",
    onCommitted: (PersonalMemory) -> Unit = {}, onReplayed: (PersonalMemory) -> Unit = {},
  ): String {
    val snapshot = state.value
    val run = message.runId ?: return "来源无效"
    if (!active() || snapshot.mode == MemoryMode.OFF || message.role != "user") return "记忆不可用"
    val deleting = action == "forget"
    val adding = action == "remember"
    if (!adding && !deleting && action != "update_memory") return "操作无效"
    val own = message.ownText()
    if (!permitsRequest(snapshot.mode, action, own)) return "本轮没有可用于此操作的用户授权或自述，未执行"
    val value = quote.trim()
    val origin = if (deleting) null else message.memoryOrigin(conversationId, value)
    if (!deleting && (origin == null || memoryKey(value).length < 2 || kind !in memoryKinds)) {
      return "未保存，请提供当前用户原话中的完整事实和有效类别"
    }
    if (!deleting && status == null && value.multipleFacts()) return "请拆分为独立事实，每次提供一段完整原话"
    val keyParts = listOf(run, message.id, action, id, version, normalized(value)) +
      listOfNotNull(status?.name, keep.takeIf { it.isNotEmpty() })
    val hash = MessageDigest.getInstance("SHA-256").digest(keyParts.joinToString("|").encodeToByteArray())
      .joinToString("") { "%02x".format(it) }
    snapshot.receipts[hash]?.let { receipt ->
      val unchanged = snapshot.entries.singleOrNull {
        it.id == receipt.id && it.version == receipt.version && it.usable(System.currentTimeMillis())
      }
      if (unchanged != null && adding) onReplayed(unchanged)
      return if (unchanged != null || deleting) "重复请求：${receipt.outcome}" else "此操作已处理，记录后来已变化，不能重放"
    }
    if (origin != null && (snapshot.retired.any { it.overlaps(origin) } ||
        snapshot.receipts.values.any { it.origin?.overlaps(origin) == true })) {
      return "这段原话已经处理，不能重复保存"
    }
    val old = if (adding) null else snapshot.entries.singleOrNull {
      it.id == id && it.version == version && it.usable(System.currentTimeMillis())
    } ?: return "目标不存在、已暂停或版本已变化，请重新查询"
    if (status != null && (old?.kind != "计划" || kind != "计划" || status == old.status)) {
      return "请核对计划及当前状态"
    }
    if (status != null && !status.supportedBy(value)) return "原话未明确这个进度，请先询问用户，不要修改"
    if (deleting && keep.isNotEmpty() && (!old!!.text.containsClause(keep) ||
        !validMemory(keep) || memoryKey(keep).length < 2)) return "保留内容必须是原记录中完整的独立原句，请用户核对"
    if (deleting && keep.isEmpty() && old!!.text.multipleFacts() &&
        !Regex("整条|全都|所有|全部|都忘|都删").containsMatchIn(own)) {
      return "这条记录有多件事，请让用户选择要保留的原句，再用 keep 指定"
    }
    if (!deleting && status == null) {
      val same = snapshot.entries.firstOrNull { memoryKey(it.text) == memoryKey(value) }
      if (same != null) return if (same.paused) "已有暂停的记忆，不自动恢复" else "相同内容已存在，无需重复保存"
      if (snapshot.entries.any {
          it.id != old?.id && (similar(it.text, value) || (kind == "计划" && it.kind == kind &&
            memoryEntities(memoryKey(value)).intersect(memoryEntities(memoryKey(it.text))).isNotEmpty()))
        }) return "已有相似内容，请先 recall 核对，必要时用 update_memory 修改，勿重复新增"
      if (adding && snapshot.entries.size >= 300) return "记忆已满，请先整理"
    }
    val agreement = value.agreement()
    val requiresApproval = !adding || agreement != null || snapshot.mode == MemoryMode.MANUAL ||
      message.documents.isNotEmpty() || message.images.isNotEmpty() ||
      message.referencedSkills.isNotEmpty() || message.useMcp || usedSkillOrMcp ||
      needsMemoryConfirmation(own)
    if (requiresApproval) {
      val title = when {
        deleting -> "删除这条记忆？"
        adding -> "记住这件事？"
        status != null -> "将计划改为「${status.label}」？"
        else -> "更新这条记忆？"
      }
      val detail = when {
        deleting -> old!!.text + (if (keep.isEmpty()) "" else "\n\n仅保留：$keep") +
          "\n\n删除后，六分仪不会再从长期记忆中使用已删除的内容。原聊天仍会保留。"
        adding && agreement != null -> "$value\n\n这条交流约定会在启用记忆的对话中使用。"
        adding -> value
        status != null -> "${old!!.text}\n\n${old.status.label} → ${status.label}\n本次原话：$value"
        else -> "原内容：${old!!.text}\n\n新内容：$value"
      }
      if (!confirm(title, detail)) return "用户未确认，不得重试"
    }
    val now = System.currentTimeMillis()
    val item = when {
      deleting && keep.isEmpty() -> old!!
      deleting -> old!!.copy(text = keep, version = old.version + 1, automatic = false, time = now,
        origin = null, source = null)
      status != null -> old!!.copy(status = status, version = old.version + 1, automatic = false, time = now)
      adding -> PersonalMemory(value, kind = kind, automatic = !requiresApproval, source = message.id, origin = origin)
      else -> old!!.copy(text = value, kind = kind, automatic = false, source = message.id, origin = origin,
        version = old.version + 1, time = now, status = if (kind == "计划") old.status else PlanStatus.ACTIVE)
    }
    val outcome = when {
      deleting -> "已删除"
      adding -> "已保存"
      status != null -> "计划已更新为${status.label}"
      else -> "已更新"
    }
    val receipt = MemoryReceipt(item.id, item.version, outcome, origin)
    val applied = try {
      store.change(snapshot.generation) { current ->
        if (!active() || old?.usable(System.currentTimeMillis()) == false) return@change current
        val base = if (old != null && status == null) current.retire(listOf(old)) else current
        val next = if (deleting && keep.isEmpty()) base else put(base, item)
        next.copy(receipts = current.receipts + (hash to receipt))
      }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { return "本地写入失败" }
    if (!applied) return "状态已变化，未执行"
    onCommitted(item)
    if (adding) notify(item)
    return outcome
  }
}
