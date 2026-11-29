package com.sextant.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.ui.unit.dp
import com.sextant.app.data.AppState
import com.sextant.app.data.SextantRepository
import com.sextant.app.data.TransactionType
import com.sextant.app.ui.components.*
import com.sextant.app.ui.theme.SextantColors
import com.sextant.app.ui.util.displayName

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MerchantCategoryRulesScreen(state: AppState, repository: SextantRepository, onNavigateBack: () -> Unit) {
  var query by rememberSaveable { mutableStateOf("") }
  val rules = state.merchantCategoryRules.filter { it.merchantName.contains(query.trim(), ignoreCase = true) }
  var editingKey by rememberSaveable { mutableStateOf<String?>(null) }
  var deletingKey by rememberSaveable { mutableStateOf<String?>(null) }
  var selectedCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
  var parentId by rememberSaveable { mutableStateOf<String?>(null) }
  val save = rememberSaveAction("merchant-rule-edit") { editingKey = null }
  val delete = rememberSaveAction("merchant-rule-delete") { deletingKey = null }
  Column(Modifier.fillMaxSize().imePadding()) {
    Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      SextantIconButton(onClick = onNavigateBack) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回自动记账")
      }
      SectionTitle("商户分类")
    }
    SextantTextField(
      value = query,
      onValueChange = { query = it },
      label = { Text("搜索商户") },
      singleLine = true,
      trailingIcon = if (query.isNotEmpty()) {
        {
          SextantIconButton(onClick = { query = "" }) {
            Icon(Icons.Outlined.Close, contentDescription = "清空搜索")
          }
        }
      } else {
        null
      },
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    )
    LazyColumn(
      modifier = Modifier.weight(1f),
      contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 20.dp + LocalBottomBarInset.current),
    ) {
      item {
        if (rules.isNotEmpty()) {
          Text(
            if (query.isBlank()) "已记住 ${rules.size} 个商户" else "找到 ${rules.size} 个商户",
            color = SextantColors.TextMuted, style = MaterialTheme.typography.labelLarge,
          )
        } else {
          Text(
            if (state.merchantCategoryRules.isEmpty()) "暂无商户规则" else "没有找到匹配的商户",
            style = MaterialTheme.typography.titleMedium,
          )
          if (state.merchantCategoryRules.isEmpty()) {
            Text("编辑消费记录时，勾选「以后该商户也使用此分类」即可添加。",
              color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
      items(rules, key = { it.merchantKey }) { rule ->
        var menuOpen by remember { mutableStateOf(false) }
        Row(
          Modifier.fillMaxWidth().clickable(onClickLabel = "修改分类") {
            selectedCategoryId = rule.categoryId
            parentId = null
            editingKey = rule.merchantKey
          }.heightIn(min = 64.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(Modifier.weight(1f).padding(vertical = 10.dp, horizontal = 4.dp)) {
            Text(rule.merchantName, style = MaterialTheme.typography.titleMedium)
            val category = state.categories.firstOrNull { it.id == rule.categoryId && it.type == TransactionType.Expense }
            Text(category?.displayName(state.categories) ?: "分类已停用或变更，请重新选择",
              color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
          }
          Box {
            SextantIconButton(onClick = { menuOpen = true }) {
              Icon(Icons.Outlined.MoreVert, contentDescription = "${rule.merchantName}的更多操作")
            }
            SextantDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
              SextantDropdownMenuItem(text = { Text("删除规则", color = SextantColors.Danger) }, onClick = {
                menuOpen = false
                deletingKey = rule.merchantKey
              })
            }
          }
        }
      }
    }
  }
  editingKey?.let { key ->
    SextantBottomSheet(onDismissRequest = { editingKey = null },
      sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
      Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("修改商户分类", style = MaterialTheme.typography.titleLarge)
        Text(state.merchantCategoryRules.firstOrNull { it.merchantKey == key }?.merchantName.orEmpty())
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
          CategoryBrowser(categories = state.categories.filter { it.type == TransactionType.Expense },
            parentId = parentId, onParentChange = { parentId = it }, selectedId = selectedCategoryId,
            onSelect = { selectedCategoryId = it?.id })
        }
        SextantButton(onClick = {
          selectedCategoryId?.let { id -> save.launch { repository.updateMerchantCategoryRule(key, id) } }
        }, enabled = state.categories.any { it.id == selectedCategoryId && it.type == TransactionType.Expense } && !save.busy, modifier = Modifier.fillMaxWidth()) {
          Text(if (save.busy) "保存中" else "保存分类")
        }
      }
    }
  }
  deletingKey?.let { key ->
    SextantAlertDialog(onDismissRequest = { deletingKey = null }, title = { Text("删除商户规则？") },
      text = { Text("仅删除记住的分类，已有流水不变。今后该商户将重新使用内置规则，无法匹配时保留未分类。") },
      confirmButton = {
        SextantTextButton(
          onClick = { delete.launch { repository.deleteMerchantCategoryRule(key) } },
          contentColor = SextantColors.Danger,
        ) { Text("删除") }
      },
      dismissButton = { SextantTextButton(onClick = { deletingKey = null }) { Text("取消") } })
  }
}
