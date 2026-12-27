package com.sextant.app.data

import java.time.LocalDate

data class ExpenseTrendPoint(val date: LocalDate, val amountCents: Long)

internal val TransactionListItem.isSpending: Boolean
  get() = transaction.type == TransactionType.Expense && includeInSpending

internal fun List<TransactionListItem>.widgetSummary() = Summary(
  incomeCents = sumOf { if (it.transaction.type == TransactionType.Income) it.transaction.amountCents else 0L },
  expenseCents = sumOf { if (it.isSpending) it.transaction.amountCents else 0L },
)

/** The widget always displays Monday through Sunday, including empty days. */
internal fun widgetTrend(monday: LocalDate, entries: List<TransactionListItem>): List<ExpenseTrendPoint> {
  val totals = LongArray(7)
  for (item in entries) {
    if (!item.isSpending) continue
    val day = item.transaction.transactionDate.toLocalDate().toEpochDay() - monday.toEpochDay()
    if (day in 0L..6L) totals[day.toInt()] += item.transaction.amountCents
  }
  return totals.mapIndexed { day, amount -> ExpenseTrendPoint(monday.plusDays(day.toLong()), amount) }
}

data class WidgetCharge(val expense: RecurringExpense, val date: LocalDate)

data class WidgetSnapshot(
  val updatedAt: Long,
  val todaySummary: Summary,
  val todayCount: Int,
  val monthSummary: Summary,
  val monthlyBudgetCents: Long?,
  val recent: List<TransactionListItem>,
  val upcoming: List<WidgetCharge>,
  val theme: ThemePreference,
  val weeklyTrend: List<ExpenseTrendPoint>,
)

/** 含今天、不含第8天；同一计划在窗口内的多次扣费分别展示。 */
internal fun upcomingWidgetCharges(expenses: List<RecurringExpense>, today: LocalDate): List<WidgetCharge> =
  expenses.flatMap { expense ->
    expense.occurrencesBetween(today, today.plusDays(7)).map { WidgetCharge(expense, it) }
  }.sortedWith(compareBy<WidgetCharge> { it.date }.thenBy { it.expense.name }.thenBy { it.expense.id })
