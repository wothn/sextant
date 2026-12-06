package com.sextant.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.sextant.app.R
import com.sextant.app.data.Category
import com.sextant.app.data.SextantRepository
import com.sextant.app.data.TransactionType
import com.sextant.app.ui.theme.SextantColors
import com.sextant.app.ui.theme.argbColor
import com.sextant.app.ui.util.categoryColorOptions
import com.sextant.app.ui.util.label
import kotlinx.coroutines.launch

@Composable
fun CategoryManagement(
  categories: List<Category>,
  repository: SextantRepository,
  onNavigateBack: () -> Unit,
) {
  var editingId by rememberSaveable { mutableStateOf<String?>(null) }
  var pendingArchiveId by rememberSaveable { mutableStateOf<String?>(null) }
  var browsingParentId by rememberSaveable { mutableStateOf<String?>(null) }
  var adding by rememberSaveable { mutableStateOf(false) }
  var type by rememberSaveable { mutableStateOf(TransactionType.Expense) }
  val parent = categories.firstOrNull { it.id == browsingParentId }
  val editing = categories.firstOrNull { it.id == editingId }
  val pendingArchive = categories.firstOrNull { it.id == pendingArchiveId }
  val snackbar = LocalSnackbarHostState.current
  val scope = rememberCoroutineScope()
  val pages = rememberSaveableStateHolder()

  LaunchedEffect(browsingParentId, parent) {
    if (browsingParentId != null && parent == null) browsingParentId = null
  }
  val save = rememberSaveAction("categories") {
    adding = false
    editingId = null
    pendingArchiveId = null
  }
  val childrenByParent = categories.groupBy { it.parentCategoryId }
  SextantSharedPageContent(
    targetState = parent?.id,
    sharedKeys = childrenByParent[null].orEmpty().map { "category-management" to it.id }.toSet(),
    depth = { if (it == null) 0 else 1 },
    backTarget = null,
    onBack = { browsingParentId = null },
  ) { visibleParentId ->
    val parent = categories.firstOrNull { it.id == visibleParentId }
    val visible = childrenByParent[parent?.id].orEmpty().filter { it.type == (parent?.type ?: type) }

    Column(Modifier.fillMaxSize()) {
      SettingsHeader(
        title = parent?.name ?: "分类管理",
        onBack = { if (parent == null) onNavigateBack() else browsingParentId = null },
        sharedTitleKey = parent?.let { "category-management" to it.id } ?: "分类管理",
        backDescription = if (parent == null) "返回设置" else "返回全部分类",
      ) {
        SextantTextButton(onClick = {
          if (parent == null) adding = true else editingId = parent.id
        }) { Text(if (parent == null) "新增分类" else "编辑") }
      }
      pages.SaveableStateProvider(parent?.id ?: type.name) {
        LazyColumn(
          modifier = Modifier.weight(1f),
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(15.dp),
        ) {
          if (parent == null) {
            item {
              SextantSegmentedButtonGroup(
                options = listOf(TransactionType.Expense, TransactionType.Income),
                selected = type,
                onSelect = { type = it },
                label = { it.label },
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
          item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
              if (parent == null) {
                SettingsGroupTitle("${type.label}分类")
              } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                  SettingsGroupTitle("子分类", Modifier.weight(1f))
                  SextantTextButton(onClick = { adding = true }) { Text("新增子分类") }
                }
              }
              if (visible.isEmpty()) {
                if (parent == null) {
                  EmptyCard("暂无${type.label}分类", "新增分类后，就可以在记账时选择。")
                } else {
                  EmptyCard("暂无子分类", "可为「${parent.name}」新增子分类。")
                }
              } else {
                SettingsGroupSurface {
                  visible.forEachIndexed { index, category ->
                    if (index > 0) SettingsDivider()
                    val childCount = childrenByParent[category.id].orEmpty().size
                    Row(
                      Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button) {
                        if (parent == null) browsingParentId = category.id else editingId = category.id
                      }.padding(horizontal = 12.dp, vertical = 8.dp),
                      horizontalArrangement = Arrangement.spacedBy(11.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      SettingsColorMark(argbColor(category.color))
                      SettingsRowCopy(
                        category.name,
                        if (parent == null) "$childCount 个子分类" else null,
                        Modifier.weight(1f),
                        sharedTitleKey = "category-management" to category.id,
                      )
                      if (parent == null) {
                        SymbolIcon(R.drawable.symbol_keyboard_arrow_right, null,
                          Modifier.size(16.dp), tint = SextantColors.TextMuted)
                      } else {
                        Text("编辑", color = SextantColors.AccentStrong, style = MaterialTheme.typography.labelMedium)
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  if (adding || editing != null) {
    val fixedParent = if (adding) parent else null
    CategoryEditor(
      categories = categories,
      initial = editing,
      initialType = type,
      fixedParent = fixedParent,
      saving = save.busy,
      onDismiss = { adding = false; editingId = null },
      onArchive = if (editing != null) ({ pendingArchiveId = editing.id }) else null,
      onSubmit = { name, categoryType, color, includeInSpending, parentId ->
        save.launch {
          if (editing == null) repository.addCategory(name, categoryType, color, includeInSpending, parentId)
          else repository.updateCategory(editing.id, name, categoryType, color, includeInSpending, parentId)
        }
      },
    )
  }

  pendingArchive?.let { category ->
    val kind = if (category.parentCategoryId == null) "分类" else "子分类"
    SextantAlertDialog(
      onDismissRequest = { pendingArchiveId = null },
      title = { Text("停用「${category.name}」？") },
      text = {
        Text(if (category.parentCategoryId == null) "停用后，该分类及其子分类会从记账和预算中移除。"
          else "停用后，该子分类会从记账和预算中移除。")
      },
      confirmButton = {
        SextantTextButton(
          enabled = !save.busy,
          onClick = {
            pendingArchiveId = null
            save.launch {
              repository.archiveCategory(category.id)
              scope.launch {
                val result = snackbar.showSnackbar("已停用「${category.name}」", "撤销", duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) {
                  runCatching { repository.restoreCategory(category.id) }
                    .onFailure { snackbar.showSnackbar("撤销失败，请重试。") }
                }
              }
            }
          },
          contentColor = SextantColors.Danger,
        ) { Text("停用$kind") }
      },
      dismissButton = { SextantTextButton(onClick = { pendingArchiveId = null }) { Text("取消") } },
    )
  }
}

@Composable
private fun CategoryEditor(
  categories: List<Category>,
  initial: Category?,
  initialType: TransactionType,
  fixedParent: Category?,
  saving: Boolean,
  onDismiss: () -> Unit,
  onArchive: (() -> Unit)?,
  onSubmit: (String, TransactionType, Long, Boolean, String?) -> Unit,
) {
  var name by rememberSaveable(initial?.id, fixedParent?.id) { mutableStateOf(initial?.name.orEmpty()) }
  var type by rememberSaveable(initial?.id, fixedParent?.id) { mutableStateOf(fixedParent?.type ?: initial?.type ?: initialType) }
  var color by rememberSaveable(initial?.id, fixedParent?.id) {
    mutableStateOf(initial?.color ?: fixedParent?.color ?: categoryColorOptions.first().first)
  }
  var includeInSpending by rememberSaveable(initial?.id, fixedParent?.id) {
    mutableStateOf(initial?.includeInSpending ?: fixedParent?.includeInSpending ?: true)
  }
  var parentId by rememberSaveable(initial?.id, fixedParent?.id) { mutableStateOf(fixedParent?.id ?: initial?.parentCategoryId) }
  val parentOptions = categories.filter { it.parentCategoryId == null && it.type == type && it.id != initial?.id }
  val title = when {
    initial?.parentCategoryId != null -> "编辑子分类"
    initial != null -> "编辑分类"
    fixedParent != null -> "新增子分类"
    else -> "新增分类"
  }

  SettingsActionSheet(
    title = title, onDismiss = onDismiss, actionLabel = if (saving) "保存中" else "保存",
    actionEnabled = name.isNotBlank() && !saving,
    onAction = { onSubmit(name, type, color, includeInSpending, fixedParent?.id ?: parentId) },
  ) {
    SextantTextField(name, { name = it }, label = { Text("分类名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    if (fixedParent == null) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(TransactionType.Expense, TransactionType.Income).forEach { option ->
          SextantFilterChip(selected = type == option, onClick = {
            type = option
            parentId = null
          }, label = { Text(option.label) })
        }
      }
      SettingsColorPicker(color) { color = it }
      if (parentOptions.isNotEmpty()) {
        Text("上级分类", style = MaterialTheme.typography.labelLarge)
        FlowChips(
          items = listOf<Category?>(null) + parentOptions,
          selectedId = parentId,
          label = { it?.name ?: "无" },
          color = { it?.let { category -> argbColor(category.color) } ?: SextantColors.TextMuted },
          onSelect = { parentId = it?.id },
        )
      }
    }
    fixedParent?.let { parent ->
      SettingsGroupSurface {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically) {
          Text("上级分类", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
          SettingsColorMark(argbColor(parent.color))
          Text(parent.name, style = MaterialTheme.typography.bodyMedium)
        }
      }
    }
    Row(
      Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
        value = includeInSpending, enabled = !saving, role = Role.Switch, onValueChange = { includeInSpending = it },
      ),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text("计入支出统计")
      SextantSwitch(checked = includeInSpending, onCheckedChange = null, enabled = !saving)
    }
    if (onArchive != null) {
      SextantTextButton(onClick = onArchive, enabled = !saving, contentColor = SextantColors.Danger) {
        Text(if (initial?.parentCategoryId == null) "停用分类" else "停用子分类")
      }
    }
  }
}
