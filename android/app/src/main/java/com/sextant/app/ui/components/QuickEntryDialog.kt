package com.sextant.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sextant.app.R
import com.sextant.app.data.AppState
import com.sextant.app.data.Category
import com.sextant.app.data.TransactionListItem
import com.sextant.app.data.TransactionType
import com.sextant.app.data.localMillisToUtcPickerMillis
import com.sextant.app.data.withUtcPickerDate
import com.sextant.app.ui.theme.SextantColors
import com.sextant.app.ui.theme.argbColor
import com.sextant.app.ui.util.displayName
import com.sextant.app.ui.util.formatAmountPlain
import com.sextant.app.ui.util.label
import com.sextant.app.ui.util.parseAmountCents
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private enum class EntryPanel { Form, Category, Source }

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun QuickEntryDialog(
  state: AppState,
  editing: TransactionListItem? = null,
  initialPaymentMethodId: String? = null,
  saving: Boolean = false,
  saveError: String? = null,
  onDismiss: () -> Unit,
  onDelete: (() -> Unit)? = null,
  onSubmit: (TransactionType, Long, String?, String?, String, Long, Boolean) -> Unit,
) {
  var type by rememberSaveable(editing?.transaction?.id) { mutableStateOf(editing?.transaction?.type ?: TransactionType.Expense) }
  var amountText by rememberSaveable(editing?.transaction?.id) { mutableStateOf(editing?.transaction?.amountCents?.let(::formatAmountPlain).orEmpty()) }
  var categoryId by rememberSaveable(editing?.transaction?.id) { mutableStateOf(if (editing != null) editing.transaction.categoryId else state.categories.firstOrNull { it.type == TransactionType.Expense }?.id) }
  var paymentMethodId by rememberSaveable(editing?.transaction?.id) {
    val initialMethodId = if (editing != null) {
      editing.transaction.paymentMethodId
    } else {
      initialPaymentMethodId?.takeIf { id -> state.paymentMethods.any { it.id == id } }
        ?: state.paymentMethods.firstOrNull()?.id
    }
    mutableStateOf(initialMethodId)
  }
  var description by rememberSaveable(editing?.transaction?.id) { mutableStateOf(editing?.transaction?.description.orEmpty()) }
  var transactionDate by rememberSaveable(editing?.transaction?.id) { mutableStateOf(editing?.transaction?.transactionDate ?: System.currentTimeMillis()) }
  var rememberMerchant by rememberSaveable(editing?.transaction?.id) { mutableStateOf(false) }
  val merchantName = editing?.transaction?.merchantName
  val canRememberMerchant = !merchantName.isNullOrBlank() && type == TransactionType.Expense &&
    editing.transaction.automationKind == com.sextant.app.data.AutomationKind.Purchase && selectedExpenseCategory(state, categoryId)
  var showDatePicker by rememberSaveable { mutableStateOf(false) }
  var showTimePicker by rememberSaveable { mutableStateOf(false) }
  var showDiscard by rememberSaveable { mutableStateOf(false) }
  var amountError by rememberSaveable { mutableStateOf(false) }
  var amountFocused by remember { mutableStateOf(false) }
  var panel by rememberSaveable { mutableStateOf(EntryPanel.Form) }
  var focusNewAmount by rememberSaveable { mutableStateOf(editing == null && amountText.isEmpty()) }
  val initialFields = remember(editing?.transaction?.id) {
    listOf(
      type.name, amountText, categoryId, paymentMethodId, description, transactionDate, rememberMerchant,
    )
  }
  val dirty = listOf(
    type.name, amountText, categoryId, paymentMethodId, description, transactionDate, rememberMerchant,
  ) != initialFields
  val requestDismiss = {
    if (!saving) {
      if (dirty) showDiscard = true else onDismiss()
    }
  }
  // 分类面板浏览到的父分类。打开面板时回到一级，重新进来不会停在上次钻进去的那一层。
  var browsingParentId by rememberSaveable { mutableStateOf<String?>(null) }
  val typeCategories = state.categories.filter { it.type == type }
  val selectedCategory = typeCategories.firstOrNull { it.id == categoryId }
  val paymentMethodOptions = state.paymentMethods.toMutableList().apply {
    val inactive = editing?.transaction?.paymentMethodId?.let { id ->
      state.allPaymentMethods.firstOrNull { it.id == id && !it.isActive }
    }
    if (inactive != null) add(inactive)
  }
  val selectedMethod = paymentMethodOptions.firstOrNull { it.id == paymentMethodId }
  val currentSaving by rememberUpdatedState(saving)
  val formScroll = rememberScrollState()
  val categoryScroll = rememberScrollState()
  val sourceScroll = rememberScrollState()
  val returnOneLevel = {
    if (panel == EntryPanel.Category && browsingParentId != null) browsingParentId = null
    else panel = EntryPanel.Form
  }
  val sheetState = rememberModalBottomSheetState(
    skipPartiallyExpanded = true,
    confirmValueChange = { it != SheetValue.Hidden || !currentSaving },
  )
  LaunchedEffect(showDiscard) {
    // Material dismisses the sheet before asking whether to discard the draft.
    if (showDiscard && !sheetState.isVisible) sheetState.show()
  }

  SextantBottomSheet(
    onDismissRequest = requestDismiss,
    sheetState = sheetState,
    // Keep boundary flings inside selection lists instead of moving the sheet.
    sheetGesturesEnabled = panel == EntryPanel.Form && !saving,
  ) {
    val focus = LocalFocusManager.current
    val submit = {
      val cents = parseAmountCents(amountText)
      amountError = cents == null
      if (cents != null) {
        focus.clearFocus()
        onSubmit(type, cents, categoryId, paymentMethodId, description.trim(), transactionDate, rememberMerchant && canRememberMerchant)
      }
    }
    BackHandler(enabled = saving) { /* Keep the editor open until the save completes. */ }
    SextantSharedPageContent(
      targetState = panel,
      depth = { if (it == EntryPanel.Form) 0 else 1 },
      modifier = Modifier.fillMaxWidth(),
      backTarget = EntryPanel.Form,
      backEnabled = !saving,
      onBack = { panel = EntryPanel.Form },
    ) { visiblePanel ->
      Column(
        Modifier.fillMaxWidth()
          .padding(horizontal = 24.dp),
      ) {
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
          if (visiblePanel != EntryPanel.Form) {
            val inCategoryChildren = visiblePanel == EntryPanel.Category && browsingParentId != null
            SextantIconButton(onClick = returnOneLevel, enabled = !saving) {
              SymbolIcon(R.drawable.symbol_arrow_back,
                contentDescription = if (inCategoryChildren) "返回全部分类" else "返回记账")
            }
          }
          SextantHeading(
            when (visiblePanel) {
              EntryPanel.Form -> if (editing == null) "记一笔" else "编辑记录"
              EntryPanel.Category -> "选择分类"
              EntryPanel.Source -> "选择来源"
            },
            modifier = Modifier.weight(1f),
          )
          if (visiblePanel == EntryPanel.Form && onDelete != null) {
            SextantTextButton(onClick = onDelete, enabled = !saving) { Text("删除", color = SextantColors.Danger) }
          }
          SextantIconButton(onClick = { if (visiblePanel == EntryPanel.Form) requestDismiss() else panel = EntryPanel.Form }, enabled = !saving) {
            SymbolIcon(R.drawable.symbol_close, contentDescription = if (visiblePanel == EntryPanel.Form) "关闭记账" else "关闭选择",
              modifier = Modifier.size(20.dp))
          }
        }
        // Only the body scrolls. The action stays within reach when the IME or a large font reduces space.
        Column(
          Modifier.weight(1f, fill = visiblePanel != EntryPanel.Form).fillMaxWidth().verticalScroll(when (visiblePanel) {
            EntryPanel.Form -> formScroll
            EntryPanel.Category -> categoryScroll
            EntryPanel.Source -> sourceScroll
          }),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          when (visiblePanel) {
            EntryPanel.Form -> {
              val amountFocus = remember { FocusRequester() }
              val windowInfo = LocalWindowInfo.current
              val keyboard = LocalSoftwareKeyboardController.current
              LaunchedEffect(focusNewAmount, panel) {
                if (focusNewAmount && panel == EntryPanel.Form) {
                  snapshotFlow { sheetState.currentValue == SheetValue.Expanded && windowInfo.isWindowFocused }
                    .first { it }
                  withFrameNanos { }
                  if (amountFocus.requestFocus()) {
                    keyboard?.show()
                    focusNewAmount = false
                  }
                }
              }
              SextantSegmentedButtonGroup(
                options = TransactionType.entries.filter { it != TransactionType.Transfer || type == TransactionType.Transfer },
                selected = type,
                onSelect = { option ->
                  if (!saving) {
                    type = option
                    categoryId = state.categories.firstOrNull { it.type == option && it.parentCategoryId == null }?.id
                  }
                },
                label = { it.label },
                modifier = Modifier.fillMaxWidth(),
              )
              Column(Modifier.padding(top = 6.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${type.label}金额", color = SextantColors.TextSubtle, style = MaterialTheme.typography.labelMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                  Text("¥", style = MaterialTheme.typography.headlineSmall,
                    color = SextantColors.TextMuted, fontWeight = FontWeight.Medium)
                  BasicTextField(
                    value = amountText,
                    readOnly = saving,
                    onValueChange = { amountText = sanitizeAmountInput(it); amountError = false },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                      .focusRequester(amountFocus)
                      .onFocusChanged { amountFocused = it.isFocused }
                      .semantics { contentDescription = "金额" },
                    textStyle = MaterialTheme.typography.headlineLarge.copy(
                      fontWeight = FontWeight.SemiBold, color = SextantColors.Text),
                    keyboardOptions = KeyboardOptions(
                      keyboardType = KeyboardType.Decimal,
                      imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    cursorBrush = SolidColor(SextantColors.Accent),
                    singleLine = true,
                    decorationBox = { inner ->
                      Box(contentAlignment = Alignment.CenterStart) {
                        if (amountText.isEmpty()) Text("0.00", style = MaterialTheme.typography.headlineLarge,
                          fontWeight = FontWeight.SemiBold,
                          color = SextantColors.TextSubtle.copy(alpha = 0.55f))
                        inner()
                      }
                    },
                  )
                }
                SextantDivider(
                  color = when {
                    amountError -> SextantColors.Danger
                    amountFocused -> SextantColors.Accent
                    else -> SextantColors.SurfaceContainerHighest
                  },
                )
                if (amountError) Text("请输入最多两位小数的有效金额", color = SextantColors.Danger,
                  style = MaterialTheme.typography.bodySmall)
              }
              Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // 这两块磁贴是容器变换的起点：点开后外框连续展开成对应的选择面板。
                SextantDetailTile("分类", selectedCategory?.displayName(state.categories) ?: "选择分类",
                  categoryIcon(selectedCategory?.name.orEmpty()),
                  Modifier.weight(1f).then(container("entry-category", MaterialTheme.shapes.medium)),
                  enabled = !saving) {
                  focus.clearFocus()
                  browsingParentId = null
                  panel = EntryPanel.Category
                }
                SextantDetailTile("支付来源", selectedMethod?.name ?: "选择支付来源", R.drawable.symbol_account_balance_wallet,
                  Modifier.weight(1f).then(container("entry-source", MaterialTheme.shapes.medium)),
                  enabled = !saving) {
                  focus.clearFocus()
                  panel = EntryPanel.Source
                }
              }
              if (!merchantName.isNullOrBlank()) {
                Text("已识别商户：$merchantName", color = SextantColors.TextMuted, style = MaterialTheme.typography.bodyMedium)
                if (canRememberMerchant) {
                  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                    value = rememberMerchant, enabled = !saving, role = Role.Switch, onValueChange = { rememberMerchant = it },
                  ), verticalAlignment = Alignment.CenterVertically) {
                    Text("以后该商户也使用此分类", modifier = Modifier.weight(1f))
                    SextantSwitch(checked = rememberMerchant, onCheckedChange = null, enabled = !saving)
                  }
                  Text("保存时记住，仅用于今后的消费记录。", color = SextantColors.TextSubtle, style = MaterialTheme.typography.bodySmall)
                }
              }
              SextantSurface(color = SextantColors.SurfaceContainer) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                  Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    SymbolIcon(R.drawable.symbol_edit_note, contentDescription = null, tint = SextantColors.TextSubtle, modifier = Modifier.size(21.dp))
                    BasicTextField(
                      value = description, onValueChange = { description = it }, singleLine = true,
                      readOnly = saving,
                      textStyle = MaterialTheme.typography.bodyMedium.copy(color = SextantColors.Text),
                      cursorBrush = SolidColor(SextantColors.Accent),
                      modifier = Modifier.weight(1f).padding(vertical = 16.dp).semantics { contentDescription = "备注（可选）" },
                      decorationBox = { inner ->
                        Box {
                          if (description.isEmpty()) Text("添加备注…", color = SextantColors.TextSubtle,
                            style = MaterialTheme.typography.bodyMedium)
                          inner()
                        }
                      },
                    )
                  }
                  SextantDivider(color = SextantColors.SurfaceContainerHighest)
                  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SymbolIcon(R.drawable.symbol_calendar_today, contentDescription = null, tint = SextantColors.TextSubtle, modifier = Modifier.size(20.dp))
                    SextantTextButton(onClick = { focus.clearFocus(); showDatePicker = true }, enabled = !saving, modifier = Modifier.weight(1f)) {
                      Text(SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(transactionDate), color = SextantColors.TextMuted,
                        style = MaterialTheme.typography.bodyMedium)
                    }
                    SextantTextButton(onClick = { focus.clearFocus(); showTimePicker = true }, enabled = !saving) {
                      Text(SimpleDateFormat("HH:mm", Locale.CHINA).format(transactionDate), color = SextantColors.TextMuted,
                        style = MaterialTheme.typography.bodyMedium)
                    }
                  }
                }
              }
            }
            EntryPanel.Category -> {
              // 选择面板是磁贴展开后的容器：同一块底色、同一档圆角，外框连续变形。
              SextantSurface(
                modifier = Modifier.fillMaxWidth()
                  .then(container("entry-category", MaterialTheme.shapes.medium)),
                color = SextantColors.SurfaceContainer,
                shape = MaterialTheme.shapes.medium,
              ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                  Text("${type.label}分类", color = SextantColors.TextSubtle, style = MaterialTheme.typography.labelMedium)
                  CategoryBrowser(categories = typeCategories, parentId = browsingParentId,
                    onParentChange = { browsingParentId = it },
                    showLevelBackButton = false, backEnabled = !saving,
                    selectedId = categoryId, onSelect = { category ->
                    categoryId = category?.id
                    panel = EntryPanel.Form
                  })
                }
              }
            }
            EntryPanel.Source -> {
              SextantSurface(
                modifier = Modifier.fillMaxWidth()
                  .then(container("entry-source", MaterialTheme.shapes.medium)),
                color = SextantColors.SurfaceContainer,
                shape = MaterialTheme.shapes.medium,
              ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                  Text("选择这笔记录的支付来源", color = SextantColors.TextSubtle, style = MaterialTheme.typography.bodyMedium)
                  paymentMethodOptions.forEach { method ->
                    val selected = method.id == paymentMethodId
                    SextantSelectableSurface(
                      selected = selected,
                      onClick = { paymentMethodId = method.id; panel = EntryPanel.Form },
                      role = Role.RadioButton,
                      modifier = Modifier.fillMaxWidth(),
                    ) {
                      Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        CategoryIcon(R.drawable.symbol_account_balance_wallet, argbColor(method.color))
                        Text(method.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        if (selected) SymbolIcon(R.drawable.symbol_check, contentDescription = "已选择", tint = SextantColors.AccentStrong,
                          modifier = Modifier.size(20.dp))
                      }
                    }
                  }
                  if (paymentMethodOptions.isEmpty()) Text("暂无可选来源", color = SextantColors.TextMuted)
                }
              }
            }
          }
          Spacer(Modifier.height(4.dp))
        }
        saveError?.let { message ->
          Text(message, color = SextantColors.Danger, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        SextantButton(onClick = {
            if (visiblePanel != EntryPanel.Form) {
              panel = EntryPanel.Form
            } else {
              submit()
            }
          },
          size = SextantButtonSize.Medium,
          enabled = !saving,
          modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 20.dp),
        ) {
          if (saving) {
            SextantLoadingIndicator(size = 22.dp, color = SextantColors.TextMuted,
              containerColor = SextantColors.SurfaceContainerHighest)
            Spacer(Modifier.width(8.dp))
          }
          Text(if (saving) "保存中" else if (visiblePanel != EntryPanel.Form) "返回记账" else if (editing == null) "记好了" else "保存修改")
        }
      }
    }
  }
  if (showDiscard) {
    SextantAlertDialog(
      onDismissRequest = { showDiscard = false },
      title = { Text("放弃这笔记录？") },
      text = { Text("已经填写的内容不会保存。") },
      confirmButton = {
        SextantTextButton(
          onClick = {
            showDiscard = false
            onDismiss()
          },
          contentColor = SextantColors.Danger,
        ) { Text("放弃") }
      },
      dismissButton = { SextantTextButton(onClick = { showDiscard = false }) { Text("继续编辑") } },
    )
  }
  if (showDatePicker) {
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = localMillisToUtcPickerMillis(transactionDate))
    SextantDatePickerDialog(
      onDismissRequest = { showDatePicker = false },
      confirmButton = {
        SextantTextButton(onClick = {
          pickerState.selectedDateMillis?.let { selected ->
            transactionDate = transactionDate.withUtcPickerDate(selected)
          }
          showDatePicker = false
        }) { Text("确定") }
      },
      dismissButton = { SextantTextButton(onClick = { showDatePicker = false }) { Text("取消") } },
    ) { SextantDatePicker(state = pickerState) }
  }
  if (showTimePicker) {
    val current = Calendar.getInstance().apply { timeInMillis = transactionDate }
    val timeState = rememberTimePickerState(current.get(Calendar.HOUR_OF_DAY), current.get(Calendar.MINUTE), true)
    SextantTimePickerDialog(
      onDismissRequest = { showTimePicker = false },
      confirmButton = {
        SextantTextButton(onClick = {
          transactionDate = Calendar.getInstance().apply {
            timeInMillis = transactionDate
            set(Calendar.HOUR_OF_DAY, timeState.hour)
            set(Calendar.MINUTE, timeState.minute)
          }.timeInMillis
          showTimePicker = false
        }) { Text("确定") }
      },
      dismissButton = { SextantTextButton(onClick = { showTimePicker = false }) { Text("取消") } },
    ) { SextantTimePicker(state = timeState) }
  }
}

/** 金额输入只允许数字和一个小数点，小数最多两位；逗号按小数点处理。 */
private fun sanitizeAmountInput(input: String): String {
  val filtered = buildString {
    var hasDot = false
    input.forEach { char ->
      when {
        char.isDigit() -> append(char)
        (char == '.' || char == ',') && !hasDot -> {
          append('.')
          hasDot = true
        }
      }
    }
  }
  val dotIndex = filtered.indexOf('.')
  return if (dotIndex >= 0 && filtered.length - dotIndex > 3) {
    filtered.substring(0, dotIndex + 3)
  } else {
    filtered
  }
}

private fun selectedExpenseCategory(state: AppState, id: String?): Boolean =
  state.categories.any { it.id == id && it.type == TransactionType.Expense }
