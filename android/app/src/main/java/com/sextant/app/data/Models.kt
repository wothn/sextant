package com.sextant.app.data

@kotlinx.serialization.Serializable
enum class TransactionType {
  Expense,
  Income,
  Transfer,
}

@kotlinx.serialization.Serializable
enum class EntryOrigin {
  Manual,
  Notification,
  Accessibility,
}

@kotlinx.serialization.Serializable
enum class AutomationKind {
  Purchase,
  Refund,
  Receipt,
  TransferIn,
  TransferOut,
  Recharge,
  Repayment,
  RedPacket,
  Withdrawal,
  Other,
}

data class Category(
  val id: String,
  val name: String,
  val type: TransactionType,
  val color: Long,
  val includeInSpending: Boolean,
  val parentCategoryId: String?,
)

data class PaymentMethod(
  val id: String,
  val name: String,
  val color: Long,
  val isBuiltIn: Boolean = false,
  val isActive: Boolean = true,
  val transactionCount: Long = 0,
)

@kotlinx.serialization.Serializable
data class Transaction(
  val id: String,
  val categoryId: String?,
  val paymentMethodId: String?,
  val amountCents: Long,
  val type: TransactionType,
  val description: String,
  val transactionDate: Long,
  val createdAt: Long,
  val updatedAt: Long,
  val entryOrigin: EntryOrigin = EntryOrigin.Manual,
  val automationKind: AutomationKind? = null,
  val isUserEdited: Boolean = false,
  val merchantName: String? = null,
)

enum class AutomationEventStatus {
  Captured,
  Posted,
  Duplicate,
  Failed,
  Undone,
}

data class AutomationEventSummary(
  val id: String,
  val sourcePackage: String,
  val postedAt: Long,
  val status: AutomationEventStatus,
  val parser: String?,
  val failureCode: String?,
  val parsedSummary: String?,
  val transactionId: String?,
)

data class AutomationSettings(
  val enabled: Boolean = false,
  val wechatEnabled: Boolean = true,
  val alipayEnabled: Boolean = true,
  val resultNotificationsEnabled: Boolean = true,
  val paymentPageEnabled: Boolean = false,
  val diagnosticsEnabled: Boolean = false,
  val diagnosticContentEnabled: Boolean = false,
)

data class AutomationDiagnosticSummary(val at: Long, val channel: String, val reason: String, val stage: String = "")

data class TransactionListItem(
  val transaction: Transaction,
  val categoryName: String,
  val categoryColor: Long,
  val paymentMethodName: String,
  val includeInSpending: Boolean,
)

data class Summary(
  val incomeCents: Long,
  val expenseCents: Long,
) {
  val netCents: Long
    get() = incomeCents - expenseCents
}

data class LedgerFilter(
  /** 左闭右开区间的开始毫秒。 */
  val rangeStart: Long,
  /** 左闭右开区间的结束毫秒（不含）。 */
  val rangeEnd: Long,
  val query: String = "",
  val categoryId: String? = null,
  val paymentMethodId: String? = null,
  val type: TransactionType? = null,
  val minAmountCents: Long? = null,
  val maxAmountCents: Long? = null,
) {
  /** 分析口径锚定的月份：区间最后一天所在的月份。 */
  val anchorMonthStart: Long
    get() = if (isAllTime) monthRangeOf(System.currentTimeMillis()).first
      else monthRangeOf((rangeEnd - 1).coerceAtLeast(rangeStart)).first

  val isAllTime: Boolean
    get() = rangeStart == Long.MIN_VALUE && rangeEnd == Long.MAX_VALUE

  /** 生效条件数量，非全部时间的范围也算一项，用于概览入口的角标。 */
  val conditionCount: Int
    get() = listOf(
      !isAllTime,
      query.isNotBlank(),
      categoryId != null,
      paymentMethodId != null,
      type != null,
      minAmountCents != null || maxAmountCents != null,
    ).count { it }

  val hasConditions: Boolean
    get() = conditionCount > 0

  /** 清掉全部筛选条件，时间范围恢复为不限。 */
  fun cleared(): LedgerFilter = allTime()

  companion object {
    fun forMonth(monthMillis: Long): LedgerFilter = monthRangeOf(monthMillis).let { (start, end) ->
      LedgerFilter(rangeStart = start, rangeEnd = end)
    }

    fun forDay(dayMillis: Long): LedgerFilter = dayRangeOf(dayMillis).let { (start, end) ->
      LedgerFilter(rangeStart = start, rangeEnd = end)
    }

    fun allTime(): LedgerFilter = LedgerFilter(Long.MIN_VALUE, Long.MAX_VALUE)

    fun currentMonth(): LedgerFilter = forMonth(System.currentTimeMillis())
  }
}
