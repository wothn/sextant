package com.sextant.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.sextant.app.data.AgentMessage
import com.sextant.app.data.AgentReport
import com.sextant.app.data.AgentReportFormat
import com.sextant.app.data.chartBitmap
import com.sextant.app.data.writeTo
import com.sextant.app.ui.components.LocalSnackbarHostState
import com.sextant.app.ui.components.SextantAlertDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberAgentReports(messages: List<AgentMessage>, onReuse: ((AgentReport, List<Int>) -> Unit)?): (String, Int) -> Unit {
  var messageId by rememberSaveable { mutableStateOf<String?>(null) }
  var reportIndex by rememberSaveable { mutableIntStateOf(0) }
  var saving by rememberSaveable { mutableStateOf(false) }
  var selected by rememberSaveable(messageId, reportIndex) { mutableStateOf(arrayListOf<Int>()) }
  val report = messages.firstOrNull { it.id == messageId }?.reports?.getOrNull(reportIndex)
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val snackbar = LocalSnackbarHostState.current
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val uri = result.data?.data
    saving = false
    if (uri != null && report != null) scope.launch {
      val message = try {
        withContext(Dispatchers.IO) {
          checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { stream ->
            report.writeTo(stream)
          }
        }
        "报告已保存"
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        "保存报告失败，请重试"
      }
      snackbar.showSnackbar(message)
    } else if (uri != null) scope.launch { snackbar.showSnackbar("找不到这份报告，请重新打开") }
  }
  if (report != null && !saving) {
    SextantAlertDialog(
      onDismissRequest = { messageId = null },
      title = { Text("${report.format.label} 预览") },
      text = {
        SelectionContainer(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
          if (report.format == AgentReportFormat.CHART) {
            val chart = remember(report) { report.chartBitmap().asImageBitmap() }
            Image(chart, report.title.ifBlank { "分析图表" }, Modifier.fillMaxWidth())
          } else {
            Column {
              if (onReuse != null && report.columns.firstOrNull() == "对账状态") {
                report.rows.forEachIndexed { index, row ->
                  if (row.firstOrNull()?.content == "待补记") {
                    val line = index + 2
                    Row(verticalAlignment = Alignment.CenterVertically) {
                      Checkbox(checked = line in selected, onCheckedChange = { checked ->
                        selected = ArrayList(if (checked) selected + line else selected - line)
                      })
                      Text("第 ${line - 1} 条 · " + row.drop(1).joinToString(" · ") { it.content },
                        style = MaterialTheme.typography.bodySmall)
                    }
                  }
                }
              }
              Text(report.content, style = MaterialTheme.typography.bodySmall)
            }
          }
        }
      },
      confirmButton = {
        TextButton(onClick = {
          saving = true
          picker.launch(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            type = report.format.mime
            putExtra(android.content.Intent.EXTRA_TITLE, "Sextant-分析-${reportIndex + 1}.${report.format.extension}")
          })
        }) { Text("保存${report.format.label}") }
      },
      dismissButton = {
        if (onReuse != null) TextButton(onClick = { messageId = null; onReuse(report, selected.sorted()) }) {
          Text(if (selected.isEmpty()) "用于下一条消息" else "继续补记")
        }
        else TextButton(onClick = { messageId = null }) { Text("关闭") }
      },
    )
  }
  return { id, index ->
    messageId = id
    reportIndex = index
  }
}
