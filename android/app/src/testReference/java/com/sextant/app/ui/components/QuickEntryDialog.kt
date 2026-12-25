package com.sextant.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.SheetState
import androidx.compose.ui.composed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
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
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private enum class EntryPanel { Form, Category, Source }

// Resolve insets inside Material's dialog window. Its parent already applies imePadding.
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
private fun Modifier.enterWithKeyboard(state: SheetState) = composed {
  val ime = WindowInsets.ime
  val target = WindowInsets.imeAnimationTarget
  val density = LocalDensity.current
  val fallback = remember { Animatable(0f) }
  var finished by remember { mutableStateOf(false) }
  fun progress(): Float {
    val end = target.getBottom(density)
    val fraction = if (end > 0) ime.getBottom(density).toFloat() / end else 0f
    return maxOf(fraction.coerceIn(0f, 1f), fallback.value)
  }
  val window = LocalWindowInfo.current
  LaunchedEffect(state, window) {
    // Cold starts can spend several frames creating the dialog before the IME can respond.
    snapshotFlow { window.isWindowFocused }.first { it }
    snapshotFlow { ime.getBottom(density) to target.getBottom(density) }
      .collectLatest { (current, end) ->
        if (end > 0 && current >= end || finished) return@collectLatest
        // Only take over if the keyboard is absent or its animation stalls.
        delay(if (end > 0) 350L else 1000L)
        fallback.snapTo(progress())
        fallback.animateTo(1f, tween(220))
      }
  }
  LaunchedEffect(state) {
    snapshotFlow { progress() >= 1f }.first { it }
    fallback.snapTo(1f)
    snapshotFlow { state.currentValue == SheetValue.Expanded }.first { it }
    finished = true
  }
  if (finished) this else layout { measurable, constraints ->
    val sheet = measurable.measure(constraints)
    layout(sheet.width, sheet.height) {
      // Replace the independent slide from the bottom with the IME's current fraction.
      val top = constraints.maxHeight - sheet.height * progress()
      val shift = if (state.hasExpandedState) top - state.requireOffset() else 0f
      sheet.placeRelative(0, shift.roundToInt())
    }
  }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
  val amountState = rememberSaveable(editing?.transaction?.id, saver = TextFieldState.Saver) {
    TextFieldState(editing?.transaction?.amountCents?.let(::formatAmountPlain).orEmpty())
  }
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
  val descriptionState = rememberSaveable(editing?.transaction?.id, saver = TextFieldState.Saver) {
    TextFieldState(editing?.transaction?.description.orEmpty())
  }
  // 输入框状态是唯一来源；提交、草稿比对和占位符都从它派生出字符串。
  val amountText = amountState.text.toString()
  val description = descriptionState.text.toString()
  var transactionDate by rememberSaveable(editing?.transaction?.id) { mutableStateOf(editing?.transaction?.transactionDate ?: System.currentTimeMillis()) }
  var rememberMerchant by rememberSaveable(editing?.transaction?.id) { mutableStateOf(false) }
  val merchantName = editing?.transaction?.merchantName
  val canRememberMerchant = !merchantName.isNullOrBlank() && type == TransactionType.Expense &&
    editing.transaction.automationKind == com.sextant.app.data.AutomationKind.Purchase && selectedExpenseCategory(state, categoryId)
  var showDatePicker by rememberSaveable { mutableStateOf(false) }
  var showTimePicker by rememberSaveable { mutableStateOf(false) }
  var showDiscard by rememberSaveable { mutableStateOf(false) }
  var amountError by rememberSaveable { mutableStateOf(false) }
  // 旧写法在 onValueChange 里顺手清掉错误提示；改成状态驱动后用文本变化触发同样的行为。
  LaunchedEffect(amountState) {
    snapshotFlow { amountState.text.toString() }.collect { amountError = false }
  }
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
  var formHeightPx by rememberSaveable { mutableIntStateOf(0) }
  val formScroll = rememberScrollState()
  val categoryScroll = rememberScrollState()
  val sourceScroll = rememberScrollState()
  val returnOneLevel = {
    if (panel == EntryPanel.Category && browsingParentId != null) browsingParentId = null
    else panel = EntryPanel.Form
  }
  val sheetState = rememberBottomSheetState(
    initialValue = SheetValue.Hidden,
    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    confirmValueChange = { it != SheetValue.Hidden || !currentSaving },
  )
  LaunchedEffect(showDiscard) {
    // Material dismisses the sheet before asking whether to discard the draft.
    if (showDiscard && !sheetState.isVisible) sheetState.show()
  }

  SextantBottomSheet(
    modifier = if (remember { focusNewAmount }) Modifier.enterWithKeyboard(sheetState) else Modifier,
    onDismissRequest = requestDismiss,
    sheetState = sheetState,
    // Keep boundary flings inside selection lists instead of moving the sheet.
    sheetGesturesEnabled = panel == EntryPanel.Form && !saving,
  ) {
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    val focus = LocalFocusManager.current
    val submit = {
      val cents = parseAmountCents(amountText)
      amountError = cents == null
      if (cents != null) {
        focus.clearFocus()
        onSubmit(type, cents, categoryId, paymentMethodId, description.trim(), transactionDate, rememberMerchant && canRememberMerchant)
      }
    }
    BackHandler(enabled = imeVisible && !saving) { keyboard?.hide() }
    BackHandler(enabled = saving) { /* Keep the editor open until the save completes. */ }
    SextantPageContent(
      targetState = panel,
      depth = { if (it == EntryPanel.Form) 0 else 1 },
      modifier = Modifier.fillMaxWidth(),
      backTarget = EntryPanel.Form,
      backEnabled = !saving,
      onBack = { panel = EntryPanel.Form },
      fadeInPlace = true,
    ) { visiblePanel ->
      // 只测量记账表单。选择页沿用它的高度，长列表由中间的滚动区承载。
      val panelSize = when {
        visiblePanel == EntryPanel.Form -> Modifier.onSizeChanged { formHeightPx = it.height }
        formHeightPx > 0 -> Modifier.height(with(LocalDensity.current) { formHeightPx.toDp() })
        else -> Modifier
      }
      Column(
        panelSize.fillMaxWidth().padding(horizontal = 24.dp),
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
              LaunchedEffect(focusNewAmount, panel) {
                if (focusNewAmount && panel == EntryPanel.Form) {
                  // Establish the text input session as the sheet enters composition.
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
                    state = amountState,
                    readOnly = saving,
                    inputTransformation = AmountInputTransformation,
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
                    onKeyboardAction = { submit() },
                    cursorBrush = SolidColor(SextantColors.Accent),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    decorator = { inner ->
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
                SextantDetailTile("分类", selectedCategory?.displayName(state.categories) ?: "选择分类",
                  categoryIcon(selectedCategory?.name.orEmpty()),
                  Modifier.weight(1f),
                  enabled = !saving) {
                  focus.clearFocus()
                  browsingParentId = null
                  panel = EntryPanel.Category
                }
                SextantDetailTile("支付来源", selectedMethod?.name ?: "选择支付来源", R.drawable.symbol_account_balance_wallet,
                  Modifier.weight(1f),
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
                      state = descriptionState, lineLimits = TextFieldLineLimits.SingleLine,
                      readOnly = saving,
                      textStyle = MaterialTheme.typography.bodyMedium.copy(color = SextantColors.Text),
                      cursorBrush = SolidColor(SextantColors.Accent),
                      modifier = Modifier.weight(1f).padding(vertical = 16.dp).semantics { contentDescription = "备注（可选）" },
                      decorator = { inner ->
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
              SextantSurface(
                modifier = Modifier.fillMaxWidth(),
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
                modifier = Modifier.fillMaxWidth(),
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

/**
 * 把 [sanitizeAmountInput] 接到输入框上。
 *
 * 状态驱动的输入框不再有 onValueChange，过滤要在 InputTransformation 里对整段文本做。
 * 只有真的被改写时才动缓冲区，改写后把光标放回末尾——金额基本是从左往右输入的，
 * 这样不会把光标丢在已经被过滤掉的位置上。
 */
private object AmountInputTransformation : InputTransformation {
  override fun TextFieldBuffer.transformInput() {
    val original = asCharSequence().toString()
    val sanitized = sanitizeAmountInput(original)
    if (sanitized != original) {
      replace(0, length, sanitized)
      placeCursorAtEnd()
    }
  }
}

private fun selectedExpenseCategory(state: AppState, id: String?): Boolean =
  state.categories.any { it.id == id && it.type == TransactionType.Expense }
