package com.sextant.app.data

import android.app.Application
import java.time.LocalDate
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WidgetSnapshotTest {
  private val context get() = RuntimeEnvironment.getApplication()
  private lateinit var originalZone: TimeZone

  @Before fun setup() {
    originalZone = TimeZone.getDefault()
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
    SextantDatabase.closeForTests()
    context.deleteDatabase("sextant.db")
  }

  @After fun cleanup() {
    SextantDatabase.closeForTests()
    context.deleteDatabase("sextant.db")
    TimeZone.setDefault(originalZone)
  }

  @Test fun crossYearWeekAndSummaryUseTheSameSpendingRules() {
    val monday = LocalDate.of(2026, 12, 28)
    val friday = LocalDate.of(2027, 1, 1).toStartOfDayMillis()
    fun item(type: TransactionType, amount: Long, counted: Boolean = true) = TransactionListItem(
      Transaction("id-$amount", null, null, amount, type, "", friday, 0, 0), "", 0, "", counted,
    )
    val rows = listOf(item(TransactionType.Expense, 100), item(TransactionType.Expense, 200),
      item(TransactionType.Expense, 400, false), item(TransactionType.Income, 500), item(TransactionType.Transfer, 900))
    assertEquals(Summary(500, 300), rows.widgetSummary())
    val trend = widgetTrend(monday, rows)
    assertEquals(LocalDate.of(2027, 1, 3), trend.last().date)
    assertEquals(listOf(0L, 0L, 0L, 0L, 300L, 0L, 0L), trend.map { it.amountCents })
  }

  @Test fun weeklyTrendIncludesThePreviousMonthAndSkipsNonSpendingAndFutureDays() = runBlocking {
    val repository = SextantRepository(context)
    val monday = LocalDate.of(2026, 11, 30)
    repository.database.categoryDao().insert(CategoryEntity(
      id = "excluded", name = "不计入支出", type = TransactionType.Expense, color = 0L,
      includeInSpending = false, parentCategoryId = null, isBuiltIn = false, isActive = true,
      createdAt = monday.toStartOfDayMillis(),
    ))

    suspend fun insert(id: String, days: Long, amount: Long, type: TransactionType = TransactionType.Expense,
      categoryId: String? = null,
    ) {
      val time = monday.plusDays(days).toStartOfDayMillis()
      repository.database.transactionDao().insert(TransactionEntity(
        id = id, categoryId = categoryId, paymentMethodId = null, amountCents = amount, type = type,
        description = "", transactionDate = time, createdAt = time, updatedAt = time,
        entryOrigin = EntryOrigin.Manual, automationKind = null, sourceEventId = null, isUserEdited = false,
      ))
    }
    insert("previous-week", -1, 700)
    insert("previous-month", 0, 120)
    insert("this-month", 1, 450)
    insert("excluded", 1, 500, categoryId = "excluded")
    insert("income", 1, 900, TransactionType.Income)
    insert("future", 2, 600)
    val now = monday.plusDays(1).toStartOfDayMillis() + 1

    val snapshot = repository.loadWidgetSnapshot(now, includeWeeklyTrend = true)
    assertEquals((0L..6L).map(monday::plusDays), snapshot.weeklyTrend.map { it.date })
    assertEquals(listOf(120L, 450L, 0L, 0L, 0L, 0L, 0L), snapshot.weeklyTrend.map { it.amountCents })
    assertEquals(emptyList<ExpenseTrendPoint>(), repository.loadWidgetSnapshot(now).weeklyTrend)
  }
}
