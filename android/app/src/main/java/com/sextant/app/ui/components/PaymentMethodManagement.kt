package com.sextant.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sextant.app.data.PaymentMethod
import com.sextant.app.data.SextantRepository
import com.sextant.app.ui.theme.SextantColors
import com.sextant.app.ui.theme.argbColor
import com.sextant.app.ui.util.categoryColorOptions
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

@Composable
fun PaymentMethodManagement(
  methods: List<PaymentMethod>,
  repository: SextantRepository,
  onNavigateBack: () -> Unit,
) {
  var showAdd by rememberSaveable { mutableStateOf(false) }
  var editingId by rememberSaveable { mutableStateOf<String?>(null) }
  var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
  var pendingStatusId by rememberSaveable { mutableStateOf<String?>(null) }
  val editing = methods.firstOrNull { it.id == editingId }
  val pendingDelete = methods.firstOrNull { it.id == pendingDeleteId }
  val pendingStatus = methods.firstOrNull { it.id == pendingStatusId }
  val snackbar = LocalSnackbarHostState.current
  val scope = rememberCoroutineScope()
  val statusNotice = remember { mutableStateOf<Job?>(null) }
  val save = rememberSaveAction("payments") {
    showAdd = false
    editingId = null
    pendingDeleteId = null
    pendingStatusId = null
  }

  Column(Modifier.fillMaxSize()) {
    SettingsHeader("来源管理", onNavigateBack, backDescription = "返回设置") {
      SextantTextButton(onClick = { showAdd = true }) { Text("新增来源") }
    }
    LazyColumn(
      modifier = Modifier.weight(1f),
      contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(15.dp),
    ) {
      listOf(true, false).forEach { active ->
        val group = methods.filter { it.isActive == active }
        val label = if (active) "使用中" else "已停用"
        item(key = "group:$active") {
          if (group.isEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              SettingsGroupTitle("$label · 0 个")
              Text("暂无${label}的来源", Modifier.padding(horizontal = 4.dp),
                color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
            }
          } else {
            SettingsGroup("$label · ${group.size} 个") {
              group.forEachIndexed { index, method ->
                key(method.id) {
                  if (index > 0) SettingsDivider()
                  PaymentMethodRow(method, onEdit = { editingId = method.id },
                    onStatus = { pendingStatusId = method.id }, enabled = !save.busy)
                }
              }
            }
          }
        }
      }
      item {
        Text("停用的来源会从记账和筛选中移除，历史流水仍保留来源名称。",
          Modifier.padding(horizontal = 4.dp), color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
      }
    }
  }

  if (showAdd || editing != null) {
    val canDelete = editing != null && !editing.isBuiltIn && editing.transactionCount == 0L
    PaymentMethodEditor(
      methods = methods,
      initial = editing,
      saving = save.busy,
      onDismiss = { showAdd = false; editingId = null },
      onDelete = if (canDelete) ({ pendingDeleteId = editing.id }) else null,
      onSubmit = { name, color ->
        save.launch {
          if (editing == null) repository.addPaymentMethod(name, color)
          else repository.updatePaymentMethod(editing.id, name, color)
        }
      },
    )
  }

  pendingStatus?.let { method ->
    val active = !method.isActive
    val action = if (active) "启用" else "停用"
    SextantAlertDialog(
      onDismissRequest = { pendingStatusId = null },
      title = { Text("$action「${method.name}」？") },
      text = { Text(if (active) "启用后将重新出现在记账和筛选中。" else "停用后将从记账和筛选中隐藏，历史流水仍保留。") },
      confirmButton = {
        SextantTextButton(enabled = !save.busy, contentColor = if (active) SextantColors.AccentStrong else SextantColors.Danger,
          onClick = {
            pendingStatusId = null
            save.launch {
              repository.setPaymentMethodActive(method.id, active)
              statusNotice.value?.cancel()
              statusNotice.value = scope.launch {
                val result = snackbar.showSnackbar("已$action「${method.name}」", "撤销", duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) {
                  runCatching { repository.setPaymentMethodActive(method.id, !active) }
                    .onFailure { snackbar.showSnackbar("撤销失败，请重试。") }
                }
              }
            }
          }) { Text(action) }
      },
      dismissButton = { SextantTextButton(onClick = { pendingStatusId = null }) { Text("取消") } },
    )
  }

  pendingDelete?.let { method ->
    SextantAlertDialog(
      onDismissRequest = { pendingDeleteId = null },
      title = { Text("删除「${method.name}」？") },
      text = { Text("这个来源尚未被流水使用，删除后无法恢复。") },
      confirmButton = {
        SextantTextButton(
          enabled = !save.busy,
          onClick = {
            pendingDeleteId = null
            save.launch { repository.deletePaymentMethod(method.id) }
          },
          contentColor = SextantColors.Danger,
        ) { Text("删除") }
      },
      dismissButton = { SextantTextButton(onClick = { pendingDeleteId = null }) { Text("取消") } },
    )
  }
}

@Composable
private fun PaymentMethodRow(
  method: PaymentMethod,
  onEdit: () -> Unit,
  onStatus: () -> Unit,
  enabled: Boolean,
) {
  val details = buildList {
    if (method.isBuiltIn) add("内置来源")
    if (method.transactionCount > 0) add("${method.transactionCount} 笔流水")
  }.joinToString(" · ").ifEmpty { null }
  val action = if (method.isActive) "停用" else "启用"
  Row(
    Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    SettingsColorMark(argbColor(method.color))
    SettingsRowCopy(method.name, details, Modifier.weight(1f))
    FlowRow(Modifier.widthIn(max = 144.dp), horizontalArrangement = Arrangement.End) {
      SextantTextButton(onClick = onEdit, enabled = enabled, modifier = Modifier.semantics {
        contentDescription = "编辑${method.name}"
      }) { Text("编辑") }
      SextantTextButton(onClick = onStatus, enabled = enabled, modifier = Modifier.semantics {
        contentDescription = "$action${method.name}"
      }) { Text(action) }
    }
  }
}

@Composable
private fun PaymentMethodEditor(
  methods: List<PaymentMethod>,
  initial: PaymentMethod?,
  saving: Boolean,
  onDismiss: () -> Unit,
  onDelete: (() -> Unit)?,
  onSubmit: (String, Long) -> Unit,
) {
  var name by rememberSaveable(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
  var color by rememberSaveable(initial?.id) { mutableStateOf(initial?.color ?: categoryColorOptions.first().first) }
  val trimmedName = name.trim()
  val nameError = when {
    trimmedName.length > 40 -> "名称不能超过 40 个字符"
    methods.any { it.id != initial?.id && it.name.equals(trimmedName, ignoreCase = true) } -> "这个来源名称已存在"
    else -> null
  }
  SettingsActionSheet(
    title = if (initial == null) "新增来源" else "编辑来源",
    onDismiss = onDismiss,
    actionLabel = if (saving) "保存中" else "保存",
    actionEnabled = trimmedName.isNotEmpty() && nameError == null && !saving,
    onAction = { onSubmit(trimmedName, color) },
  ) {
    SextantTextField(
      value = name,
      onValueChange = { name = it },
      label = { Text("来源名称") },
      placeholder = { Text("例如：信用卡、公司报销") },
      singleLine = true,
      isError = nameError != null,
      supportingText = nameError?.let { message -> ({ Text(message) }) },
      modifier = Modifier.fillMaxWidth(),
    )
    SettingsColorPicker(color) { color = it }
    if (onDelete != null) {
      SextantTextButton(onClick = onDelete, enabled = !saving, contentColor = SextantColors.Danger) { Text("删除来源") }
    }
  }
}
