package com.sextant.app.nsh

import androidx.room.withTransaction
import com.sextant.app.data.*
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Only the shipped NSH bundle can address this channel. No SQL, paths, API keys or raw notifications cross it. */
internal class NshLedger(private val repo: SextantRepository) {
  private val db = repo.database
  private val store = BackupStore(db)
  private val mutex = Mutex()
  private val json = Json { encodeDefaults = true }
  private var deleted: TransactionEntity? = null

  suspend fun call(request: String): String? = withContext(Dispatchers.Default) {
    mutex.withLock {
      val args = json.parseToJsonElement(request).jsonObject
      if (args.text("op") == "read") {
        val book = store.snapshot()
        val visible = book.settings.filter { it.key == SextantDatabase.THEME_PREFERENCE_KEY ||
          it.key == SextantDatabase.LAST_PAYMENT_METHOD_KEY }
        return@withLock json.encodeToString(book.copy(settings = visible, budgets = emptyList()))
      }
      change(args)
      null
    }
  }

  suspend fun invalidateUndo() = mutex.withLock { deleted = null }

  private suspend fun change(args: JsonObject) {
    val action = args.text("op")
    when (action) {
      "add", "edit" -> {
        val row = args.item<BackupTransaction>("entry")
        val type = row.type.kind()
        require(row.amountCents in 1..99_999_999_999L) { "请输入有效金额" }
        db.withTransaction {
          val previous = if (action == "edit") db.transactionDao().findById(row.id) else null
          if (row.categoryId != null && (previous?.categoryId != row.categoryId || previous.type != type)) {
            require(db.categoryDao().listActive().any { it.id == row.categoryId && it.type == type }) { "分类已变更" }
          }
          if (row.paymentMethodId != null && previous?.paymentMethodId != row.paymentMethodId) {
            require(db.paymentMethodDao().findById(row.paymentMethodId)?.isActive == true) { "支付来源已停用" }
          }
          if (action == "add") {
            require(UUID.fromString(row.id).toString() == row.id)
            repo.addTransaction(type, row.amountCents, row.categoryId, row.paymentMethodId, row.description,
              row.transactionDate, row.id)
            repo.setLastPaymentMethodId(row.paymentMethodId)
          } else {
            repo.updateTransaction(row.id, type, row.amountCents, row.categoryId, row.paymentMethodId,
              row.description, row.transactionDate, args.flag("remember"), row.updatedAt)
          }
        }
      }
      "delete" -> {
        val id = args.text("id")
        deleted = db.withTransaction {
          val row = requireNotNull(db.transactionDao().findById(id)) { "这笔记录已不存在" }
          repo.deleteTransaction(id, args.getValue("expected").jsonPrimitive.long)
          row
        }
      }
      "restore" -> {
        val row = requireNotNull(deleted?.takeIf { it.id == args.text("id") }) { "无法撤销这次删除" }
        db.transactionDao().insert(row)
        repo.notifyChanged()
      }
      "budget" -> {
        val rule = args.item<BackupBudgetRule>("rule")
        require(rule.startMonth == monthRangeOf(rule.startMonth).first && rule.amountCents in 0..99_999_999_999L)
        if (rule.categoryId.isNotEmpty()) {
          require(repo.listCategories().any { it.id == rule.categoryId && it.type == TransactionType.Expense &&
            (it.includeInSpending || rule.amountCents == 0L) }) { "预算分类无效" }
        }
        repo.writeBudgetRule(rule.categoryId, rule.amountCents,
          if (rule.onlyThisMonth) BudgetScope.ThisMonth else BudgetScope.FromThisMonth, rule.startMonth)
      }
      "category" -> {
        val item = args.item<BackupCategory>()
        val type = item.type.kind()
        require(item.name.isNotBlank() && type != TransactionType.Transfer) { "分类信息不完整" }
        val all = db.categoryDao().listAllForBackup()
        if (!args.flag("create")) require(all.any { it.id == item.id && it.type == type }) { "分类已变更" }
        if (item.parentCategoryId != null) {
          require(all.any { it.id == item.parentCategoryId && it.isActive && it.parentCategoryId == null &&
            it.type == type } && all.none { it.parentCategoryId == item.id }) { "分类层级无效" }
        }
        if (args.flag("create")) repo.addCategory(item.name, type, item.color, item.includeInSpending, item.parentCategoryId)
        else repo.updateCategory(item.id, item.name, type, item.color, item.includeInSpending, item.parentCategoryId)
      }
      "payment" -> {
        val item = args.item<BackupPaymentMethod>()
        if (args.flag("create")) repo.addPaymentMethod(item.name, item.color)
        else repo.updatePaymentMethod(item.id, item.name, item.color)
      }
      "plan" -> {
        val item = args.item<BackupRecurringExpense>()
        val cycle = requireNotNull(RecurringCycle.fromStorage(item.cycle))
        require(item.endedAt == null || item.endedAt > item.anchorDate) { "停止日应晚于首次扣费" }
        repo.saveRecurringExpense(if (args.flag("create")) null else item.id, RecurringExpenseDraft(
          item.name, item.amountCents, cycle, item.customDays, item.anchorDate, item.categoryId,
          item.paymentMethodId, item.endedAt, item.isActive, item.note))
      }
      "active" -> {
        val id = args.text("id")
        val active = args.flag("active")
        when (args.text("collection")) {
          "category" -> if (active) repo.restoreCategory(id) else repo.archiveCategory(id)
          "payment" -> repo.setPaymentMethodActive(id, active)
          "plan" -> repo.setRecurringExpenseActive(id, active)
          else -> error("未知项目")
        }
      }
      "remove" -> {
        val id = args.text("id")
        when (args.text("collection")) {
          "payment" -> {
            require(db.recurringExpenseDao().listAll().none { it.paymentMethodId == id }) { "周期支出仍在使用此来源" }
            repo.deletePaymentMethod(id)
          }
          "plan" -> repo.deleteRecurringExpense(id)
          "merchant" -> repo.deleteMerchantCategoryRule(id)
          else -> error("未知项目")
        }
      }
      "merchant" -> repo.updateMerchantCategoryRule(args.text("id"), args.text("categoryId"))
      "theme" -> repo.setThemePreference(ThemePreference.fromStorage(args.text("theme")))
      else -> error("未知账本操作")
    }
    if (action != "delete") deleted = null
  }

  private fun String.kind() = TransactionType.entries.single { it.storageValue() == this }
  private inline fun <reified T> JsonObject.item(name: String = "item"): T = json.decodeFromJsonElement(getValue(name))
}

internal fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
internal fun JsonObject.flag(key: String) = getValue(key).jsonPrimitive.boolean
internal fun JsonObject.optional(key: String) = get(key)?.jsonPrimitive?.contentOrNull
