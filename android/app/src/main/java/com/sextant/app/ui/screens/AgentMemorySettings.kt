package com.sextant.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sextant.app.agent.AgentMemoryActions
import com.sextant.app.agent.validMemory
import com.sextant.app.data.*
import com.sextant.app.ui.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AgentMemorySettings(store: AgentMemoryActions, conversation: AgentConversation) {
  val state by store.state.collectAsState()
  val scope = rememberCoroutineScope()
  var error by remember { mutableStateOf(false) }
  var query by remember { mutableStateOf("") }
  var editing by remember { mutableStateOf<PersonalMemory?>(null) }
  var deleting by remember { mutableStateOf<PersonalMemory?>(null) }
  var clear by remember { mutableStateOf(false) }
  fun save(change: suspend () -> Unit) {
    scope.launch {
      try { change(); error = false }
      catch (e: CancellationException) { throw e }
      catch (_: Exception) { error = true }
    }
  }
  if (error) Text("保存失败，请检查设备存储或整理记忆后重试。", color = MaterialTheme.colorScheme.error)
  SettingsGroup("长期记忆") {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("记忆加密保存在本机。开启后，相关记忆会随聊天发送给当前模型，切换模型也会保留。智能模式允许六分仪在对话中主动记住日常信息。工具调用会消耗额外 Token。",
        style = MaterialTheme.typography.bodySmall)
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        MemoryMode.entries.forEach { mode ->
          FilterChip(selected = state.mode == mode, onClick = { save { store.mode(mode) } },
            label = { Text(mode.label) })
        }
      }
      Text(when (state.mode) {
        MemoryMode.OFF -> "不读取或新增长期记忆，已有记忆仍保留。"
        MemoryMode.MANUAL -> "在这里添加，或发送「记住，以后叫我小林」。"
        MemoryMode.SMART -> "六分仪可主动记住偏好与计划。也可以说「记住，以后叫我小林」。"
      }, style = MaterialTheme.typography.bodyMedium)
    }
  }
  if (conversation.runId != null) {
    val events = conversation.trace.filter { it.runId == conversation.runId && it.kind == "tool" &&
      it.title in com.sextant.app.agent.memoryToolNames }
    SettingsGroup("最近一轮 · 记忆工具") {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (events.isEmpty()) Text(if (conversation.temporaryMemory) "临时对话已禁用记忆" else "本轮没有记忆工具调用记录",
          style = MaterialTheme.typography.bodyMedium)
        events.forEach { event ->
          Text("${event.title} · ${event.elapsedMillis} ms", style = MaterialTheme.typography.labelMedium)
          Text(event.summary.ifBlank { "未完成" }, style = MaterialTheme.typography.bodyMedium)
        }
      }
    }
  }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text("已保存 · ${state.entries.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    if (state.mode != MemoryMode.OFF) TextButton(onClick = { editing = PersonalMemory("") }) { Text("添加") }
    if (state.entries.isNotEmpty()) TextButton(onClick = { clear = true }) { Text("全部删除") }
  }
  if (state.entries.isNotEmpty()) OutlinedTextField(query, { query = it }, singleLine = true,
    label = { Text("搜索记忆") }, modifier = Modifier.fillMaxWidth())
  state.entries.filter { it.text.contains(query, ignoreCase = true) }.forEach { item ->
    OutlinedCard(Modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp)) {
        val origin = if (item.automatic) "自动" else "手动"
        val date = java.text.DateFormat.getDateInstance().format(java.util.Date(item.time))
        Text("$origin · ${item.kind} · $date" + if (item.paused) " · 已暂停" else "",
          style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(item.text, Modifier.padding(vertical = 8.dp))
        Row {
          TextButton(onClick = { save { store.pause(item) } }) { Text(if (item.paused) "恢复" else "暂停") }
          TextButton(onClick = { editing = item }) { Text("编辑") }
          TextButton(onClick = { deleting = item }) { Text("删除") }
        }
      }
    }
  }
  editing?.let { item ->
    var value by remember(item) { mutableStateOf(item.text) }
    SextantAlertDialog(onDismissRequest = { editing = null }, title = { Text("记忆内容") },
      text = { OutlinedTextField(value, { value = it.take(160) }, isError = value.isNotBlank() && !validMemory(value),
        supportingText = { Text("最多 160 字，请勿填写隐私或凭证") }) },
      confirmButton = { TextButton(enabled = validMemory(value), onClick = {
        save { store.edit(item, value) }
        editing = null
      }) { Text("保存") } },
      dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } })
  }
  if (clear || deleting != null) {
    fun dismiss() { clear = false; deleting = null }
    SextantAlertDialog(onDismissRequest = ::dismiss, title = { Text(if (clear) "删除全部记忆？" else "删除这条记忆？") },
      text = { Text("无法恢复。原聊天记录仍保留，旧对话中仍可看到原文。") },
      confirmButton = { TextButton(onClick = {
        val target = deleting
        save { if (target == null) store.clear() else store.remove(target) }
        dismiss()
      }) { Text("删除") } },
      dismissButton = { TextButton(onClick = ::dismiss) { Text("取消") } })
  }
}
