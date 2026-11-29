package com.sextant.app.ui.screens

import com.sextant.app.agent.PUBLIC_WEB_SEARCH
import com.sextant.app.agent.PUBLIC_WEB_FETCH

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sextant.app.data.AgentTraceEntry
import com.sextant.app.ui.util.agentElapsedTime
import kotlinx.coroutines.flow.collect
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun AgentProcess(runId: String, entries: List<AgentTraceEntry>, running: Boolean, status: String, activity: String) {
  val visibleEntries = remember(entries) {
    entries.filter { it.kind != "model" || it.reasoning.isNotBlank() || it.summary.isNotBlank() }
  }
  val hasDetails = visibleEntries.isNotEmpty()
  if (!hasDetails && !running && status !in setOf("failed", "cancelled", "interrupted")) return
  // An explicit choice survives streaming updates, completion and scrolling off screen.
  var expandedOverride by rememberSaveable(runId) { mutableStateOf<Boolean?>(null) }
  val expanded = hasDetails && (expandedOverride ?: running)
  val failed = status == "failed"
  val label = when {
    running -> activity.ifBlank { "正在思考…" }
    failed -> "执行失败"
    status == "cancelled" -> "已停止"
    status == "interrupted" -> "已中断"
    else -> "思考过程"
  }
  val elapsed = entries.sumOf { it.elapsedMillis }
  val tools = entries.count { it.kind == "tool" }
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val expandControl = if (hasDetails) {
    Modifier.semantics { stateDescription = if (expanded) "已展开" else "已收起" }
      .clickable(role = Role.Button, onClickLabel = if (expanded) "收起执行过程" else "展开执行过程") {
        expandedOverride = !expanded
      }
  } else Modifier
  Column(Modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth().then(expandControl).heightIn(min = 48.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      if (running) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp, color = muted)
      else if (failed) Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
      Text(
        text = buildList {
          add(label)
          if (!running && elapsed > 0) add(agentElapsedTime(elapsed))
          if (tools > 0) add("${tools} 次工具调用")
        }.joinToString(" · "),
        style = MaterialTheme.typography.labelMedium,
        color = if (failed) MaterialTheme.colorScheme.error else muted,
        modifier = Modifier.weight(1f),
      )
      if (hasDetails) Icon(if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
        null, Modifier.size(18.dp), tint = muted)
    }
    AnimatedVisibility(expanded) {
      AgentProcessBody(visibleEntries, running)
    }
  }
}

@Composable
private fun AgentProcessBody(entries: List<AgentTraceEntry>, running: Boolean) {
  val scroll = rememberScrollState()
  if (running) {
    LaunchedEffect(scroll) {
      var previousMax = scroll.maxValue
      snapshotFlow { scroll.maxValue }.collect { max ->
        if (!scroll.isScrollInProgress && max != Int.MAX_VALUE && (previousMax == Int.MAX_VALUE || scroll.value >= previousMax)) {
          scroll.scrollTo(max)
        }
        previousMax = max
      }
    }
  }
  val railColor = MaterialTheme.colorScheme.outlineVariant
  val scrolling = if (running) Modifier.heightIn(max = 180.dp).verticalScroll(scroll) else Modifier
  Column(
    Modifier.fillMaxWidth().padding(start = 6.dp)
      .drawBehind {
        val center = 1.dp.toPx()
        drawLine(railColor, Offset(center, 0f), Offset(center, size.height), strokeWidth = 2.dp.toPx())
      }
      .then(scrolling).padding(start = 14.dp, bottom = 4.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    entries.forEach { entry ->
      key(entry.id) {
        if (entry.kind == "model") AgentReasoning(entry)
        else AgentToolEntry(entry)
      }
    }
  }
}

@Composable
private fun AgentReasoning(entry: AgentTraceEntry) {
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  if (entry.reasoning.isNotBlank()) SelectionContainer {
    Text(entry.reasoning, style = MaterialTheme.typography.bodySmall, color = muted)
  }
  if (entry.summary.isNotBlank()) Text(
    entry.summary,
    style = MaterialTheme.typography.bodySmall,
    color = if (entry.status == "failed") MaterialTheme.colorScheme.error else muted,
  )
  if (entry.truncated) Text("展示内容已截断", style = MaterialTheme.typography.labelSmall, color = muted)
}

@Composable
private fun AgentToolEntry(entry: AgentTraceEntry) {
  var expanded by rememberSaveable(entry.id) { mutableStateOf(false) }
  val busy = entry.status == "running"
  val failed = entry.status == "failed"
  val muted = MaterialTheme.colorScheme.onSurfaceVariant
  val title = when (entry.title) {
    "inspect_ledger_schema" -> "读取账本结构"
    "query_ledger" -> "查询账本"
    PUBLIC_WEB_SEARCH -> "联网搜索"
    PUBLIC_WEB_FETCH -> "抓取公开网页"
    "prepare_transaction_change" -> "准备记账变更"
    "show_ledger_details" -> "整理账本明细"
    else -> entry.title
  }
  val summary = entry.summary.ifBlank { if (busy) "正在执行…" else "查看参数与结果" }
  Column(Modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth().semantics { stateDescription = if (expanded) "已展开" else "已收起" }
        .clickable(role = Role.Button, onClickLabel = if (expanded) "收起$title" else "展开$title") { expanded = !expanded }
        .heightIn(min = 48.dp).padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(if (failed) Icons.Outlined.ErrorOutline else Icons.Outlined.Terminal,
        null, Modifier.size(16.dp), tint = if (failed) MaterialTheme.colorScheme.error else muted)
      Text(title, style = MaterialTheme.typography.bodySmall, color = muted)
      Text("· $summary", style = MaterialTheme.typography.bodySmall,
        color = if (failed) MaterialTheme.colorScheme.error else muted.copy(alpha = 0.8f),
        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
      if (!busy && entry.elapsedMillis > 0) Text(agentElapsedTime(entry.elapsedMillis),
        style = MaterialTheme.typography.labelSmall, color = muted)
      Icon(if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, null,
        Modifier.size(16.dp), tint = muted)
    }
    AnimatedVisibility(expanded) {
      Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, bottom = 8.dp)) {
        Column(Modifier.padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(entry.title, style = MaterialTheme.typography.labelSmall, color = muted)
          if (entry.arguments.isNotBlank()) AgentToolContent("参数", entry.arguments)
          if (entry.result.isNotBlank()) AgentToolContent("结果", entry.result)
          else if (busy) Text("等待工具返回结果…", style = MaterialTheme.typography.bodySmall, color = muted)
          if (entry.summary.isNotBlank()) Text(entry.summary, style = MaterialTheme.typography.bodySmall,
            color = if (failed) MaterialTheme.colorScheme.error else muted)
          if (entry.truncated) Text("展示内容已截断", style = MaterialTheme.typography.labelSmall, color = muted)
        }
      }
    }
  }
}

@Composable
private fun AgentToolContent(label: String, value: String) {
  Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  SelectionContainer {
    Text(remember(value) { prettyJson(value) }, modifier = Modifier.horizontalScroll(rememberScrollState()),
      style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
  }
}

private fun prettyJson(value: String): String = runCatching {
  if (value.trimStart().startsWith("[")) JSONArray(value).toString(2) else JSONObject(value).toString(2)
}.getOrDefault(value)
