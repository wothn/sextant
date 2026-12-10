package com.sextant.app.data

import com.sextant.app.ui.util.categoryColorOptions
import com.sextant.app.ui.util.formatAmountPlain
import com.sextant.app.ui.util.label
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate

@Serializable
enum class ManagementOperation {
  SetBudget, ClearBudget, AddCategory, EditCategory, ArchiveCategory, RestoreCategory,
  AddMethod, EditMethod, EnableMethod, DisableMethod, DeleteMethod,
  AddRecurring, EditRecurring, PauseRecurring, ResumeRecurring, DeleteRecurring,
}

@Serializable
data class ManagementChange(
  val operation: ManagementOperation,
  val id: String? = null,
  val name: String? = null,
  val amountCents: Long? = null,
  val scope: String? = null,
  val categoryId: String? = null,
  val paymentMethodId: String? = null,
  val parentId: String? = null,
  val type: String? = null,
  val color: Long? = null,
  val includeInSpending: Boolean? = null,
  val cycle: String? = null,
  val customDays: Int? = null,
  val startDate: String? = null,
  val endDate: String? = null,
  val note: String? = null,
)

internal class ManagementPlan(val preview: String, val snapshot: String, val apply: suspend () -> Unit)

internal suspend fun SextantRepository.managementPlan(a: ManagementChange): ManagementPlan {
  val fields = Json.encodeToJsonElement(a).jsonObject.keys - "operation"
  val editableFields = when (a.operation) {
    ManagementOperation.SetBudget -> setOf("categoryId", "scope", "amountCents")
    ManagementOperation.ClearBudget -> setOf("categoryId", "scope")
    ManagementOperation.AddCategory, ManagementOperation.EditCategory -> setOf("name", "type", "color", "includeInSpending", "parentId")
    ManagementOperation.AddMethod, ManagementOperation.EditMethod -> setOf("name", "color")
    ManagementOperation.AddRecurring, ManagementOperation.EditRecurring -> setOf("name", "amountCents", "cycle", "customDays", "startDate",
      "endDate", "categoryId", "paymentMethodId", "note")
    else -> emptySet()
  }
  val needsId = a.operation !in setOf(ManagementOperation.AddCategory, ManagementOperation.AddRecurring, ManagementOperation.AddMethod,
    ManagementOperation.SetBudget, ManagementOperation.ClearBudget)
  require(needsId == (a.id != null) && (fields - "id" - editableFields).isEmpty()) { "操作与参数不匹配，请核对目标和字段" }
  val categories = database.categoryDao().listAllForBackup()
  val methods = database.paymentMethodDao().listAllForBackup()
  fun amount() = requireNotNull(a.amountCents).also { require(it > 0) { "金额必须大于零" } }
  fun money(cents: Long) = "¥" + formatAmountPlain(cents)
  fun name(previous: String?) = (a.name ?: previous).orEmpty().trim().also { require(it.isNotBlank()) { "名称不能为空" } }
  fun date(s: String) = LocalDate.parse(s).toStartOfDayMillis()
  fun category(id: String) = categories.single { it.id == id }
  fun color(previous: Long?): Long {
    require(a.color == null || categoryColorOptions.any { it.first == a.color }) { "请选择设置页提供的颜色" }
    return a.color ?: previous ?: categoryColorOptions.first().first
  }
  val op = a.operation
  return when (op) {
    ManagementOperation.SetBudget, ManagementOperation.ClearBudget -> {
      require(a.id == null) { "分类预算请指定 categoryId" }
      val target = a.categoryId?.let { category(it).also { c -> require(c.isActive && c.includeInSpending && c.type == TransactionType.Expense) } }
      val scope = BudgetScope.entries.single { it.name == a.scope }
      val cents = if (op == ManagementOperation.ClearBudget) 0L else amount()
      val rules = database.budgetRuleDao().listAll().filter { it.categoryId == a.categoryId.orEmpty() }
      val month = LedgerFilter.currentMonth().rangeStart
      val preview = "${target?.name ?: "总"}预算 · ${scope.label} · ${if (cents == 0L) "清除" else money(cents)}"
      ManagementPlan(preview, "$month|$rules|$target") {
        if (target == null) {
          if (cents == 0L) clearMonthlyBudget(scope) else setMonthlyBudget(cents, scope)
        } else if (cents == 0L) clearBudget(target.id, scope) else upsertBudget(target.id, cents, scope)
      }
    }
    ManagementOperation.AddCategory, ManagementOperation.EditCategory, ManagementOperation.ArchiveCategory, ManagementOperation.RestoreCategory -> {
      val old = if (op == ManagementOperation.AddCategory) null else category(requireNotNull(a.id))
      val children = categories.filter { it.parentCategoryId == old?.id && old != null }.sortedBy { it.id }
      val snapshot = "$old|$children"
      if (op == ManagementOperation.ArchiveCategory || op == ManagementOperation.RestoreCategory) {
        val restore = op == ManagementOperation.RestoreCategory
        require(old != null && old.isActive != restore)
        require(!restore || old.parentCategoryId == null || category(old.parentCategoryId).isActive)
        ManagementPlan("${if (restore) "恢复" else "停用"}分类「${old.name}」及其子分类", snapshot) {
          if (restore) restoreCategory(old.id) else archiveCategory(old.id)
        }
      } else {
        require(old?.isActive != false && (old != null || a.id == null))
        val parent = (a.parentId ?: old?.parentCategoryId)?.takeIf { it.isNotEmpty() }?.let(::category)
        val type = a.type?.let { value -> listOf(TransactionType.Income, TransactionType.Expense).single { it.storageValue() == value } }
          ?: old?.type ?: parent?.type ?: TransactionType.Expense
        require(parent == null || parent.isActive && parent.parentCategoryId == null && parent.id != old?.id && parent.type == type)
        require(children.isEmpty() || parent == null && children.all { it.type == type })
        val name = name(old?.name)
        val color = color(old?.color ?: parent?.color)
        val include = a.includeInSpending ?: old?.includeInSpending ?: parent?.includeInSpending ?: true
        val preview = "${old?.let { "编辑分类「${it.name}」为" } ?: "新增分类"}「$name」 · ${type.label} · ${parent?.name ?: "顶级分类"} · ${if (include) "计入" else "排除"}支出 · ${"#%08X".format(color)}"
        ManagementPlan(preview, "$snapshot|$parent") {
          if (old == null) addCategory(name, type, color, include, parent?.id)
          else updateCategory(old.id, name, type, color, include, parent?.id)
        }
      }
    }
    ManagementOperation.AddMethod, ManagementOperation.EditMethod, ManagementOperation.EnableMethod,
    ManagementOperation.DisableMethod, ManagementOperation.DeleteMethod -> {
      val old = if (op == ManagementOperation.AddMethod) null else methods.single { it.id == a.id }
      val name = if (op == ManagementOperation.AddMethod || op == ManagementOperation.EditMethod) name(old?.name) else old!!.name
      val color = color(old?.color)
      if (op == ManagementOperation.AddMethod || op == ManagementOperation.EditMethod) {
        require(name.length <= MAX_PAYMENT_METHOD_NAME_LENGTH) { "来源名称过长" }
        require(methods.none { it.id != old?.id && it.name.equals(name, ignoreCase = true) }) { "来源名称已存在" }
      }
      if (op == ManagementOperation.DeleteMethod) {
        require(old != null && !old.isBuiltIn) { "内置来源不能删除" }
        require(database.paymentMethodDao().listWithUsage().single { it.method.id == old.id }.transactionCount == 0L) { "已被流水使用的来源不能删除" }
      }
      val verb = when (op) {
        ManagementOperation.AddMethod -> "新增"
        ManagementOperation.EditMethod -> "编辑「${old!!.name}」为"
        ManagementOperation.EnableMethod -> "启用"
        ManagementOperation.DisableMethod -> "停用"
        else -> "删除"
      }
      ManagementPlan("${verb}支付来源「$name」" + (if (op == ManagementOperation.AddMethod || op == ManagementOperation.EditMethod) " · ${"#%08X".format(color)}" else ""), old.toString()) {
        when (op) {
          ManagementOperation.AddMethod -> addPaymentMethod(name, color)
          ManagementOperation.EditMethod -> updatePaymentMethod(old!!.id, name, color)
          ManagementOperation.DeleteMethod -> deletePaymentMethod(old!!.id)
          else -> setPaymentMethodActive(old!!.id, op == ManagementOperation.EnableMethod)
        }
      }
    }
    ManagementOperation.AddRecurring, ManagementOperation.EditRecurring, ManagementOperation.PauseRecurring,
    ManagementOperation.ResumeRecurring, ManagementOperation.DeleteRecurring -> {
      val old = if (op == ManagementOperation.AddRecurring) null else database.recurringExpenseDao().listAll().single { it.id == a.id }
      if (op == ManagementOperation.AddRecurring || op == ManagementOperation.EditRecurring) {
        val category = (a.categoryId ?: old?.categoryId)?.takeIf { it.isNotEmpty() }?.let(::category)
        val method = (a.paymentMethodId ?: old?.paymentMethodId)?.takeIf { it.isNotEmpty() }?.let { id -> methods.single { it.id == id } }
        require(category == null || category.type == TransactionType.Expense && (category.isActive || old?.categoryId == category.id))
        require(method == null || method.isActive || old?.paymentMethodId == method.id)
        val cycle = a.cycle?.let { requireNotNull(RecurringCycle.fromStorage(it)) } ?: old?.cycle ?: RecurringCycle.Monthly
        val start = a.startDate?.let(::date) ?: requireNotNull(old?.anchorDate) { "需要首次扣费日" }
        val end = if (a.endDate == null) old?.endedAt else a.endDate.takeIf { it.isNotEmpty() }?.let(::date)
        require(start > 0 && (end == null || end >= start)) { "请核对首次扣费日和停止日期" }
        val days = if (cycle == RecurringCycle.CustomDays) requireNotNull(a.customDays ?: old?.customDays).also { require(it > 0) } else null
        val draft = RecurringExpenseDraft(name(old?.name), a.amountCents?.let { amount() } ?: requireNotNull(old?.amountCents),
          cycle, days, start, category?.id, method?.id, end, old?.isActive ?: true, a.note ?: old?.note.orEmpty())
        require(draft.name.length <= MAX_RECURRING_NAME_LENGTH) { "周期支出名称过长" }
        require(cycle == RecurringCycle.CustomDays || a.customDays == null) { "仅自定义周期可指定天数" }
        val preview = "${old?.let { "编辑周期支出「${it.name}」为" } ?: "新增周期支出"}「${draft.name}」 · ${money(draft.amountCents)} · ${cycle.label(days)} · ${start.toLocalDate()} 至 ${end?.toLocalDate() ?: "长期"} · ${category?.name ?: "未分类"} · ${method?.name ?: "未指定来源"} ${draft.note}"
        ManagementPlan(preview, "$old|$category|$method") { saveRecurringExpense(old?.id, draft) }
      } else {
        requireNotNull(old)
        val verb = when (op) { ManagementOperation.DeleteRecurring -> "删除"; ManagementOperation.ResumeRecurring -> "恢复"; else -> "暂停" }
        ManagementPlan("${verb}周期支出「${old.name}」 · ${money(old.amountCents)}", old.toString()) {
          if (op == ManagementOperation.DeleteRecurring) deleteRecurringExpense(old.id)
          else setRecurringExpenseActive(old.id, op == ManagementOperation.ResumeRecurring)
        }
      }
    }
  }
}
